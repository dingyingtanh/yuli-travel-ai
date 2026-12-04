package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.Coordinates;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.ActivitySnapshot;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.Change;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.Constraints;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.DaySnapshot;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.PreviewResponse;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.Proposal;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.ProposedActivity;

import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 用客户端确认的约束和当天快照验证模型草案。 */
final class CopilotPreviewValidator {
    private CopilotPreviewValidator() {
    }

    static PreviewResponse validate(DaySnapshot day, Constraints constraints, Proposal proposal) {
        List<String> originalOrder = day.activityIds();
        if (proposal == null || proposal.changes() == null || proposal.changes().isEmpty()
                || proposal.changes().size() > originalOrder.size()) {
            return PreviewResponse.rejected("AI 没有给出可应用的行程变化。", constraints);
        }
        if (proposal.order() == null || proposal.order().size() != originalOrder.size()
                || !new HashSet<>(proposal.order()).equals(new HashSet<>(originalOrder))) {
            return PreviewResponse.rejected("提案必须包含当天每项活动且只能排列一次。", constraints);
        }

        Map<String, ProposedActivity> activities = new HashMap<>();
        for (ActivitySnapshot activity : day.activities()) {
            activities.put(activity.id(), activity.activityWithTime(activity.time()));
        }

        Set<String> changedIds = new HashSet<>();
        List<Change> verifiedChanges = new ArrayList<>();
        Integer costDelta = 0;
        for (Change change : proposal.changes()) {
            if (change == null || !activities.containsKey(change.activityId()) || !changedIds.add(change.activityId())) {
                return PreviewResponse.rejected("提案包含不属于当天或重复修改的活动。", constraints);
            }
            if (constraints.lockedActivityIds().contains(change.activityId())) {
                return PreviewResponse.rejected("提案修改了已锁定的活动。", constraints);
            }

            ProposedActivity oldActivity = activities.get(change.activityId());
            ProposedActivity updated = checkedActivity(change, oldActivity);
            if (updated == null) {
                return PreviewResponse.rejected("提案中的活动变化无效。", constraints);
            }
            if (constraints.earliestTime() != null && updated.time().compareTo(constraints.earliestTime()) < 0) {
                return PreviewResponse.rejected("调整后的活动早于最早开始时间。", constraints);
            }
            if ("replace".equals(change.type())) {
                costDelta = addCostDifference(costDelta, oldActivity.estimatedCost(), updated.estimatedCost());
            }
            activities.put(change.activityId(), updated);
            verifiedChanges.add(new Change(change.type(), change.activityId(), updated));
        }

        if (constraints.maxExtraCost() != null) {
            if (costDelta == null) {
                return PreviewResponse.rejected("替代活动或原活动的费用待估算，无法确认新增预算。", constraints);
            }
            if (costDelta > constraints.maxExtraCost()) {
                return PreviewResponse.rejected("提案超出了确认的新增预算。", constraints);
            }
        }

        Set<String> warnings = new LinkedHashSet<>();
        if (constraints.earliestTime() != null && day.activities().stream()
                .anyMatch(activity -> !changedIds.contains(activity.id())
                        && activity.time().compareTo(constraints.earliestTime()) < 0)) {
            warnings.add("当天还有早于所选最早时间的原活动。本次时间条件用于移动或替换的活动。");
        }
        if (costDelta == null) {
            warnings.add("替代活动或原活动的费用待估算，暂无法计算新增费用。");
        }
        String timingError = checkTimes(originalOrder, proposal.order(), activities, changedIds, warnings);
        if (timingError != null) {
            return PreviewResponse.rejected(timingError, constraints);
        }
        return new PreviewResponse("ready", "请核对提案后再应用。", constraints, List.copyOf(verifiedChanges),
                List.copyOf(proposal.order()), costDelta, List.copyOf(warnings));
    }

    private static ProposedActivity checkedActivity(Change change, ProposedActivity original) {
        ProposedActivity proposed = change.activity();
        if (change.type() == null || proposed == null) {
            return null;
        }
        return switch (change.type()) {
            case "move" -> checkedMove(original, proposed);
            case "replace" -> proposed.valid() && (!original.title().equals(proposed.title())
                    || !original.location().equals(proposed.location())) ? proposed : null;
            default -> null;
        };
    }

    private static ProposedActivity checkedMove(ProposedActivity original, ProposedActivity proposed) {
        if (!CopilotContract.validTime(proposed.time()) || original.time().equals(proposed.time())
                || !sameWhenPresent(proposed.title(), original.title())
                || !sameWhenPresent(proposed.location(), original.location())
                || !sameWhenPresent(proposed.estimatedCost(), original.estimatedCost())
                || !sameWhenPresent(proposed.costCategory(), original.costCategory())
                || (proposed.notes() != null && !proposed.notes().isEmpty())
                || (proposed.coordinates() != null && !sameCoordinates(proposed.coordinates(), original.coordinates()))) {
            return null;
        }
        // 移动只使用模型给出的时刻，其他字段来自当天快照。
        return new ProposedActivity(proposed.time(), original.title(), original.location(), null,
                original.estimatedCost(), original.costCategory(), original.coordinates());
    }

    private static boolean sameWhenPresent(Object proposed, Object original) {
        return proposed == null || Objects.equals(proposed, original);
    }

    private static boolean sameCoordinates(Coordinates proposed, Coordinates original) {
        return original != null && proposed.latitude() != null && proposed.longitude() != null
                && proposed.latitude().compareTo(original.latitude()) == 0
                && proposed.longitude().compareTo(original.longitude()) == 0;
    }

    private static Integer addCostDifference(Integer total, Integer oldCost, Integer newCost) {
        return total == null || oldCost == null || newCost == null ? null : total + newCost - oldCost;
    }

    private static String checkTimes(List<String> originalOrder, List<String> order,
                                     Map<String, ProposedActivity> activities, Set<String> changedIds,
                                     Set<String> warnings) {
        for (int index = 1; index < order.size(); index++) {
            String fromId = order.get(index - 1);
            String toId = order.get(index);
            ProposedActivity from = activities.get(fromId);
            ProposedActivity to = activities.get(toId);
            if (from.time().compareTo(to.time()) >= 0) {
                return "活动开始时间相同或顺序不正确。";
            }
            if (!changedIds.contains(fromId) && !changedIds.contains(toId)
                    && originalOrder.indexOf(toId) - originalOrder.indexOf(fromId) == 1) {
                continue;
            }

            CopilotTravelTime travelTime = CopilotTravelTime.between(from.coordinates(), to.coordinates());
            if (travelTime.driveMinutes() == null) {
                warnings.add("部分受影响的相邻活动缺少坐标，通勤时间待估算。");
                continue;
            }
            long gap = ChronoUnit.MINUTES.between(LocalTime.parse(from.time()), LocalTime.parse(to.time()));
            if (gap < travelTime.driveMinutes()) {
                return "受影响的相邻活动间隔不足，无法满足驾车估时。";
            }
            if (gap < travelTime.walkMinutes()) {
                warnings.add("部分相邻活动的间隔不足以步行，建议核对交通方式。");
            }
            warnings.add("通勤采用直线估时，未计入活动时长和实际路况。");
        }
        return null;
    }
}
