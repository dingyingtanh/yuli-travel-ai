package cn.huke.xingji.aicodehelper.account;

import cn.huke.xingji.aicodehelper.chat.ConversationStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 仅在显式指定独立 MySQL 测试库时运行，使用真实 HTTP 会话和两次应用启动。 */
@EnabledIfEnvironmentVariable(named = "YULI_TRAVEL_MYSQL_TEST_URL", matches = "jdbc:mysql://.+")
@EnabledIfEnvironmentVariable(named = "YULI_TRAVEL_MYSQL_TEST_USER", matches = ".+")
@EnabledIfEnvironmentVariable(named = "YULI_TRAVEL_MYSQL_TEST_PASSWORD", matches = ".+")
class MySqlOwnershipIntegrationTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void survivesRestartAndProtectsVersionedRowsAndHistory() throws Exception {
        String suffix = UUID.randomUUID().toString();
        String owner = "test-é-" + suffix;
        String other = "test-e-" + suffix;
        String note = "雪山🏔️与洱海🌊".repeat(6000);
        ObjectNode draft = mapper.createObjectNode().put("id", "Trip-A").put("createdAt", BeijingTimeAssertions.EXAMPLE);
        draft.putObject("trip").put("destination", "云南").put("travelers", 2).put("preferences", note)
                .putNull("budget").put("days", 1);
        draft.putArray("days").addObject().put("dayNumber", 1).put("title", "慢游").putArray("activities");
        String path = "/trips/Trip-A";
        String preparation = path + "/preparations/checklist";
        String conversationId;
        try (var first = start()) {
            var database = first.getBean(JdbcTemplate.class);
            assertThat(database.queryForObject("SELECT VERSION()", String.class)).startsWith("8.");
            assertThat(database.queryForObject("SELECT @@session.time_zone", String.class)).isEqualTo("-04:00");
            Browser alice = authenticate(first, "register", owner);
            Browser bob = authenticate(first, "register", other);
            assertThat(alice.send("POST", "/trips", Map.of("draft", draft), 200).at("/version").asInt()).isOne();
            BeijingTimeAssertions.checkTrip(database, owner, "Trip-A", "2026-04-22T11:59:18");
            assertThat(database.queryForObject("""
                    SELECT DATE_FORMAT(created_at,'%Y-%m-%d %H:%i:%s') FROM trips WHERE owner_id=? AND trip_id=?
                    """, String.class, owner, "Trip-A")).isEqualTo("2026-04-22 11:59:18");
            ObjectNode another = draft.deepCopy().put("id", "midnight").put("createdAt", Long.MAX_VALUE);
            alice.send("POST", "/trips", Map.of("draft", another), 400);
            another.put("createdAt", BeijingTimeAssertions.AFTER_MIDNIGHT);
            alice.send("POST", "/trips", Map.of("draft", another), 200);
            BeijingTimeAssertions.checkTrip(database, owner, "midnight", "2026-04-23T00:00:00.123");
            assertThat(alice.send("GET", "/trips", null, 200).at("/0/draft/createdAt").asLong())
                    .isEqualTo(BeijingTimeAssertions.AFTER_MIDNIGHT);
            bob.send("GET", path, null, 404);
            bob.send("DELETE", path, null, 404);
            alice.send("GET", "/trips/trip-a", null, 404);
            bob.send("POST", "/trips", Map.of("draft", draft), 200);
            assertThat(alice.send("PUT", path, Map.of("draft", draft, "version", 1), 200).at("/version").asInt())
                    .isEqualTo(2);
            alice.send("PUT", path, Map.of("draft", draft, "version", 1), 409);
            assertThat(bob.send("GET", path, null, 200).at("/version").asInt()).isOne();
            alice.send("PUT", preparation + "/ticket", Map.of("value", true), 204);
            alice.send("PUT", preparation + "/ticket", Map.of("value", true), 204);
            alice.send("PUT", preparation + "/ticket", Map.of("value", false), 204);
            assertThat(database.queryForObject("SELECT COUNT(*) FROM trip_preparations WHERE owner_id=? AND trip_id=?",
                    Integer.class, owner, "Trip-A")).isOne();
            assertThat(bob.send("GET", preparation, null, 200).get("items").isEmpty()).isTrue();

            var chats = first.getBean(ConversationStore.class);
            BeijingTimeAssertions.checkConversation(chats, database, owner);
            conversationId = chats.create(owner).id();
            chats.finish(chats.begin(owner, conversationId, "云南怎么玩🌄？"), note);
            chats.begin(owner, conversationId, "重启前未完成的提问");
            assertThat(chats.list(other)).isEmpty();
        }

        try (var second = start()) {
            var database = second.getBean(JdbcTemplate.class);
            Browser alice = authenticate(second, "login", owner);
            Browser bob = authenticate(second, "login", other);
            JsonNode restored = alice.send("GET", path, null, 200);
            assertThat(restored.at("/draft/trip/preferences").asText()).isEqualTo(note);
            assertThat(restored.at("/version").asInt()).isEqualTo(2);
            assertThat(restored.at("/draft/createdAt").asLong()).isEqualTo(BeijingTimeAssertions.EXAMPLE);
            assertThat(alice.send("GET", preparation, null, 200).at("/items/ticket").booleanValue()).isFalse();
            var chats = second.getBean(ConversationStore.class);
            var turns = chats.turns(owner, conversationId);
            assertThat(turns).extracting(ConversationStore.Turn::status).containsExactly("completed", "failed");
            assertThat(turns.get(0).answer()).isEqualTo(note);

            alice.send("DELETE", path, null, 204);
            assertThat(database.queryForObject("SELECT COUNT(*) FROM trip_preparations WHERE owner_id=? AND trip_id=?",
                    Integer.class, owner, "Trip-A")).isZero();
            alice.send("POST", "/trips", Map.of("draft", draft), 409);
            alice.send("PUT", path, Map.of("draft", draft, "version", 2), 404);
            alice.send("PUT", preparation + "/ticket", Map.of("value", true), 404);
            assertThat(bob.send("GET", path, null, 200).at("/version").asInt()).isOne();
            assertThat(chats.turns(owner, conversationId)).hasSize(2);
        }
    }

    private ServletWebServerApplicationContext start() {
        // 建表和 pending 恢复都作用于整个库，启动前只接受本机专用测试库的连接地址。
        String url = System.getenv("YULI_TRAVEL_MYSQL_TEST_URL");
        if (!url.matches("jdbc:mysql://(?:127\\.0\\.0\\.1|localhost|\\[::1\\])(?::[1-9][0-9]{0,4})?"
                + "/yuli_travel_test(?:_[a-zA-Z0-9_]+)?")) {
            throw new IllegalArgumentException("请使用本机专用库 yuli_travel_test 或 yuli_travel_test_* 的无参数 JDBC 地址。");
        }
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(AccountTripIntegrationTest.Fixture.class,
                ConversationStore.class).profiles("account-test").run("--server.port=0", "--server.address=127.0.0.1",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=${YULI_TRAVEL_MYSQL_TEST_USER}",
                "--spring.datasource.password=${YULI_TRAVEL_MYSQL_TEST_PASSWORD}",
                "--spring.datasource.hikari.data-source-properties.useAffectedRows=true",
                "--spring.datasource.hikari.connection-init-sql=SET time_zone='-04:00'",
                "--spring.sql.init.schema-locations=classpath:db/schema-v1-mysql.sql");
    }

    private Browser authenticate(ServletWebServerApplicationContext app, String action, String username) throws Exception {
        var browser = new Browser(app.getWebServer().getPort());
        browser.token = browser.send("GET", "/auth/session", null, 200).path("csrfToken").asText();
        JsonNode session = browser.send("POST", "/auth/" + action,
                Map.of("username", username, "password", "test-only-travel-2026"), 200);
        assertThat(session.path("username").asText()).isEqualTo(username);
        browser.token = session.path("csrfToken").asText();
        return browser;
    }

    private class Browser {
        private final int port;
        private final HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        private String token;

        Browser(int port) {
            this.port = port;
        }

        JsonNode send(String method, String path, Object body, int expectedStatus) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                    .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json");
            if (token != null) request.header("X-CSRF-TOKEN", token);
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expectedStatus);
            return mapper.readTree(response.body());
        }
    }
}
