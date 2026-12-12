package com.pulsepass.agent;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AgentChatController.class)
public class AgentExceptionHandler {
  private static final Logger LOG = LoggerFactory.getLogger(AgentExceptionHandler.class);

  @ExceptionHandler(AgentRequestException.class)
  ResponseEntity<ErrorBody> invalid(AgentRequestException failure, HttpServletRequest request) {
    String message =
        switch (failure.code()) {
          case "AGENT_REQUEST_TOO_LARGE" -> "Agent 请求体过大";
          case "UNSUPPORTED_MEDIA_TYPE" -> "请使用 application/json 请求";
          default -> "问题必须为非空文本且不超过 2000 字符，仅允许 question 字段";
        };
    return error(failure.status(), failure.code(), message, request);
  }

  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<ErrorBody> denied(HttpServletRequest request) {
    return error(403, "FORBIDDEN", "需要管理员身份", request);
  }

  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ResponseEntity<ErrorBody> unavailable(HttpServletRequest request) {
    return error(503, "AGENT_UNAVAILABLE", "Agent 依赖暂不可用", request);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ErrorBody> unexpected(HttpServletRequest request) {
    return error(500, "INTERNAL_ERROR", "Agent 请求未能完成", request);
  }

  private ResponseEntity<ErrorBody> error(
      int status, String code, String message, HttpServletRequest request) {
    String id = AgentChatController.requestId(request);
    LOG.info("event=agent_request_failed requestId={} code={} httpStatus={}", id, code, status);
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .header("X-Request-Id", id)
        .body(new ErrorBody(code, message, id));
  }

  public record ErrorBody(String code, String message, String requestId) {}
}
