package cn.huke.xingji.aicodehelper.controller;

import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.Day;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.ChatImportRequest;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.ImportedItinerary;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.ReplanRequest;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.TripRequest;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlanner;
import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlanner.GenerationFailedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ai/itineraries")
public class ItineraryController {
    private final ItineraryPlanner planner;

    public ItineraryController(ItineraryPlanner planner) {
        this.planner = planner;
    }

    /** 生成按天排列的旅行计划。 */
    @PostMapping
    public ItineraryPlan generate(@RequestBody TripRequest request) {
        if (!request.valid()) {
            throw new InvalidItineraryException();
        }
        return planner.generate(request);
    }

    /** 根据当前行程和用户要求重排指定一天。 */
    @PostMapping("/replan-day")
    public Day replanDay(@RequestBody ReplanRequest request) {
        if (!request.valid()) {
            throw new InvalidItineraryException();
        }
        return planner.replan(request);
    }

    /** 将对话中的旅行方案补全为可保存的行程，已提供的旅行参数由服务端保留。 */
    @PostMapping("/from-chat")
    public ImportedItinerary fromChat(@RequestBody ChatImportRequest request) {
        if (!request.valid()) {
            throw new InvalidItineraryException();
        }
        return planner.importChat(request);
    }

    @ExceptionHandler({InvalidItineraryException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalidItinerary() {
        return new ErrorResponse("行程参数不正确，请检查输入后再试。");
    }

    @ExceptionHandler(GenerationFailedException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    ErrorResponse generationFailed() {
        return new ErrorResponse("AI 暂时无法生成有效行程，请稍后重试。");
    }

    record ErrorResponse(String message) {
    }

    private static final class InvalidItineraryException extends RuntimeException {
    }
}
