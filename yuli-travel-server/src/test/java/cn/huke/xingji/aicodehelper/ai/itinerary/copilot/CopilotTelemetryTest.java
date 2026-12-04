package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.regex.Pattern;

import static cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotTelemetry.Stage.MODEL;
import static cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotTelemetry.Stage.TOOL;
import static cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotTelemetry.Stage.VALIDATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class CopilotTelemetryTest {

    @Test
    void correlatesStagesAndPublishesBoundedMetricTags(CapturedOutput output) {
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            CopilotTelemetry telemetry = telemetry(metrics);

            String result = telemetry.runRequest(() -> {
                telemetry.observe(MODEL, () -> "模型结果");
                telemetry.observe(TOOL, () -> "工具结果");
                return telemetry.observe(VALIDATION, () -> "校验结果");
            });

            assertThat(result).isEqualTo("校验结果");
            assertThat(MDC.get("copilotRequestId")).isNull();
            var ids = Pattern.compile("Copilot stage requestId=([a-f0-9-]+)")
                    .matcher(output.getOut()).results().map(match -> match.group(1)).toList();
            assertThat(ids).hasSize(4);
            assertThat(ids.stream().distinct().toList()).hasSize(1);
            for (String stage : new String[]{"request", "model", "tool", "validation"}) {
                assertThat(metrics.get("yuli.copilot.stage").tag("stage", stage)
                        .tag("outcome", "completed").timer().count()).isEqualTo(1);
            }
            assertThat(output.getAll()).doesNotContain("模型结果", "工具结果", "校验结果");
        } finally {
            metrics.close();
        }
    }

    @Test
    void recordsFailureWithoutLoggingProviderDetailsAndRestoresContext(CapturedOutput output) {
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            CopilotTelemetry telemetry = telemetry(metrics);
            MDC.put("copilotRequestId", "outer-scope");
            try {
                assertThatThrownBy(() -> telemetry.runRequest(() -> telemetry.observe(MODEL, () -> {
                    throw new IllegalStateException("供应商正文示例");
                }))).isInstanceOf(IllegalStateException.class);

                assertThat(MDC.get("copilotRequestId")).isEqualTo("outer-scope");
                assertThat(metrics.get("yuli.copilot.stage").tags("stage", "model", "outcome", "error")
                        .timer().count()).isEqualTo(1);
                assertThat(output.getAll()).contains("errorType=IllegalStateException").doesNotContain("供应商正文示例");
            } finally {
                MDC.remove("copilotRequestId");
            }
        } finally {
            metrics.close();
        }
    }

    private CopilotTelemetry telemetry(SimpleMeterRegistry metrics) {
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new DefaultMeterObservationHandler(metrics));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("observationRegistry", registry);
        return new CopilotTelemetry(beans.getBeanProvider(ObservationRegistry.class));
    }
}
