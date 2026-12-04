package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.ActivitySnapshot;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.DaySnapshot;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 每次预览请求独享的只读工具，只能访问请求传入的当天快照。 */
final class CopilotTools {
    private static final JsonObjectSchema NO_PARAMETERS = JsonObjectSchema.builder()
            .additionalProperties(false).build();
    static final List<ToolSpecification> SPECIFICATIONS = List.of(
            ToolSpecification.builder().name("read_day").description("读取当前这一天的活动编号、时刻、地点和预计费用。")
                    .parameters(NO_PARAMETERS).build(),
            ToolSpecification.builder().name("estimate_travel").description("按地点坐标估算步行和驾车分钟数。")
                    .parameters(JsonObjectSchema.builder().addStringProperty("fromId").addStringProperty("toId")
                            .required("fromId", "toId").additionalProperties(false).build()).build(),
            ToolSpecification.builder().name("sum_day_cost").description("汇总当天已估算费用和待估算活动数。")
                    .parameters(NO_PARAMETERS).build()
    );

    private final DaySnapshot day;
    private final Map<String, ActivitySnapshot> activities;
    private final ObjectMapper mapper;
    private final ObjectReader strictArguments;
    private boolean readDay;

    CopilotTools(DaySnapshot day, ObjectMapper mapper) {
        this.day = day;
        this.activities = day.activities().stream().collect(Collectors.toUnmodifiableMap(ActivitySnapshot::id,
                Function.identity()));
        this.mapper = mapper;
        this.strictArguments = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    ToolExecutionResultMessage execute(ToolExecutionRequest request) {
        if (request.name() == null) {
            throw new IllegalArgumentException("Missing tool name");
        }
        try {
            JsonNode arguments = readArguments(request.arguments());
            Object result = switch (request.name()) {
                case "read_day" -> readDay(arguments);
                case "estimate_travel" -> estimateTravel(arguments);
                case "sum_day_cost" -> sumCost(arguments);
                default -> throw new IllegalArgumentException("Unknown tool");
            };
            return ToolExecutionResultMessage.from(request, mapper.writeValueAsString(result));
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid tool arguments or result");
        }
    }

    boolean hasReadDay() {
        return readDay;
    }

    private JsonNode readArguments(String json) throws JsonProcessingException {
        if (json == null || json.length() > 1024) {
            throw new IllegalArgumentException("Invalid tool arguments");
        }
        JsonNode arguments = strictArguments.readTree(json);
        if (arguments == null || !arguments.isObject()) {
            throw new IllegalArgumentException("Expected tool argument object");
        }
        return arguments;
    }

    private DaySnapshot readDay(JsonNode arguments) {
        requireNoArguments(arguments);
        readDay = true;
        return day;
    }

    private CopilotTravelTime estimateTravel(JsonNode arguments) {
        ActivitySnapshot from = activityArgument(arguments, "fromId");
        ActivitySnapshot to = activityArgument(arguments, "toId");
        if (arguments.size() != 2 || from == null || to == null) {
            throw new IllegalArgumentException("Unknown activity or invalid route arguments");
        }
        return CopilotTravelTime.between(from.coordinates(), to.coordinates());
    }

    private ActivitySnapshot activityArgument(JsonNode arguments, String key) {
        JsonNode value = arguments.path(key);
        return value.isTextual() ? activities.get(value.textValue()) : null;
    }

    private Map<String, Integer> sumCost(JsonNode arguments) {
        requireNoArguments(arguments);
        int knownTotal = 0;
        int unknownCount = 0;
        for (ActivitySnapshot activity : day.activities()) {
            if (activity.estimatedCost() == null) {
                unknownCount++;
            } else {
                knownTotal += activity.estimatedCost();
            }
        }
        return Map.of("estimatedTotal", knownTotal, "unknownCount", unknownCount);
    }

    private void requireNoArguments(JsonNode arguments) {
        if (!arguments.isEmpty()) {
            throw new IllegalArgumentException("Tool does not accept arguments");
        }
    }
}
