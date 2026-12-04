package cn.huke.xingji.aicodehelper.chat;

import cn.huke.xingji.aicodehelper.controller.AiController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "YULI_CHAT_BASE_URL=https://model.example.invalid/v1", "YULI_CHAT_MODEL=offline-chat",
        "YULI_CHAT_API_KEY=offline-test", "YULI_EMBEDDING_MODEL=offline-embedding",
        "YULI_EMBEDDING_API_KEY=offline-test", "YULI_MCP_API_KEY=offline-test"
})
@ActiveProfiles("env")
class OwnedConversationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired ConversationStore store;
    @Autowired AiController controller;
    @MockitoBean(name = "chatModel") ChatModel chatModel;
    @MockitoBean(name = "streamingChatModel") StreamingChatModel streamingChatModel;
    @MockitoBean(name = "contentRetriever") ContentRetriever contentRetriever;
    @MockitoBean(name = "mcpToolProvider") McpToolProvider mcpToolProvider;
    @MockitoBean(name = "qwenEmbeddingModel") EmbeddingModel embeddingModel;
    @MockitoBean EmbeddingStore<TextSegment> embeddingStore;

    private final List<String> contexts = new ArrayList<>();
    private final AtomicReference<StreamingChatResponseHandler> held = new AtomicReference<>();

    @BeforeEach
    void configureProviders() {
        when(mcpToolProvider.provideTools(any())).thenReturn(ToolProviderResult.builder().build());
        doAnswer(invocation -> {
            ChatRequest request = invocation.getArgument(0);
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            contexts.add(request.messages().toString());
            String question = ((UserMessage) request.messages().get(request.messages().size() - 1)).singleText();
            if (question.contains("等待回复")) {
                held.set(handler);
            } else {
                handler.onPartialResponse("计划");
                handler.onPartialResponse(" 完成");
                handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("计划 完成")).build());
            }
            return null;
        }).when(streamingChatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));
    }

    @Test
    void persistsOwnedHistoryAndRestoresOnlyCompletedTurnsAcrossFreshLogins() throws Exception {
        Browser alice = register("alicechat");
        Browser bob = register("bobchat");
        String id = json.readTree(alice.call("/ai/conversations", Map.of()).body()).get("id").asText();
        String turns = "/ai/conversations/" + id + "/turns";
        assertThat(bob.call("/ai/conversations", null).body()).isEqualTo("[]");
        assertThat(bob.call(turns, null).statusCode()).isEqualTo(404);
        assertThat(bob.call(turns, Map.of("message", "请求对话")).statusCode()).isEqualTo(404);
        assertThat(contexts).isEmpty();

        var first = alice.call(turns, Map.of("message", "安排西湖晨游"));
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.body()).isEqualTo("data:计划\n\ndata:  完成\n\nevent:done\ndata:done\n\n");
        var saved = json.readTree(alice.call(turns, null).body()).get(0);
        assertThat(saved.get("answer").asText()).isEqualTo("计划 完成");
        assertThat(saved.get("status").asText()).isEqualTo("completed");
        assertThat(json.readTree(alice.call("/ai/conversations", null).body()).get(0).get("title").asText())
                .isEqualTo("安排西湖晨游");

        var pending = alice.client.sendAsync(alice.request(turns, Map.of("message", "等待回复的未完成要求")),
                HttpResponse.BodyHandlers.ofString());
        waitForHeld();
        assertThat(alice.call(turns, Map.of("message", "并行提交")).statusCode()).isEqualTo(409);
        assertThat(json.readTree(alice.call(turns, null).body()).get(1).get("status").asText()).isEqualTo("pending");
        assertThat(alice.call("/auth/logout", Map.of()).statusCode()).isEqualTo(204);
        held.get().onPartialResponse("退出后才到的内容");
        held.get().onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("退出后才到的内容")).build());
        var interrupted = pending.get(8, TimeUnit.SECONDS);
        assertThat(interrupted.body()).doesNotContain("event:done").doesNotContain("退出后才到的内容");

        Browser next = new Browser();
        next.authenticate("/auth/login", "alicechat");
        JsonNode failed = json.readTree(next.call(turns, null).body()).get(1);
        assertThat(failed.get("status").asText()).isEqualTo("failed");
        assertThat(failed.get("answer").asText()).isEmpty();
        assertThat(next.call(turns, Map.of("message", "接着安排午餐")).statusCode()).isEqualTo(200);
        assertThat(contexts.get(contexts.size() - 1)).contains("安排西湖晨游", "计划 完成", "接着安排午餐")
                .doesNotContain("未完成要求", "退出后才到的内容");
        String otherId = json.readTree(bob.call("/ai/conversations", Map.of()).body()).get("id").asText();
        bob.call("/ai/conversations/" + otherId + "/turns", Map.of("message", "安排九寨沟"));
        assertThat(contexts.get(contexts.size() - 1)).contains("安排九寨沟").doesNotContain("西湖", "午餐");
    }

    @Test
    void cancellationReleasesTheTurnAndRestartMarksOrphanedQuestionsFailed() throws Exception {
        register("canceledchat");
        var conversation = store.create("canceledchat");
        var request = new MockHttpServletRequest();
        var auth = new TestingAuthenticationToken("canceledchat", "", "ROLE_USER");
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        var subscription = controller.send(auth, request, conversation.id(),
                new AiController.TurnRequest("等待回复")).subscribe();
        waitForHeld();
        subscription.dispose();
        assertThat(store.turns("canceledchat", conversation.id()).get(0).status()).isEqualTo("failed");
        held.get().onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("取消后的晚到回复")).build());
        controller.send(auth, request, conversation.id(), new AiController.TurnRequest("重新生成"))
                .blockLast(Duration.ofSeconds(5));
        assertThat(contexts.get(contexts.size() - 1)).doesNotContain("等待回复", "晚到回复");
        store.begin("canceledchat", conversation.id(), "进程退出时未完成");
        store.recoverInterruptedTurns();
        assertThat(store.turns("canceledchat", conversation.id())).extracting(ConversationStore.Turn::status)
                .containsExactly("failed", "completed", "failed");
    }

    private void waitForHeld() throws InterruptedException {
        for (int i = 0; i < 300 && held.get() == null; i++) {
            Thread.sleep(10);
        }
        assertThat(held.get()).isNotNull();
    }

    private Browser register(String username) throws Exception {
        Browser browser = new Browser();
        browser.authenticate("/auth/register", username);
        return browser;
    }

    /** 沿用实际会话 Cookie 和登录后签发的令牌，模型、检索和工具均为进程内替身。 */
    private class Browser {
        final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        String token;

        void authenticate(String path, String username) throws Exception {
            token = json.readTree(call("/auth/session", null).body()).get("csrfToken").asText();
            var response = call(path, Map.of("username", username, "password", "synthetic-travel-7"));
            assertThat(response.statusCode()).isEqualTo(200);
            token = json.readTree(response.body()).get("csrfToken").asText();
        }

        HttpRequest request(String path, Map<String, String> body) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                    .timeout(Duration.ofSeconds(12));
            if (token != null) builder.header("X-CSRF-TOKEN", token);
            if (body == null) return builder.GET().build();
            return builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        }

        HttpResponse<String> call(String path, Map<String, String> body) throws Exception {
            return client.send(request(path, body), HttpResponse.BodyHandlers.ofString());
        }
    }
}
