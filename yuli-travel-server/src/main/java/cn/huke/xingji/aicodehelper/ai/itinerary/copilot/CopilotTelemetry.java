package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 用同一个请求 ID 关联对话调整的阶段，并限制指标标签的取值范围。 */
@Component
public class CopilotTelemetry {
    public enum Stage { REQUEST, MODEL, TOOL, VALIDATION }

    private static final Logger LOGGER = LoggerFactory.getLogger(CopilotTelemetry.class);
    private static final String REQUEST_ID_KEY = "copilotRequestId";
    private static final String METRIC = "yuli.copilot.stage";
    private final ObservationRegistry registry;

    public CopilotTelemetry(ObjectProvider<ObservationRegistry> registries) {
        registry = registries.getIfAvailable(() -> ObservationRegistry.NOOP);
    }

    /** 为一次预览生成关联 ID，结束后恢复调用方的日志上下文。 */
    public <T> T runRequest(Supplier<T> work) {
        String previousId = MDC.get(REQUEST_ID_KEY);
        MDC.put(REQUEST_ID_KEY, UUID.randomUUID().toString());
        try {
            return observe(Stage.REQUEST, work);
        } finally {
            if (previousId == null) {
                MDC.remove(REQUEST_ID_KEY);
            } else {
                MDC.put(REQUEST_ID_KEY, previousId);
            }
        }
    }

    /** 记录阶段计时和异常类型，用户输入及供应商响应不进入日志和指标。 */
    public <T> T observe(Stage stage, Supplier<T> work) {
        String stageName = stage.name().toLowerCase(Locale.ROOT);
        Observation observation = Observation.createNotStarted(METRIC, registry)
                .lowCardinalityKeyValue("stage", stageName)
                .start();
        long started = System.nanoTime();
        String outcome = "completed";
        String errorType = "-";
        try (Observation.Scope ignored = observation.openScope()) {
            return work.get();
        } catch (RuntimeException | Error failure) {
            outcome = "error";
            errorType = failure.getClass().getSimpleName();
            throw failure;
        } finally {
            observation.lowCardinalityKeyValue("outcome", outcome).stop();
            LOGGER.info("Copilot stage requestId={} stage={} outcome={} elapsedMs={} errorType={}",
                    MDC.get(REQUEST_ID_KEY), stageName, outcome,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), errorType);
        }
    }
}
