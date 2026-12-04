package cn.huke.xingji.aicodehelper;

import cn.huke.xingji.aicodehelper.controller.AiController;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "YULI_CHAT_BASE_URL=https://model.example.invalid/v1",
        "YULI_CHAT_MODEL=offline-chat",
        "YULI_CHAT_API_KEY=offline-chat-key",
        "YULI_EMBEDDING_MODEL=offline-embedding",
        "YULI_EMBEDDING_API_KEY=offline-embedding-key",
        "YULI_MCP_API_KEY=offline-mcp-key"
})
@ActiveProfiles("env")
// 避免 MockMvc 的自动日志在异步 SSE 写入期间遍历响应头。
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class OfflineChatTest {

    @Autowired
    private AiController aiController;

    @Autowired
    private Environment environment;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoBean(name = "chatModel", enforceOverride = true)
    private ChatModel chatModel;

    @MockitoBean(name = "streamingChatModel", enforceOverride = true)
    private StreamingChatModel streamingChatModel;

    @MockitoBean(name = "contentRetriever", enforceOverride = true)
    private ContentRetriever contentRetriever;

    @MockitoBean(name = "mcpToolProvider", enforceOverride = true)
    private McpToolProvider mcpToolProvider;

    @MockitoBean(name = "qwenEmbeddingModel")
    private EmbeddingModel embeddingModel;

    @MockitoBean
    private EmbeddingStore<TextSegment> embeddingStore;

    @BeforeEach
    void prepareToolStandIn() {
        when(mcpToolProvider.provideTools(any())).thenReturn(ToolProviderResult.builder().build());
    }

    @Test
    void resolvesProviderConfigurationFromEnvProfile() {
        assertThat(environment.getProperty("langchain4j.open-ai.chat-model.base-url"))
                .isEqualTo("https://model.example.invalid/v1");
        assertThat(environment.getProperty("langchain4j.open-ai.chat-model.api-key"))
                .isEqualTo("offline-chat-key");
        assertThat(environment.getProperty("langchain4j.community.dashscope.embedding-model.api-key"))
                .isEqualTo("offline-embedding-key");
        assertThat(environment.getProperty("bigmodel.api-key")).isEqualTo("offline-mcp-key");
    }

    @Test
    void servesChatStreamWithTestProviders() {
        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse("杭州");
            handler.onPartialResponse("周末行程");
            handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("杭州周末行程")).build());
            return null;
        }).when(streamingChatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        var events = aiController.chat(100, "周末去哪里旅行？").collectList().block(Duration.ofSeconds(5));

        assertThat(events).extracting(ServerSentEvent::data).containsExactly("杭州", "周末行程");
        verify(contentRetriever).retrieve(any());
        verify(mcpToolProvider).provideTools(any());
        verify(chatModel, never()).chat(any(ChatRequest.class));
        verifyNoInteractions(embeddingModel, embeddingStore);
    }

    @Test
    void keepsMarkdownSpacesInEventStream() throws Exception {
        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse("##");
            handler.onPartialResponse(" Day one\n- Stop\n  - Detail");
            handler.onCompleteResponse(ChatResponse.builder().aiMessage(
                    AiMessage.from("## Day one\n- Stop\n  - Detail")).build());
            return null;
        }).when(streamingChatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        var stream = sendOwnedMessage("markdown-spaces", "周末行程");

        // EventSource 会忽略 data: 后的第一个空格，剩余空格属于 Markdown 正文。
        mockMvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andExpect(content().string("data:##\n\ndata:  Day one\ndata:- Stop\ndata:   - Detail\n\nevent:done\ndata:done\n\n"));
    }

    @Test
    void sendsNamedCompletionAfterTextWhenRequested() throws Exception {
        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse("plan");
            handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("plan")).build());
            return null;
        }).when(streamingChatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        var stream = sendOwnedMessage("named-completion", "安排周末行程");

        mockMvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andExpect(content().string("data:plan\n\nevent:done\ndata:done\n\n"));
    }

    @Test
    void hidesProviderErrorDetailsFromServletErrorHandling() {
        String fakeSecretInProviderResponse = "fake-secret-from-a-provider-error";
        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse("部分行程");
            handler.onError(new IllegalStateException(fakeSecretInProviderResponse));
            return null;
        }).when(streamingChatModel).chat(any(ChatRequest.class), any(StreamingChatResponseHandler.class));

        var events = new ArrayList<ServerSentEvent<String>>();
        assertThatThrownBy(() -> aiController.chat(101, "推荐一个周末目的地", true)
                .doOnNext(events::add).blockLast(Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("CHAT_STREAM_FAILED (IllegalStateException)")
                .hasNoCause();
        assertThat(events).extracting(ServerSentEvent::data).containsExactly("部分行程");
    }

    private org.springframework.test.web.servlet.MvcResult sendOwnedMessage(String username, String question) throws Exception {
        var anonymous = mockMvc.perform(get("/auth/session")).andExpect(status().isOk()).andReturn();
        var anonymousSession = (MockHttpSession) anonymous.getRequest().getSession(false);
        String anonymousToken = mapper.readTree(anonymous.getResponse().getContentAsString()).get("csrfToken").asText();
        var registered = mockMvc.perform(post("/auth/register").session(anonymousSession)
                        .header("X-CSRF-TOKEN", anonymousToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(java.util.Map.of("username", username, "password", "FakePc-9042!"))))
                .andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) registered.getRequest().getSession(false);
        String csrf = mapper.readTree(registered.getResponse().getContentAsString()).get("csrfToken").asText();
        var created = mockMvc.perform(post("/ai/conversations").session(session)
                        .header("X-CSRF-TOKEN", csrf).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is2xxSuccessful()).andReturn();
        String id = mapper.readTree(created.getResponse().getContentAsString()).get("id").asText();
        return mockMvc.perform(post("/ai/conversations/{id}/turns", id).session(session).header("X-CSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(java.util.Map.of("message", question))))
                .andExpect(request().asyncStarted()).andReturn();
    }
}
