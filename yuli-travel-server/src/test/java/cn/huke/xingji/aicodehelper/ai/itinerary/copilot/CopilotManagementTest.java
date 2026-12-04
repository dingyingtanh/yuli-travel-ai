package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.security.SessionSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotTelemetry.Stage.MODEL;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = CopilotManagementTest.ManagementFixture.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.server.port=0")
@ActiveProfiles("copilot-observability")
@AutoConfigureObservability
class CopilotManagementTest {
    @LocalServerPort
    private int businessPort;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private CopilotTelemetry telemetry;

    @Test
    void exposesOnlyLocalReadOnlyHealthAndMetrics() throws Exception {
        telemetry.runRequest(() -> telemetry.observe(MODEL, () -> true));

        assertThat(managementPort).isNotEqualTo(businessPort);
        assertThat(request(managementPort, "/actuator/health").statusCode()).isEqualTo(200);
        assertThat(request(managementPort, "/actuator/env").statusCode()).isEqualTo(404);
        assertThat(request(businessPort, "/api/actuator/metrics").statusCode()).isEqualTo(404);
        var metrics = request(managementPort, "/actuator/metrics/yuli.copilot.stage?tag=stage:model");
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("yuli.copilot.stage", "COUNT");
    }

    private HttpResponse<String> request(int port, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(3))
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @EnableAutoConfiguration
    @Import({CopilotTelemetry.class, SessionSecurity.class})
    static class ManagementFixture {
    }
}
