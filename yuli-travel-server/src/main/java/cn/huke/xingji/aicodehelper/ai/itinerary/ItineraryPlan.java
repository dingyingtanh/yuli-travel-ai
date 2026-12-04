package cn.huke.xingji.aicodehelper.ai.itinerary;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import dev.langchain4j.model.output.structured.Description;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 行程 JSON 契约及业务校验。金额使用人民币整元。 */
public record ItineraryPlan(List<Day> days) {
    private static final int MAX_DAYS = 14;
    private static final int MAX_ACTIVITIES = 12;
    private static final int MAX_COST = 9_999_999;
    private static final Set<String> PLANNING_STYLES = Set.of("budget", "relaxed", "family");
    private static final Set<String> COST_CATEGORIES = Set.of("transport", "lodging", "tickets", "food", "other");
    private static final Pattern TIME = Pattern.compile("(?:[01][0-9]|2[0-3]):[0-5][0-9]");
    private static final Pattern UNRESOLVED_LOCATION = Pattern.compile(
            "待定|待补[充全]|待确认|待填写|未确定|未知|未指定|未填写|^[-—/?？]+$"
                    + "|^(?:无|不详|待选|选填|暂无|附近|当地|TBD|N/A|unknown|null)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FREE_ACTIVITY = Pattern.compile(
            "免费|免门票|免票|无需购票|不收门票|无需门票|无需付费|不收费|零元|(?<![\\d.])0\\s*元(?!起)");
    private static final Pattern UNCERTAIN_FREE = Pattern.compile(
            "(?:非|未必|不是|不一定|不保证|是否|可能|不)(?:免费|免门票|免票)|(?:免费|免票)(?:与否|待确认|待核实)");

    boolean matches(int expectedDayCount) {
        if (days == null || days.size() != expectedDayCount) {
            return false;
        }
        for (int index = 0; index < days.size(); index++) {
            Day day = days.get(index);
            if (day == null || !day.matches(index + 1)) {
                return false;
            }
        }
        return true;
    }

    public record TripRequest(
            String destination,
            @JsonDeserialize(using = IntegerValue.class) Integer days,
            @JsonDeserialize(using = IntegerValue.class) Integer travelers,
            @JsonDeserialize(using = IntegerValue.class) Integer budget,
            String preferences,
            @Description("规划风格可选 budget、relaxed、family，未指定时用 null")
            @JsonInclude(JsonInclude.Include.NON_NULL) String planningStyle) {
        public boolean valid() {
            return textWithin(destination, 80) && !destination.isBlank()
                    && inRange(days, 1, MAX_DAYS) && inRange(travelers, 1, 30)
                    && validCost(budget) && textWithin(preferences, 500)
                    && (planningStyle == null || PLANNING_STYLES.contains(planningStyle));
        }
    }

    public record ReplanRequest(TripRequest trip, Day day, String instructions) {
        public boolean valid() {
            return trip != null && trip.valid() && day != null
                    && inRange(day.dayNumber(), 1, trip.days()) && day.isValidDraft()
                    && textWithin(instructions, 500);
        }
    }

    /** 从聊天方案或旧行程整理草稿。有既定 trip 时，人数、预算和天数沿用原值。 */
    public record ChatImportRequest(@JsonDeserialize(using = TextValue.class) String source,
                                    @JsonDeserialize(using = TextValue.class) String question, TripRequest trip) {
        public boolean valid() {
            return textWithin(source, 80_000) && !source.isBlank()
                    && (question == null || textWithin(question, 4_000))
                    && (trip == null || trip.valid());
        }
    }

    /** 导入后的草稿包含旅行信息及可直接编辑的每日活动。 */
    public record ImportedItinerary(TripRequest trip, List<Day> days) {
        public ImportedItinerary {
            if (days != null) {
                days = days.stream().map(day -> day == null ? null : day.withImportNotes()).toList();
            }
        }

        /** 模型推断的可选风格不影响实际活动。已有行程的风格由请求校验、原样保留。 */
        ImportedItinerary withRecognizedInferredStyle() {
            if (trip == null || trip.planningStyle() == null || PLANNING_STYLES.contains(trip.planningStyle())) {
                return this;
            }
            return new ImportedItinerary(new TripRequest(trip.destination(), trip.days(), trip.travelers(),
                    trip.budget(), trip.preferences(), null), days);
        }

        String validationIssue() {
            if (trip == null || !trip.valid()) return "TRIP_PARAMETERS";
            if (!new ItineraryPlan(days).matches(trip.days())) return "DAY_STRUCTURE";
            for (Day day : days) {
                for (Activity activity : day.activities()) {
                    String issue = activity.importIssue();
                    if (issue != null) return issue;
                }
            }
            return null;
        }
    }

    public record Day(
            @JsonDeserialize(using = IntegerValue.class) Integer dayNumber,
            String title,
            List<Activity> activities) {
        boolean matches(int expectedDayNumber) {
            return dayNumber != null && dayNumber == expectedDayNumber && isValidDraft() && !activities.isEmpty();
        }

        private boolean isValidDraft() {
            return textWithin(title, 100) && !title.isBlank()
                    && activities != null && activities.size() <= MAX_ACTIVITIES
                    && activities.stream().allMatch(activity -> activity != null && activity.isValid());
        }

        private Day withImportNotes() {
            if (activities == null) return this;
            return new Day(dayNumber, title,
                    activities.stream().map(item -> item == null ? null : item.withImportNotes()).toList());
        }
    }

    public record Activity(
            @Description("24 小时制 HH:mm，如 09:00") String time,
            String title,
            String location,
            String notes,
            @Description("全体出行人的单项费用，单位人民币整元；导入或补全必须给出估算，常规规划未知时可用 null")
            @JsonDeserialize(using = IntegerValue.class) Integer estimatedCost,
            @Description("费用分类，使用 transport、lodging、tickets、food、other 之一，无法分类时用 null")
            @JsonInclude(JsonInclude.Include.NON_NULL) String costCategory,
            @Description("已知活动地点的 WGS84 坐标，缺乏可靠坐标时使用 null")
            @JsonInclude(JsonInclude.Include.NON_NULL) Coordinates coordinates) {
        public Activity {
            // 兼容旧结果或模型返回的空分类，序列化时沿用原有字段结构。
            if (costCategory != null && costCategory.isBlank()) {
                costCategory = null;
            }
        }

        private boolean isValid() {
            return time != null && TIME.matcher(time).matches()
                    && textWithin(title, 120) && !title.isBlank()
                    && textWithin(location, 120) && textWithin(notes, 500) && validCost(estimatedCost)
                    && (costCategory == null || COST_CATEGORIES.contains(costCategory))
                    && (coordinates == null || coordinates.valid());
        }

        // 导入页承诺补全活动。常规规划和已有草稿仍允许空地点及未知费用。
        private String importIssue() {
            if (location.isBlank() || UNRESOLVED_LOCATION.matcher(location.strip()).find()) return "ACTIVITY_LOCATION";
            if (estimatedCost == null) return "ACTIVITY_COST";
            if (estimatedCost == 0) {
                String evidence = title + " " + notes;
                if (!FREE_ACTIVITY.matcher(evidence).find() || UNCERTAIN_FREE.matcher(evidence).find()) {
                    return "UNCONFIRMED_ZERO_COST";
                }
            }
            return null;
        }

        private Activity withImportNotes() {
            if (notes != null && !notes.isBlank()) return this;
            return new Activity(time, title, location, "行程时间和全员费用为规划参考，请在出发前核实开放情况及价格。",
                    estimatedCost, costCategory, coordinates);
        }
    }

    /** 活动地点的 WGS84 经纬度，使用十进制度。 */
    public record Coordinates(
            @Description("纬度，JSON 数字，范围 -90 至 90")
            @JsonDeserialize(using = CoordinateValue.class) BigDecimal latitude,
            @Description("经度，JSON 数字，范围 -180 至 180")
            @JsonDeserialize(using = CoordinateValue.class) BigDecimal longitude) {
        private static final BigDecimal MAX_LATITUDE = BigDecimal.valueOf(90);
        private static final BigDecimal MAX_LONGITUDE = BigDecimal.valueOf(180);

        private boolean valid() {
            return latitude != null && latitude.abs().compareTo(MAX_LATITUDE) <= 0
                    && longitude != null && longitude.abs().compareTo(MAX_LONGITUDE) <= 0;
        }
    }

    private static boolean textWithin(String value, int limit) {
        return value != null && value.length() <= limit;
    }

    private static boolean validCost(Integer cost) {
        return cost == null || inRange(cost, 0, MAX_COST);
    }

    private static boolean inRange(Integer value, int min, int max) {
        return value != null && value >= min && value <= max;
    }

    /** 避免 Jackson 在请求或模型结果中把小数截断为整元。 */
    public static final class IntegerValue extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.isExpectedNumberIntToken()) {
                return context.reportInputMismatch(Integer.class, "Expected a JSON integer");
            }
            return parser.getIntValue();
        }
    }

    /** 对话原文必须是 JSON 字符串，以免数字和布尔值被当作方案提交给模型。 */
    public static final class TextValue extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "Expected a JSON string");
            }
            return parser.getText();
        }
    }

    /** 仅接受 JSON 数字，并保留十进制精度后再校验地理边界。 */
    public static final class CoordinateValue extends JsonDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.currentToken().isNumeric() || parser.isNaN()) {
                return context.reportInputMismatch(BigDecimal.class, "Expected a finite JSON number");
            }
            return parser.getDecimalValue();
        }
    }
}
