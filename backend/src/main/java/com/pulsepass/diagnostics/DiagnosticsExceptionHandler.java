package com.pulsepass.diagnostics;

import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "com.pulsepass.diagnostics")
public class DiagnosticsExceptionHandler {
  @ExceptionHandler(StatisticsQueryException.class)
  public ResponseEntity<ErrorBody> invalid(StatisticsQueryException failure) {
    return error(400, "INVALID_STATISTICS_QUERY", "统计筛选或分页参数不合法");
  }

  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  public ResponseEntity<ErrorBody> unavailable(Exception failure) {
    return error(503, "DIAGNOSTICS_UNAVAILABLE", "统计或诊断数据暂不可用");
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ErrorBody> unexpected(Exception failure) {
    return error(500, "INTERNAL_ERROR", "诊断请求未能完成");
  }

  private ResponseEntity<ErrorBody> error(int status, String code, String message) {
    var requestId = UUID.randomUUID().toString();
    return ResponseEntity.status(status)
        .header("X-Request-Id", requestId)
        .body(new ErrorBody(code, message, requestId));
  }

  public record ErrorBody(String code, String message, String requestId) {}
}
