package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.PreviewRequest;
import cn.huke.xingji.aicodehelper.controller.ItineraryCopilotController;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ItineraryCopilotController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({CopilotPlanner.class, CopilotTelemetry.class})
@ActiveProfiles("env")
class OfflineCopilotTest {
    private static final String PATH = "/ai/itineraries/copilot/preview";
    private static final String TRIP = """
            {"destination":"苏州","days":2,"travelers":2,"budget":1000,"preferences":"少走路","planningStyle":"family"}
            """;
    private static final String DAY = """
            {"dayNumber":1,"title":"老城区","activities":[
              {"id":"a","time":"09:00","title":"公园","location":"园林","estimatedCost":40,
               "costCategory":"tickets","coordinates":{"latitude":31,"longitude":120},"notes":"不应传给模型"},
              {"id":"b","time":"11:00","title":"午餐","location":"餐厅","estimatedCost":100,
               "coordinates":{"latitude":31,"longitude":120.01}},
              {"id":"c","time":"14:00","title":"展览","location":"展厅","estimatedCost":null}
            ]}
            """;
    private static final String CONSTRAINTS = """
            {"earliestTime":"09:00","lockedActivityIds":["b"],"maxExtraCost":0}
            """;
    private static final String NO_HARD_BUDGET = CONSTRAINTS.replace("\"maxExtraCost\":0", "\"maxExtraCost\":null");
    private static final String ORIGINAL_ORDER = "[\"a\",\"b\",\"c\"]";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private CopilotTelemetry telemetry;

    @MockitoBean
    private ChatModel chatModel;

    @Test
    void extractsConstraintsWithoutPlanningOrExposingUnneededData() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from("""
                {"needsClarification":false,"constraints":{"earliestTime":"10:00","lockedActivityIds":["b"],"maxExtraCost":0}}
                """)));

        request(DAY, null, "十点开始，保留午餐，不能增加预算")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("confirm_constraints"))
                .andExpect(jsonPath("$.constraints.earliestTime").value("10:00"))
                .andExpect(jsonPath("$.constraints.lockedActivityIds[0]").value("b"))
                .andExpect(jsonPath("$.constraints.maxExtraCost").value(0))
                .andExpect(jsonPath("$.changes").isEmpty())
                .andExpect(jsonPath("$.order").isEmpty());

        verify(chatModel).chat(assertArg((ChatRequest result) -> {
            assertThat(result.toolSpecifications()).isEmpty();
            assertThat(((UserMessage) result.messages().get(1)).singleText()).contains("保留午餐", "\"id\":\"b\"")
                    .doesNotContain("不应传给模型", "coordinates", "estimatedCost", "family");
        }));
    }

    @Test
    void asksForClarificationWhenModelCannotResolveALock() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from("""
                {"needsClarification":false,"constraints":{"earliestTime":null,"lockedActivityIds":["outside"],"maxExtraCost":null}}
                """)));

        request(DAY, null, "保留重要活动")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_clarification"))
                .andExpect(jsonPath("$.constraints").value(nullValue()))
                .andExpect(jsonPath("$.changes").isEmpty());
    }

    @Test
    void executesAllReadOnlyToolsAndUsesConfirmedConstraintsAndStyle() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenAnswer(invocation -> {
            ChatRequest result = invocation.getArgument(0);
            assertThat(result.toolSpecifications()).extracting(ToolSpecification::name)
                    .containsExactly("read_day", "estimate_travel", "sum_day_cost");
            if (result.messages().size() == 2) {
                assertThat(((SystemMessage) result.messages().get(0)).text()).contains("family 优先家庭活动");
                assertThat(((UserMessage) result.messages().get(1)).singleText()).contains("\"planningStyle\":\"family\"",
                        "\"earliestTime\":\"09:00\"", "\"lockedActivityIds\":[\"b\"]", "\"maxExtraCost\":0", "少走路")
                        .doesNotContain("园林", "不应传给模型", "coordinates");
                return answer(AiMessage.from(tool("1", "read_day", "{}"),
                        tool("2", "estimate_travel", "{\"fromId\":\"a\",\"toId\":\"b\"}"),
                        tool("3", "sum_day_cost", "{}")));
            }
            List<ToolExecutionResultMessage> toolResults = result.messages().stream()
                    .filter(ToolExecutionResultMessage.class::isInstance).map(ToolExecutionResultMessage.class::cast).toList();
            assertThat(toolResults).hasSize(3);
            assertThat(toolResults.get(0).text()).contains("园林", "coordinates").doesNotContain("不应传给模型");
            assertThat(mapper.readTree(toolResults.get(1).text()).path("walkMinutes").intValue()).isEqualTo(13);
            assertThat(mapper.readTree(toolResults.get(1).text()).path("driveMinutes").intValue()).isEqualTo(2);
            assertThat(mapper.readTree(toolResults.get(2).text()).path("estimatedTotal").intValue()).isEqualTo(140);
            assertThat(mapper.readTree(toolResults.get(2).text()).path("unknownCount").intValue()).isEqualTo(1);
            return answer(AiMessage.from(proposal(move("a", "10:00"), ORIGINAL_ORDER)));
        });

        request(DAY, CONSTRAINTS, "想晚点出发，文字提到的预算为 200 元")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.constraints.maxExtraCost").value(0))
                .andExpect(jsonPath("$.changes[0].activity.title").value("公园"))
                .andExpect(jsonPath("$.changes[0].activity.estimatedCost").value(40))
                .andExpect(jsonPath("$.changes[0].activity.coordinates.longitude").value(120))
                .andExpect(jsonPath("$.costDelta").value(0));
        verify(chatModel, times(2)).chat(any(ChatRequest.class));
    }

    @Test
    void permitsPassiveRepositioningOfLockedActivity() throws Exception {
        modelProposal(move("a", "12:00"), "[\"b\",\"a\",\"c\"]");

        request(DAY, CONSTRAINTS, "公园移到午餐后")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.order[0]").value("b"))
                .andExpect(jsonPath("$.changes[0].activityId").value("a"));
    }

    @Test
    void movingAnUnpricedActivityCostsZeroAndWarnsAboutMissingCoordinates() throws Exception {
        modelProposal(move("c", "15:00"), ORIGINAL_ORDER);

        request(DAY, CONSTRAINTS, "推迟展览")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.costDelta").value(0))
                .andExpect(jsonPath("$.warnings", hasItem(containsString("缺少坐标"))));
    }

    @Test
    void checksOnlyAffectedAdjacentPairsForTravelTime() throws Exception {
        String withLongUnchangedLeg = DAY.replace("\"longitude\":120.01", "\"longitude\":140");
        modelProposal(move("c", "15:00"), ORIGINAL_ORDER);

        request(withLongUnchangedLeg, CONSTRAINTS, "推迟展览")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"));
    }

    @Test
    void rejectsUnreachableReplacementUsingTheNewCoordinates() throws Exception {
        String activity = """
                {"type":"replace","activityId":"a","activity":{"time":"10:00","title":"另一个园林","location":"远处",
                 "estimatedCost":40,"coordinates":{"latitude":31,"longitude":140}}}
                """;
        modelProposal(activity, ORIGINAL_ORDER);

        assertRejected(request(DAY, CONSTRAINTS, "换一家附近的景点"), "驾车估时");
    }

    @Test
    void validatesEarliestStartAndLockedActivity() throws Exception {
        modelProposal(move("a", "08:30"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "希望早些出发"), "最早开始");

        modelProposal(move("b", "12:00"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "晚点吃午餐"), "已锁定");
    }

    @Test
    void afternoonStartOnlyAppliesToChangedActivities() throws Exception {
        String afternoonConstraints = CONSTRAINTS.replace("09:00", "14:00");
        modelProposal(move("c", "14:30"), ORIGINAL_ORDER);
        request(DAY, afternoonConstraints, "下午两点后再出发，保留上午安排")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ready"));

        modelProposal(move("c", "13:30"), ORIGINAL_ORDER);
        assertRejected(request(DAY, afternoonConstraints, "下午两点后再出发，保留上午安排"), "最早开始");
    }

    @Test
    void enforcesAnExplicitZeroExtraBudget() throws Exception {
        modelProposal(replace("45"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "换价格相近的活动"), "新增预算");

        modelProposal(replace("35"), ORIGINAL_ORDER);
        request(DAY, CONSTRAINTS, "换更便宜的活动")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.costDelta").value(-5));
    }

    @Test
    void rejectsUnknownCostUnderHardBudgetAndWarnsOtherwise() throws Exception {
        modelProposal(replace("null"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "换室内活动"), "无法确认新增预算");

        modelProposal(replace("null"), ORIGINAL_ORDER);
        request(DAY, NO_HARD_BUDGET, "换室内活动")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"))
                .andExpect(jsonPath("$.costDelta").value(nullValue()))
                .andExpect(jsonPath("$.warnings", hasItem(containsString("费用待估算"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[\"a\",\"b\",\"outside\"]", "[\"a\",\"b\",\"b\"]", "[\"a\",\"b\"]"})
    void rejectsInvalidOrder(String order) throws Exception {
        modelProposal(move("a", "10:00"), order);
        assertRejected(request(DAY, CONSTRAINTS, "出发晚一点"), "每项活动");
    }

    @Test
    void rejectsEmptyNoopAndMateriallyChangedMoves() throws Exception {
        modelProposal("", ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "没有变化"), "没有给出");
        modelProposal(move("a", "09:00"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "维持同一时间"), "活动变化无效");
        modelProposal("{\"type\":\"move\",\"activityId\":\"a\",\"activity\":{\"time\":\"10:00\",\"title\":\"冒名\"}}",
                ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "出发晚一点"), "活动变化无效");
    }

    @Test
    void rejectsForeignAndDuplicateChanges() throws Exception {
        modelProposal(move("outside", "10:00"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "早上少走路"), "不属于当天");
        modelProposal(move("a", "10:00") + "," + move("a", "10:15"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "早上少走路"), "重复修改");
    }

    @Test
    void rejectsDuplicateTimesAndWrongChronology() throws Exception {
        modelProposal(move("a", "11:00"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "活动安排同一时间"), "开始时间");
        modelProposal(move("a", "12:30"), ORIGINAL_ORDER);
        assertRejected(request(DAY, CONSTRAINTS, "午餐之后去公园"), "顺序");
    }

    @Test
    void rejectsIllegalInputWithoutInvokingModel() throws Exception {
        request(DAY, CONSTRAINTS.replace("[\"b\"]", "[\"outside\"]"), "晚些出发")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value("rejected"));
        request(DAY, CONSTRAINTS.replace("\"maxExtraCost\":0", "\"maxExtraCost\":0.5"), "晚些出发")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value("rejected"));
        request(DAY, CONSTRAINTS, "长".repeat(501)).andExpect(status().isBadRequest());
        request(DAY.replace("\"id\":\"c\"", "\"id\":\"a\""), CONSTRAINTS, "晚些出发")
                .andExpect(status().isBadRequest());
        verifyNoInteractions(chatModel);
    }

    @Test
    void rejectsUnavailableToolsAndActivityIdsWithoutLeakingTheirArguments() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from(tool("1", "shell", "{}"))));
        request(DAY, CONSTRAINTS, "晚些出发").andExpect(status().isBadGateway());

        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from(
                tool("1", "estimate_travel", "{\"fromId\":\"a\",\"toId\":\"outside-secret\"}"))));
        request(DAY, CONSTRAINTS, "晚些出发").andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("outside-secret"))));
    }

    @Test
    void boundsModelToolCalls() throws Exception {
        List<ToolExecutionRequest> requests = IntStream.range(0, 7)
                .mapToObj(index -> tool("id-" + index, "read_day", "{}")).toList();
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from(requests)));

        request(DAY, CONSTRAINTS, "晚些出发").andExpect(status().isBadGateway());
        verify(chatModel, times(1)).chat(any(ChatRequest.class));
    }

    @Test
    void requiresTheModelToReadTheDayBeforeProposingChanges() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from(proposal(move("a", "10:00"), ORIGINAL_ORDER))));

        request(DAY, CONSTRAINTS, "晚些出发").andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value("rejected"));
    }

    @Test
    void sanitizesProviderAndModelParsingFailures() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from("MODEL-SECRET-TEXT")));
        request(DAY, null, "晚些出发").andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("MODEL-SECRET-TEXT"))));

        when(chatModel.chat(any(ChatRequest.class))).thenThrow(new IllegalStateException("PROVIDER-SECRET-TEXT"));
        request(DAY, null, "晚些出发").andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("PROVIDER-SECRET-TEXT"))));
    }

    @Test
    void returnsWhenTheRequestDeadlineExpires() throws Exception {
        when(chatModel.chat(any(ChatRequest.class))).thenAnswer(invocation -> {
            Thread.sleep(5000);
            return answer(AiMessage.from("{}"));
        });
        CopilotPlanner bounded = new CopilotPlanner(chatModel, mapper, telemetry, Duration.ofMillis(50));
        try {
            PreviewRequest input = mapper.readValue(requestBody(DAY, null, "晚些出发"), PreviewRequest.class);
            assertTimeout(Duration.ofSeconds(2), () -> assertThatThrownBy(() -> bounded.preview(input))
                    .isInstanceOf(CopilotPlanner.UnavailableException.class).hasNoCause());
        } finally {
            bounded.stopModelCalls();
        }
    }

    private void assertRejected(ResultActions result, String messagePart) throws Exception {
        result.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("rejected"))
                .andExpect(jsonPath("$.message").value(containsString(messagePart)))
                .andExpect(jsonPath("$.changes").isEmpty()).andExpect(jsonPath("$.order").isEmpty());
    }

    private ResultActions request(String day, String constraints, String instruction) throws Exception {
        return mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(day, constraints, instruction)));
    }

    private String requestBody(String day, String constraints, String instruction) throws JsonProcessingException {
        return """
                {"trip":%s,"day":%s,"instruction":%s%s}
                """.formatted(TRIP, day, mapper.writeValueAsString(instruction),
                constraints == null ? "" : ",\"constraints\":" + constraints);
    }

    private void modelProposal(String changes, String order) {
        when(chatModel.chat(any(ChatRequest.class))).thenReturn(answer(AiMessage.from(tool("1", "read_day", "{}"))),
                answer(AiMessage.from(proposal(changes, order))));
    }

    private static String move(String id, String time) {
        return "{\"type\":\"move\",\"activityId\":\"%s\",\"activity\":{\"time\":\"%s\"}}".formatted(id, time);
    }

    private static String replace(String cost) {
        return """
                {"type":"replace","activityId":"a","activity":{"time":"10:00","title":"室内展览","location":"美术馆",
                 "estimatedCost":%s,"costCategory":"tickets"}}
                """.formatted(cost);
    }

    private static String proposal(String changes, String order) {
        return "{\"changes\":[%s],\"order\":%s}".formatted(changes, order);
    }

    private static ChatResponse answer(AiMessage message) {
        return ChatResponse.builder().aiMessage(message).build();
    }

    private static ToolExecutionRequest tool(String id, String name, String arguments) {
        return ToolExecutionRequest.builder().id(id).name(name).arguments(arguments).build();
    }
}
