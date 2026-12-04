package cn.huke.xingji.aicodehelper.controller;

import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.PreviewRequest;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotContract.PreviewResponse;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotPlanner;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotPlanner.InvalidRequestException;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotPlanner.UnavailableException;
import cn.huke.xingji.aicodehelper.ai.itinerary.copilot.CopilotTelemetry;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ai/itineraries/copilot")
public class ItineraryCopilotController {
    private final CopilotPlanner planner;
    private final CopilotTelemetry telemetry;

    public ItineraryCopilotController(CopilotPlanner planner, CopilotTelemetry telemetry) {
        this.planner = planner;
        this.telemetry = telemetry;
    }

    /** 提取单日约束或验证变更预览，由客户端决定是否应用。 */
    @PostMapping("/preview")
    public PreviewResponse preview(@RequestBody PreviewRequest request) {
        return telemetry.runRequest(() -> planner.preview(request));
    }

    @ExceptionHandler({InvalidRequestException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    PreviewResponse invalidRequest() {
        return PreviewResponse.rejected("行程或调度条件无效，请检查后重试。", null);
    }

    @ExceptionHandler(UnavailableException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    PreviewResponse unavailable() {
        return PreviewResponse.rejected("AI 暂时无法生成调度预览，请稍后重试。", null);
    }
}
