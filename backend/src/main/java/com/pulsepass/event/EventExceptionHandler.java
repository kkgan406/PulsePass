package com.pulsepass.event;

import com.pulsepass.event.domain.EventRuleViolation;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "com.pulsepass.event")
public class EventExceptionHandler {
  @ExceptionHandler(EventRuleViolation.class)
  public ResponseEntity<ErrorBody> rule(EventRuleViolation failure) {
    int status =
        failure.code().startsWith("INVALID_") && !failure.code().equals("INVALID_EVENT_STATE")
            ? 400
            : failure.code().endsWith("_NOT_FOUND") ? 404 : 409;
    return error(status, failure.code(), failure.getMessage());
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class
  })
  public ResponseEntity<ErrorBody> badRequest(Exception failure) {
    return error(400, "INVALID_REQUEST", "请求字段或格式不合法");
  }

  @ExceptionHandler(DataAccessException.class)
  public ResponseEntity<ErrorBody> dependency(DataAccessException failure) {
    return error(503, "DEPENDENCY_UNAVAILABLE", "数据服务暂不可用");
  }

  private ResponseEntity<ErrorBody> error(int status, String code, String message) {
    var requestId = UUID.randomUUID().toString();
    return ResponseEntity.status(status)
        .header("X-Request-Id", requestId)
        .body(new ErrorBody(code, message, requestId));
  }

  public record ErrorBody(String code, String message, String requestId) {}
}
