package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.Coordinates;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.IntegerValue;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.TripRequest;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 单日行程预览接口与模型草案的结构。 */
public final class CopilotContract {
    private static final int MAX_ACTIVITIES = 12;
    private static final int MAX_COST = 9_999_999;
    private static final Set<String> COST_CATEGORIES = Set.of("transport", "lodging", "tickets", "food", "other");
    private static final BigDecimal MAX_LATITUDE = BigDecimal.valueOf(90);
    private static final BigDecimal MAX_LONGITUDE = BigDecimal.valueOf(180);
    private static final Pattern TIME = Pattern.compile("(?:[01][0-9]|2[0-3]):[0-5][0-9]");

    private CopilotContract() {
    }

    public record PreviewRequest(
            TripRequest trip,
            DaySnapshot day,
            @JsonDeserialize(using = TextValue.class) String instruction,
            Constraints constraints) {
        boolean valid() {
            return trip != null && trip.valid() && day != null && day.valid(trip.days())
                    && requiredText(instruction, 500)
                    && (constraints == null || constraints.valid(day.activityIds()));
        }
    }

    public record DaySnapshot(
            @JsonDeserialize(using = IntegerValue.class) Integer dayNumber,
            @JsonDeserialize(using = TextValue.class) String title,
            List<ActivitySnapshot> activities) {
        private boolean valid(int tripDays) {
            return dayNumber != null && dayNumber >= 1 && dayNumber <= tripDays && requiredText(title, 100)
                    && activities != null && !activities.isEmpty() && activities.size() <= MAX_ACTIVITIES
                    && activities.stream().allMatch(activity -> activity != null && activity.valid())
                    && new HashSet<>(activityIds()).size() == activities.size();
        }

        List<String> activityIds() {
            return activities.stream().map(ActivitySnapshot::id).toList();
        }
    }

    public record ActivitySnapshot(
            @JsonDeserialize(using = TextValue.class) String id,
            @JsonDeserialize(using = TextValue.class) String time,
            @JsonDeserialize(using = TextValue.class) String title,
            @JsonDeserialize(using = TextValue.class) String location,
            @JsonDeserialize(using = IntegerValue.class) Integer estimatedCost,
            @JsonInclude(JsonInclude.Include.NON_NULL) @JsonDeserialize(using = TextValue.class) String costCategory,
            @JsonInclude(JsonInclude.Include.NON_NULL) Coordinates coordinates) {
        private boolean valid() {
            return requiredText(id, 128) && activityWithTime(time).valid();
        }

        ProposedActivity activityWithTime(String newTime) {
            return new ProposedActivity(newTime, title, location, null, estimatedCost, costCategory, coordinates);
        }
    }

    public record Constraints(
            @JsonDeserialize(using = TextValue.class) String earliestTime,
            @JsonDeserialize(contentUsing = TextValue.class) List<String> lockedActivityIds,
            @JsonDeserialize(using = IntegerValue.class) Integer maxExtraCost) {
        boolean valid(List<String> activityIds) {
            return (earliestTime == null || validTime(earliestTime))
                    && (maxExtraCost == null || maxExtraCost >= 0)
                    && lockedActivityIds != null && lockedActivityIds.size() <= activityIds.size()
                    && new HashSet<>(lockedActivityIds).size() == lockedActivityIds.size()
                    && lockedActivityIds.stream().allMatch(id -> id != null && activityIds.contains(id));
        }
    }

    public record ProposedActivity(
            @JsonDeserialize(using = TextValue.class) String time,
            @JsonDeserialize(using = TextValue.class) String title,
            @JsonDeserialize(using = TextValue.class) String location,
            @JsonInclude(JsonInclude.Include.NON_NULL) @JsonDeserialize(using = TextValue.class) String notes,
            @JsonDeserialize(using = IntegerValue.class) Integer estimatedCost,
            @JsonInclude(JsonInclude.Include.NON_NULL) @JsonDeserialize(using = TextValue.class) String costCategory,
            @JsonInclude(JsonInclude.Include.NON_NULL) Coordinates coordinates) {
        boolean valid() {
            return validTime(time) && requiredText(title, 120) && textWithin(location, 120)
                    && (notes == null || textWithin(notes, 500))
                    && (estimatedCost == null || (estimatedCost >= 0 && estimatedCost <= MAX_COST))
                    && (costCategory == null || COST_CATEGORIES.contains(costCategory))
                    && (coordinates == null || validCoordinates(coordinates));
        }
    }

    public record Change(
            @JsonDeserialize(using = TextValue.class) String type,
            @JsonDeserialize(using = TextValue.class) String activityId,
            ProposedActivity activity) {
    }

    public record PreviewResponse(
            String status,
            String message,
            Constraints constraints,
            List<Change> changes,
            List<String> order,
            Integer costDelta,
            List<String> warnings) {
        public static PreviewResponse rejected(String message, Constraints constraints) {
            return noChanges("rejected", message, constraints);
        }

        static PreviewResponse noChanges(String status, String message, Constraints constraints) {
            return new PreviewResponse(status, message, constraints, List.of(), List.of(), null, List.of());
        }
    }

    record Interpretation(Boolean needsClarification, Constraints constraints) {
    }

    record Proposal(List<Change> changes, @JsonDeserialize(contentUsing = TextValue.class) List<String> order) {
    }

    static boolean validTime(String time) {
        return time != null && TIME.matcher(time).matches();
    }

    private static boolean requiredText(String text, int maxLength) {
        return textWithin(text, maxLength) && !text.isBlank();
    }

    private static boolean textWithin(String text, int maxLength) {
        return text != null && text.length() <= maxLength;
    }

    private static boolean validCoordinates(Coordinates coordinates) {
        return coordinates.latitude() != null && coordinates.latitude().abs().compareTo(MAX_LATITUDE) <= 0
                && coordinates.longitude() != null && coordinates.longitude().abs().compareTo(MAX_LONGITUDE) <= 0;
    }

    /** 拒绝将 JSON 数字或布尔值隐式转换成时间、编号或指令文本。 */
    public static final class TextValue extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "Expected JSON text");
            }
            return parser.getText();
        }
    }
}
