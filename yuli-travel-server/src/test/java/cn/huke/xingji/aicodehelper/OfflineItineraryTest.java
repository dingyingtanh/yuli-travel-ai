package cn.huke.xingji.aicodehelper;

import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlanner;
import cn.huke.xingji.aicodehelper.controller.ItineraryController;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ItineraryController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(ItineraryPlanner.class)
@ActiveProfiles("env")
class OfflineItineraryTest {
    private static final String PATH = "/ai/itineraries";
    private static final String TRIP = """
            {"destination":"成都","days":2,"travelers":2,"budget":2500,"preferences":"少走路"}
            """;
    private static final String DAY = """
            {"dayNumber":2,"title":"室内活动","activities":[
              {"time":"14:00","title":"四川博物院","location":"","notes":"预约待核实","estimatedCost":null}
            ]}
            """;
    private static final String CHAT_DAY = """
            {"dayNumber":1,"title":"西湖","activities":[{"title":"游览苏堤","time":"08:00",
              "location":"杭州西湖苏堤","notes":"建议早上参观；免费开放，出发前核实。","estimatedCost":0}]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChatModel chatModel;

    @MockitoBean
    private ContentRetriever contentRetriever;

    @Test
    void importsAnEntireChatPlanWithoutSendingTheTextToRetrieval() throws Exception {
        String trip = """
                {"destination":"杭州","days":1,"travelers":2,"preferences":"","budget":null}
                """;
        giveModelResponse("{\"trip\":" + trip + ",\"days\":[" + CHAT_DAY + "]}");
        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"source":"上午游览苏堤，免费。","question":"去杭州玩一天"}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trip.destination").value("杭州"))
                .andExpect(jsonPath("$.trip.travelers").value(2))
                .andExpect(jsonPath("$.trip.budget").value(nullValue()))
                .andExpect(jsonPath("$.days[0].activities[0].estimatedCost").value(0));
        verify(chatModel).chat(assertArg((ChatRequest request) -> {
            assertThat(((SystemMessage) request.messages().get(0)).text())
                    .contains("未指定人数时使用 2 人", "价格待核实", "备选", "按原文的建议时长", "budget、relaxed、family");
            assertThat(((UserMessage) request.messages().get(1)).singleText())
                    .contains("上午游览苏堤", "去杭州玩一天", "导入或补全必须给出估算");
        }));
        verifyNoInteractions(contentRetriever);
    }

    @Test
    void ignoresUnrecognizedInferredStyleAndFillsOnlyMissingNotes() throws Exception {
        String trip = TRIP.replace("\"days\":2", "\"days\":1").replace("}", ",\"planningStyle\":\"摄影版\"}");
        String day = CHAT_DAY.replace("建议早上参观；免费开放，出发前核实。", "").replace("estimatedCost\":0", "estimatedCost\":60");
        giveModelResponse("{\"trip\":" + trip + ",\"days\":[" + day + "]}");

        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"source":"推荐一天慢游和摄影景点，费用大约60元"}
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trip.planningStyle").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.days[0].activities[0].estimatedCost").value(60))
                .andExpect(jsonPath("$.days[0].activities[0].notes").value(containsString("核实")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"景区免门票", "公园无需购票", "门票0元"})
    void acceptsExplicitZeroCostWording(String explanation) throws Exception {
        giveModelResponse("{\"days\":[" + CHAT_DAY.replace("免费开放", explanation) + "]}");
        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"source":"游览西湖","trip":%s}
                """.formatted(TRIP.replace("\"days\":2", "\"days\":1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[0].activities[0].estimatedCost").value(0))
                .andExpect(jsonPath("$.days[0].activities[0].notes").value(containsString(explanation)));
    }

    @Test
    void keepsTheOriginalTripWhenCompletingExistingDays() throws Exception {
        String firstDay = """
                {"dayNumber":1,"title":"成都慢游","activities":[{"title":"品尝川菜","time":"12:00",
                  "location":"成都宽窄巷子","notes":"建议时刻和地点，两人午餐估算，价格待核实。","estimatedCost":160}]}
                """;
        String secondDay = DAY.replace("\"location\":\"\"", "\"location\":\"成都四川博物院\"")
                .replace("预约待核实", "基本陈列免费，预约待核实").replace("estimatedCost\":null", "estimatedCost\":0");
        giveModelResponse("{\"days\":[" + firstDay + "," + secondDay + "]}");
        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"source":"补全这份两日草稿","trip":%s}
                """.formatted(tripWithStyle("\"family\""))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trip.destination").value("成都"))
                .andExpect(jsonPath("$.trip.travelers").value(2))
                .andExpect(jsonPath("$.trip.budget").value(2500))
                .andExpect(jsonPath("$.trip.preferences").value("少走路"))
                .andExpect(jsonPath("$.trip.planningStyle").value("family"))
                .andExpect(jsonPath("$.days[0].activities[0].estimatedCost").value(160))
                .andExpect(jsonPath("$.days.length()").value(2));
        verifyNoInteractions(contentRetriever);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"source\":123}", "{\"source\":\" \"}", "{\"source\":\"整理行程\",\"trip\":{}}"})
    void rejectsInvalidImportBeforeTheModelCall(String body) throws Exception {
        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(chatModel, contentRetriever);
    }

    @Test
    void rejectsOversizeConversationInput() throws Exception {
        for (String body : new String[]{
                "{\"source\":\"" + "游".repeat(80001) + "\"}",
                "{\"source\":\"游苏堤\",\"question\":\"" + "问".repeat(4001) + "\"}"}) {
            mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(chatModel, contentRetriever);
    }

    @ParameterizedTest
    @CsvSource({"杭州西湖苏堤,待定", "杭州西湖苏堤,附近待确认", "免费开放,核实开放时间", "免费开放,并非免费",
            "免费开放,成人票50元", "08:00,早上"})
    void rejectsPartialChatImports(String original, String incomplete) throws Exception {
        String result = "{\"trip\":" + TRIP + ",\"days\":[" + CHAT_DAY + ","
                + CHAT_DAY.replace("dayNumber\":1", "dayNumber\":2").replace(original, incomplete) + "]}";
        giveModelResponse(result);
        mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content("""
                {"source":"成都两日游，第二天游览博物院"}
                """))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.days").doesNotExist());
        verifyNoInteractions(contentRetriever);
    }

    @Test
    void rejectsMissingCostAndMismatchedDayCountWhenCompletingDraft() throws Exception {
        String request = "{\"source\":\"成都两天\",\"trip\":" + TRIP + "}";
        for (String days : new String[]{CHAT_DAY, CHAT_DAY + ","
                + CHAT_DAY.replace("dayNumber\":1", "dayNumber\":2").replace("estimatedCost\":0", "estimatedCost\":null")}) {
            giveModelResponse("{\"days\":[" + days + "]}");
            mockMvc.perform(post(PATH + "/from-chat").contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.days").doesNotExist());
        }
        verifyNoInteractions(contentRetriever);
    }

    @Test
    void returnsStructuredDaysAndQueriesKnowledgeBaseByDestination() throws Exception {
        giveModelResponse("{\"days\":[" + DAY.replace("\"dayNumber\":2", "\"dayNumber\":1") + "," + DAY + "]}");

        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(TRIP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(2))
                .andExpect(jsonPath("$.days[1].dayNumber").value(2))
                .andExpect(jsonPath("$.days[1].activities[0].estimatedCost").value(nullValue()))
                .andExpect(jsonPath("$.days[1].activities[0].costCategory").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.days[1].activities[0].coordinates").doesNotHaveJsonPath());

        verify(contentRetriever).retrieve(argThat(query -> query.text().equals("成都 旅游景点、交通与行程")));
    }

    @Test
    void replansTheSelectedDayWhenTheDraftHasNoActivities() throws Exception {
        giveModelResponse(DAY.replace("\"estimatedCost\":null", "\"estimatedCost\":null,\"costCategory\":\"tickets\""));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":{"dayNumber":2,"title":"逛公园","activities":[]},"instructions":"改成室内活动"}
                """.formatted(tripWithStyle("\"family\""))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dayNumber").value(2))
                .andExpect(jsonPath("$.activities[0].title").value("四川博物院"))
                .andExpect(jsonPath("$.activities[0].costCategory").value("tickets"));

        verify(chatModel).chat(assertArg((ChatRequest request) -> {
            assertThat(((SystemMessage) request.messages().get(0)).text()).contains("继续采用原有规划风格");
            assertThat(((UserMessage) request.messages().get(1)).singleText())
                    .contains("\"planningStyle\":\"family\"", "改成室内活动");
        }));
    }

    @ParameterizedTest
    @CsvSource({"30.65,104.07", "-90,-180", "90,180"})
    void replacesOneActivityAndReturnsValidCoordinates(double latitude, double longitude) throws Exception {
        String coordinates = """
                {"latitude":%s,"longitude":%s}
                """.formatted(latitude, longitude);
        giveModelResponse(dayWithCoordinates(coordinates));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":"景区关闭，只返回一项替代活动"}
                """.formatted(TRIP, dayWithCoordinates("null"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activities.length()").value(1))
                .andExpect(jsonPath("$.activities[0].coordinates.latitude").value(latitude))
                .andExpect(jsonPath("$.activities[0].coordinates.longitude").value(longitude));

        verify(chatModel).chat(assertArg((ChatRequest request) -> {
            assertThat(((SystemMessage) request.messages().get(0)).text())
                    .contains("WGS84", "缺乏可靠依据时将整个 coordinates 设为 null", "activities 只返回 1 项");
            assertThat(((UserMessage) request.messages().get(1)).singleText()).contains("只返回一项替代活动");
        }));
    }

    @Test
    void omitsExplicitNullCoordinatesFromTheResponse() throws Exception {
        giveModelResponse(dayWithCoordinates("null"));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, DAY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activities[0].coordinates").doesNotHaveJsonPath());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"latitude\":90.000000000000001,\"longitude\":0}",
            "{\"latitude\":0,\"longitude\":-180.1}",
            "{\"latitude\":1e309,\"longitude\":0}",
            "{\"latitude\":0,\"longitude\":NaN}",
            "{\"latitude\":\"30.65\",\"longitude\":104.07}",
            "{\"latitude\":30.65,\"longitude\":null}",
            "[]"
    })
    void rejectsInvalidDraftCoordinatesWithoutCallingModel(String coordinates) throws Exception {
        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, dayWithCoordinates(coordinates))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());

        verifyNoInteractions(chatModel, contentRetriever);
    }

    @Test
    void rejectsModelCoordinatesOutsideValidBounds() throws Exception {
        giveModelResponse(dayWithCoordinates("{\"latitude\":0,\"longitude\":181}"));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, DAY)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").isString());
    }

    @ParameterizedTest
    @CsvSource({"budget,优先安排公共交通", "relaxed,优先安排相邻地点", "family,优先安排适合家庭同行"})
    void sendsTheSelectedStyleWithTheOriginalBudgetAndPreferences(String style, String guidance) throws Exception {
        giveModelResponse("{\"days\":[" + DAY.replace("\"dayNumber\":2", "\"dayNumber\":1") + "," + DAY + "]}");

        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(tripWithStyle("\"" + style + "\"")))
                .andExpect(status().isOk());

        verify(chatModel).chat(assertArg((ChatRequest request) -> {
            assertThat(((SystemMessage) request.messages().get(0)).text()).contains(style + " " + guidance);
            assertThat(((UserMessage) request.messages().get(1)).singleText())
                    .contains("\"planningStyle\":\"" + style + "\"", "\"budget\":2500", "\"preferences\":\"少走路\"");
        }));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"luxury\"", "\"\"", "1", "{\"type\":\"budget\"}"})
    void rejectsInvalidStyleWithoutCallingModel(String styleAsJson) throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(tripWithStyle(styleAsJson)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());

        verifyNoInteractions(chatModel, contentRetriever);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\""})
    void acceptsEmptyModelCostCategoryWithoutChangingTheLegacyShape(String categoryAsJson) throws Exception {
        giveModelResponse(DAY.replace("\"estimatedCost\":null", "\"estimatedCost\":null,\"costCategory\":" + categoryAsJson));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, DAY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activities[0].costCategory").doesNotHaveJsonPath());
    }

    @Test
    void rejectsUnsupportedModelCostCategory() throws Exception {
        giveModelResponse(DAY.replace("\"estimatedCost\":null", "\"estimatedCost\":null,\"costCategory\":\"gifts\""));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, DAY)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").isString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "2500.5", "\"2500\"", "10000000"})
    void rejectsInvalidBudgetWithoutCallingModel(String budget) throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(TRIP.replace("2500", budget)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());

        verifyNoInteractions(chatModel, contentRetriever);
    }

    @Test
    void rejectsModelResponseForTheWrongDay() throws Exception {
        giveModelResponse(DAY.replace("\"dayNumber\":2", "\"dayNumber\":1"));

        mockMvc.perform(post(PATH + "/replan-day").contentType(MediaType.APPLICATION_JSON).content("""
                {"trip":%s,"day":%s,"instructions":""}
                """.formatted(TRIP, DAY)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void rejectsAnIncompleteOrMalformedModelPlan() throws Exception {
        giveModelResponse("{\"days\":[" + DAY + "]}");

        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(TRIP))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").isString());

        giveModelResponse("not-json-diagnostic");
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(TRIP))
                .andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("not-json-diagnostic"))));
    }

    @Test
    void hidesSupplierFailureDetails() throws Exception {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenThrow(new IllegalStateException("supplier-secret-example"));

        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(TRIP))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").isString())
                .andExpect(content().string(not(containsString("supplier-secret-example"))));
    }

    private void giveModelResponse(String result) {
        when(chatModel.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from(result)).build());
    }

    private String tripWithStyle(String styleAsJson) {
        return TRIP.replace("}", ",\"planningStyle\":" + styleAsJson + "}");
    }

    private String dayWithCoordinates(String coordinatesAsJson) {
        return DAY.replace("\"estimatedCost\":null", "\"estimatedCost\":null,\"coordinates\":" + coordinatesAsJson);
    }
}
