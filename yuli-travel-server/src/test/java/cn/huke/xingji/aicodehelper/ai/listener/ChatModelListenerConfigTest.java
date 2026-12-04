package cn.huke.xingji.aicodehelper.ai.listener;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ChatModelListenerConfigTest {

    private static final String TEST_PROMPT = "private-test-prompt";
    private static final String TEST_REPLY = "private-test-reply";
    private static final String TEST_SECRET = "fake-provider-api-key";

    private final ChatModelListener listener = new ChatModelListenerConfig().chatModelListener();
    private final ChatRequest request = ChatRequest.builder().messages(UserMessage.from(TEST_PROMPT)).build();
    private final Map<Object, Object> attributes = new HashMap<>();

    @Test
    void logsTimingAndTokenCountsWithoutLoggingMessageBodies(CapturedOutput output) {
        listener.onRequest(new ChatModelRequestContext(request, ModelProvider.OPEN_AI, attributes));
        ChatResponse response = ChatResponse.builder()
                .aiMessage(AiMessage.from(TEST_REPLY))
                .tokenUsage(new TokenUsage(11, 7))
                .build();

        listener.onResponse(new ChatModelResponseContext(response, request, ModelProvider.OPEN_AI, attributes));

        assertThat(output).containsPattern("requestId=[0-9a-f-]{36} elapsedMs=\\d+ inputTokens=11 outputTokens=7");
        assertThat(output).doesNotContain(TEST_PROMPT, TEST_REPLY);
    }

    @Test
    void logsErrorCodeWithoutLoggingProviderException(CapturedOutput output) {
        listener.onRequest(new ChatModelRequestContext(request, ModelProvider.OPEN_AI, attributes));
        RuntimeException providerError = new RuntimeException("Request failed with key " + TEST_SECRET);

        listener.onError(new ChatModelErrorContext(providerError, request, ModelProvider.OPEN_AI, attributes));

        assertThat(output).containsPattern("requestId=[0-9a-f-]{36} elapsedMs=\\d+ errorCode=MODEL_CALL_FAILED");
        assertThat(output).doesNotContain(TEST_PROMPT, TEST_SECRET);
    }
}
