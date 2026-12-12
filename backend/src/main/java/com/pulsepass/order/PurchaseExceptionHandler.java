package com.pulsepass.order;

import com.pulsepass.event.domain.EventRuleViolation;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "com.pulsepass.order")
public class PurchaseExceptionHandler {
  public static final String ERROR_CODE_ATTRIBUTE =
      PurchaseExceptionHandler.class.getName() + ".errorCode";
  public static final String REQUEST_ID_ATTRIBUTE =
      PurchaseExceptionHandler.class.getName() + ".requestId";

  @ExceptionHandler(PurchaseRuleViolation.class)
  public ResponseEntity<ErrorBody> purchaseRule(
      PurchaseRuleViolation failure, HttpServletRequest request) {
    request.setAttribute(ERROR_CODE_ATTRIBUTE, failure.code());
    return rule(failure.code(), failure.getMessage(), request);
  }

  @ExceptionHandler(EventRuleViolation.class)
  public ResponseEntity<ErrorBody> eventRule(
      EventRuleViolation failure, HttpServletRequest request) {
    request.setAttribute(ERROR_CODE_ATTRIBUTE, failure.code());
    return rule(failure.code(), failure.getMessage(), request);
  }

  private ResponseEntity<ErrorBody> rule(String code, String message, HttpServletRequest request) {
    return error(
        code.startsWith("INVALID_") ? 400 : code.endsWith("_NOT_FOUND") ? 404 : 409,
        code,
        message,
        request);
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class
  })
  public ResponseEntity<ErrorBody> invalid(Exception failure, HttpServletRequest request) {
    request.setAttribute(ERROR_CODE_ATTRIBUTE, "INVALID_REQUEST");
    return error(400, "INVALID_REQUEST", "请求字段或格式不合法", request);
  }

  @ExceptionHandler(DataAccessException.class)
  public ResponseEntity<ErrorBody> dependency(
      DataAccessException failure, HttpServletRequest request) {
    return error(503, "DEPENDENCY_UNAVAILABLE", "数据服务暂不可用，请保留原请求重试", request);
  }

  @ExceptionHandler({
    CannotAcquireLockException.class,
    QueryTimeoutException.class,
    TransactionTimedOutException.class
  })
  public ResponseEntity<ErrorBody> busy(Exception failure, HttpServletRequest request) {
    request.setAttribute(ERROR_CODE_ATTRIBUTE, "REQUEST_IN_PROGRESS");
    return error(409, "REQUEST_IN_PROGRESS", "请求暂时繁忙，请保留原请求重试", request);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorBody> unexpected(Exception failure, HttpServletRequest request) {
    return error(500, "INTERNAL_ERROR", "请求未能确认，请保留原请求重试", request);
  }

  private ResponseEntity<ErrorBody> error(
      int status, String code, String message, HttpServletRequest request) {
    var requestId =
        request.getAttribute(REQUEST_ID_ATTRIBUTE) instanceof String existing
            ? existing
            : UUID.randomUUID().toString();
    return ResponseEntity.status(status)
        .header("X-Request-Id", requestId)
        .body(new ErrorBody(code, message, requestId));
  }

  public record ErrorBody(String code, String message, String requestId) {}
}
