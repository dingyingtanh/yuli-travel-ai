package cn.huke.xingji.aicodehelper.account;

import cn.huke.xingji.aicodehelper.chat.ConversationStore;
import cn.huke.xingji.aicodehelper.security.AccountApiErrors;
import cn.huke.xingji.aicodehelper.security.SessionSecurity;
import cn.huke.xingji.aicodehelper.trips.TripController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = AccountTripIntegrationTest.Fixture.class,
        properties = "spring.datasource.hikari.connection-init-sql=SET TIME ZONE '-04:00'")
@Import(ConversationStore.class)
@ActiveProfiles("account-test")
@AutoConfigureMockMvc
class AccountTripIntegrationTest {
    @EnableAutoConfiguration
    @Import({SessionSecurity.class, AccountController.class, TripController.class, AccountApiErrors.class})
    static class Fixture { }

    private static final String TOKEN = "X-CSRF-TOKEN";
    private static final String TRIP = """
            {"draft":{"id":"trip-one","createdAt":100,"trip":{"destination":"西安","travelers":2,
            "preferences":"","budget":null,"days":1},"days":[{"dayNumber":1,"title":"第一天","activities":[]}]}}
            """;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired ConversationStore conversationStore;

    @Test
    void storesBeijingDatesAndReturnsEpochMillisIncludingAcrossMidnight() throws Exception {
        String owner = "time-user";
        Client client = authenticate(anonymous(), "register", owner);
        for (long invalid : new long[] { Long.MIN_VALUE, Long.MAX_VALUE }) {
            mvc.perform(client.call(post("/trips")).content(TRIP.replace("createdAt\":100", "createdAt\":" + invalid)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isString());
        }
        var draft = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(TRIP).get("draft");
        draft.put("createdAt", BeijingTimeAssertions.EXAMPLE);
        mvc.perform(client.call(post("/trips")).content(mapper.createObjectNode().set("draft", draft).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.draft.createdAt").value(BeijingTimeAssertions.EXAMPLE));
        BeijingTimeAssertions.checkTrip(jdbc, owner, "trip-one", "2026-04-22T11:59:18");
        draft.put("id", "after-midnight").put("createdAt", BeijingTimeAssertions.AFTER_MIDNIGHT);
        mvc.perform(client.call(post("/trips")).content(mapper.createObjectNode().set("draft", draft).toString()))
                .andExpect(status().isOk());
        BeijingTimeAssertions.checkTrip(jdbc, owner, "after-midnight", "2026-04-23T00:00:00.123");
        mvc.perform(client.call(get("/trips"))).andExpect(jsonPath("$[0].draft.createdAt")
                .value(BeijingTimeAssertions.AFTER_MIDNIGHT));
        BeijingTimeAssertions.checkConversation(conversationStore, jdbc, owner);
    }

    @Test
    void rotatesSessionAndTokenAndKeepsDataAcrossLogins() throws Exception {
        Client anonymous = anonymous();
        mvc.perform(get("/trips")).andExpect(status().isUnauthorized());
        mvc.perform(post("/trips").contentType("application/json").content(TRIP)).andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/register").session(anonymous.session()).contentType("application/json")
                .content(credentials("alice"))).andExpect(status().isForbidden());
        Client alice = authenticate(anonymous, "register", "ALICE");
        assertThat(alice.session().getId()).isNotEqualTo(anonymous.session().getId());
        assertThat(alice.token()).isNotEqualTo(anonymous.token());
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE username='alice'", String.class))
                .startsWith("$2").doesNotContain("sample-password");
        mvc.perform(alice.call(post("/trips")).content(TRIP)).andExpect(status().isOk());
        mvc.perform(alice.call(post("/auth/logout"))).andExpect(status().isNoContent());
        assertThat(alice.session().isInvalid()).isTrue();

        Client signedOut = anonymous();
        mvc.perform(signedOut.call(post("/auth/login")).content(credentials("alice").replace("sample", "incorrect")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").isString());
        mvc.perform(signedOut.call(post("/auth/register")).content(credentials("Alice")))
                .andExpect(status().isConflict());
        Client again = authenticate(signedOut, "login", "alice");
        mvc.perform(again.call(get("/trips"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].draft.trip.destination").value("西安"));
        mvc.perform(get("/trips").session(again.session()).header(TOKEN, alice.token()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/trips").session(again.session())).andExpect(status().isForbidden());
    }

    @Test
    void scopesRowsAndCascadesDeletionWithoutResurrectingStaleWrites() throws Exception {
        Client owner = authenticate(anonymous(), "register", "owner");
        Client other = authenticate(anonymous(), "register", "other");
        String tripPath = "/trips/trip-one";
        String checklist = tripPath + "/preparations/checklist";
        String update = TRIP.replace("{\"draft\"", "{\"version\":1,\"draft\"");
        mvc.perform(owner.call(post("/trips")).content(TRIP)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(owner.call(put(checklist + "/tickets")).content("{\"value\":true}"))
                .andExpect(status().isNoContent());
        mvc.perform(owner.call(put(checklist + "/tickets")).content("{\"value\":true}"))
                .andExpect(status().isNoContent());
        mvc.perform(owner.call(get(checklist))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.tickets").value(true));
        mvc.perform(owner.call(put(checklist + "/tickets")).content("{\"value\":false}"))
                .andExpect(status().isNoContent());
        mvc.perform(owner.call(get(checklist))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.tickets").value(false));
        mvc.perform(other.call(get("/trips"))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(other.call(get(tripPath))).andExpect(status().isNotFound());
        mvc.perform(other.call(put(tripPath)).content(update)).andExpect(status().isNotFound());
        mvc.perform(other.call(delete(tripPath))).andExpect(status().isNotFound());
        mvc.perform(other.call(get(checklist))).andExpect(status().isNotFound());
        mvc.perform(other.call(put(checklist + "/tickets")).content("{\"value\":false}"))
                .andExpect(status().isNotFound());
        mvc.perform(other.call(delete(checklist + "/tickets"))).andExpect(status().isNotFound());

        mvc.perform(other.call(post("/trips")).content(TRIP)).andExpect(status().isOk());
        mvc.perform(owner.call(put(tripPath)).content(update)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));
        mvc.perform(owner.call(put(tripPath)).content(update)).andExpect(status().isConflict());
        mvc.perform(owner.call(delete(tripPath))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM trip_preparations WHERE owner_id='owner'", Integer.class))
                .isZero();
        mvc.perform(owner.call(get(tripPath))).andExpect(status().isNotFound());
        mvc.perform(owner.call(post("/trips")).content(TRIP)).andExpect(status().isConflict());
        mvc.perform(owner.call(put(tripPath)).content(update)).andExpect(status().isNotFound());
        mvc.perform(owner.call(put(checklist + "/tickets")).content("{\"value\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(other.call(get(tripPath))).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
    }

    private Client anonymous() throws Exception {
        MvcResult result = mvc.perform(get("/auth/session")).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").isEmpty()).andReturn();
        return client(result);
    }

    @Test
    void createsCompletionOnlyFromTheOwnedCurrentVersion() throws Exception {
        Client owner = authenticate(anonymous(), "register", "copy-owner");
        Client other = authenticate(anonymous(), "register", "copy-other");
        mvc.perform(owner.call(post("/trips")).content(TRIP)).andExpect(status().isOk());
        String copy = TRIP.replace("trip-one", "trip-copy");
        String fromOriginal = copy.replace("{\"draft\"", "{\"sourceId\":\"trip-one\",\"sourceVersion\":1,\"draft\"");
        mvc.perform(other.call(post("/trips")).content(fromOriginal)).andExpect(status().isNotFound());
        mvc.perform(owner.call(post("/trips")).content(copy.replace("{\"draft\"", "{\"sourceId\":\"trip-one\",\"draft\"")))
                .andExpect(status().isBadRequest());
        mvc.perform(owner.call(post("/trips")).content(copy.replace("{\"draft\"", "{\"sourceVersion\":1,\"draft\"")))
                .andExpect(status().isBadRequest());

        String update = TRIP.replace("{\"draft\"", "{\"version\":1,\"draft\"");
        mvc.perform(owner.call(put("/trips/trip-one")).content(update)).andExpect(status().isOk());
        mvc.perform(owner.call(post("/trips")).content(fromOriginal)).andExpect(status().isConflict());
        mvc.perform(owner.call(get("/trips/trip-copy"))).andExpect(status().isNotFound());
        String current = fromOriginal.replace("sourceVersion\":1", "sourceVersion\":2");
        mvc.perform(owner.call(post("/trips")).content(current)).andExpect(status().isOk());
        mvc.perform(owner.call(delete("/trips/trip-one"))).andExpect(status().isNoContent());
        mvc.perform(owner.call(post("/trips")).content(current.replace("trip-copy", "late-copy")))
                .andExpect(status().isNotFound());
        mvc.perform(owner.call(get("/trips/late-copy"))).andExpect(status().isNotFound());
    }

    @Test
    void reopensSavedAccountTripAndChecklistAfterApplicationRestart(@TempDir Path directory) throws Exception {
        String url = "jdbc:h2:file:" + directory.resolve("travel").toAbsolutePath();
        try (ConfigurableApplicationContext first = start(url)) {
            JdbcTemplate database = first.getBean(JdbcTemplate.class);
            String hash = first.getBean(PasswordEncoder.class).encode("sample-password");
            database.update("INSERT INTO users(username,password_hash) VALUES (?,?)", "traveler", hash);
            TripController trips = first.getBean(TripController.class);
            trips.create(() -> "traveler", mapper.readValue(TRIP, TripController.DraftRequest.class));
            trips.savePreparation(() -> "traveler", "trip-one", "checklist", "round-trip",
                    new TripController.PreparationRequest(mapper.readTree("true")));
        }
        try (ConfigurableApplicationContext second = start(url)) {
            var identity = second.getBean(AuthenticationManager.class)
                    .authenticate(UsernamePasswordAuthenticationToken.unauthenticated("traveler", "sample-password"));
            TripController trips = second.getBean(TripController.class);
            assertThat(trips.get(identity, "trip-one").draft().at("/trip/destination").textValue()).isEqualTo("西安");
            assertThat(trips.preparations(identity, "trip-one", "checklist").items().get("round-trip").booleanValue())
                    .isTrue();
        }
    }

    private ConfigurableApplicationContext start(String url) {
        return new SpringApplicationBuilder(Fixture.class).profiles("account-test")
                .run("--server.port=0", "--spring.datasource.url=" + url);
    }

    private Client authenticate(Client current, String action, String name) throws Exception {
        MvcResult result = mvc.perform(current.call(post("/auth/" + action)).content(credentials(name)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(name.toLowerCase(java.util.Locale.ROOT)))
                .andReturn();
        return client(result);
    }

    private Client client(MvcResult result) throws Exception {
        JsonNode state = mapper.readTree(result.getResponse().getContentAsByteArray());
        return new Client((MockHttpSession) result.getRequest().getSession(false), state.get("csrfToken").textValue());
    }

    private String credentials(String username) {
        return "{\"username\":\"" + username + "\",\"password\":\"sample-password\"}";
    }

    record Client(MockHttpSession session, String token) {
        MockHttpServletRequestBuilder call(MockHttpServletRequestBuilder request) {
            return request.session(session).header(TOKEN, token).contentType("application/json");
        }
    }
}
