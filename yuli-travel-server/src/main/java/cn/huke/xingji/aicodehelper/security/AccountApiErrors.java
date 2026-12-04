package cn.huke.xingji.aicodehelper.security;

import cn.huke.xingji.aicodehelper.account.AccountController;
import cn.huke.xingji.aicodehelper.trips.TripController;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** 私有接口仅返回用户可读的错误说明。 */
@RestControllerAdvice(assignableTypes = {AccountController.class, TripController.class})
public class AccountApiErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> rejected(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> malformed() {
        return ResponseEntity.badRequest().body(Map.of("message", "请求格式不正确。"));
    }
}
