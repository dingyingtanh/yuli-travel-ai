package cn.huke.xingji.aicodehelper.ai.listener;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.output.TokenUsage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Configuration
@Slf4j
public class ChatModelListenerConfig {

    private static final Object CALL_METADATA = new Object();
    private static final String MODEL_CALL_FAILED = "MODEL_CALL_FAILED";

    @Bean
    ChatModelListener chatModelListener() {
        return new ChatModelListener() {
            @Override
            public void onRequest(ChatModelRequestContext requestContext) {
                // 模型调用上下文在请求和结束回调间共享，流式回调可跨线程。
                requestContext.attributes().put(CALL_METADATA, new ModelCall(UUID.randomUUID(), System.nanoTime()));
            }

            @Override
            public void onResponse(ChatModelResponseContext responseContext) {
                ModelCall call = (ModelCall) responseContext.attributes().get(CALL_METADATA);
                TokenUsage usage = responseContext.chatResponse().tokenUsage();
                log.info("Model call completed requestId={} elapsedMs={} inputTokens={} outputTokens={}",
                        call.requestId(), call.elapsedMillis(),
                        usage == null ? null : usage.inputTokenCount(),
                        usage == null ? null : usage.outputTokenCount());
            }

            @Override
            public void onError(ChatModelErrorContext errorContext) {
                ModelCall call = (ModelCall) errorContext.attributes().get(CALL_METADATA);
                log.warn("Model call failed requestId={} elapsedMs={} errorCode={}",
                        call.requestId(), call.elapsedMillis(), MODEL_CALL_FAILED);
            }
        };
    }

    private record ModelCall(UUID requestId, long startedNanos) {
        long elapsedMillis() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        }
    }
}
