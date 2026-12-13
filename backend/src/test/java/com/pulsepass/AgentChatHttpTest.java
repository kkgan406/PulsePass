package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pulsepass.agent.*;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentChatHttpTest extends OrderHttpTestSupport {
  @MockitoBean ModelAdapter model;
  @MockitoSpyBean RuntimeDiagnostics runtime;
  @MockitoSpyBean AgentChat chat;
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(AgentChatController.class);

  @BeforeEach
  void capture() {
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(logs);
    logs.stop();
  }

  private HttpResponse<String> raw(Browser browser, String body, String contentType, String suffix)
      throws Exception {
    var csrf = body(browser.get("/api/auth/csrf"));
    return browser.client.send(
        HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/admin/agent/chat" + suffix))
            .header("Content-Type", contentType)
            .header(csrf.path("headerName").asText(), csrf.path("token").asText())
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private void errorResponse(HttpResponse<String> response, int status, String code)
      throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    var data = body(response);
    assertThat(data.path("code").asText()).isEqualTo(code);
    assertThat(response.headers().firstValue("X-Request-Id"))
        .contains(data.path("requestId").asText());
    assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    assertThat(response.body()).doesNotContain("secret-value", "jdbc:", "stackTrace");
  }

  @Test
  void anonymousUserAndMissingCsrfStopBeforeModelOrRuntimeReads() throws Exception {
    assertThat(
            browser()
                .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "test"), true)
                .statusCode())
        .isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .sendJson(
                    "POST",
                    "/api/admin/agent/chat",
                    Map.of("question", "test", "role", "ADMIN"),
                    true)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            login("demo-admin")
                .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "test"), false)
                .statusCode())
        .isEqualTo(403);
    verifyNoInteractions(model);
    verify(runtime, never()).health();
    verify(chat, never()).ask(anyString());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "null",
        "[]",
        "{\"question\":null}",
        "{\"question\":42}",
        "{\"question\":\" \"}",
        "{\"question\":\"x\",\"role\":\"ADMIN\"}",
        "{\"question\":\"x\",\"question\":\"y\"}",
        "{\"question\":\"x\"} {}",
        "not-json"
      })
  void invalidInputIsRejectedWithSafeErrorBeforeStartingChat(String input) throws Exception {
    errorResponse(
        raw(login("demo-admin"), input, "application/json", ""), 400, "INVALID_AGENT_QUESTION");
    verify(chat, never()).ask(anyString());
    verifyNoInteractions(model);
  }

  @Test
  void lengthBodyContentTypeAndQueryBoundariesCannotOverrideServerSettings() throws Exception {
    var admin = login("demo-admin");
    errorResponse(
        raw(
            admin,
            json.writeValueAsString(Map.of("question", "x".repeat(2001))),
            "application/json",
            ""),
        400,
        "INVALID_AGENT_QUESTION");
    errorResponse(
        raw(admin, " ".repeat(8193), "application/json", ""), 413, "AGENT_REQUEST_TOO_LARGE");
    errorResponse(
        raw(admin, "{\"question\":\"x\"}", "text/plain", ""), 415, "UNSUPPORTED_MEDIA_TYPE");
    errorResponse(
        raw(admin, "{\"question\":\"x\"}", "application/json", "?model=secret-value"),
        400,
        "INVALID_AGENT_QUESTION");
    verify(chat, never()).ask(anyString());
    verifyNoInteractions(model);
  }

  @Test
  void productRouteReturnsRealEvidenceAndCorrelatedSafeExecutionLog() throws Exception {
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(model.complete(anyList(), any()))
        .thenReturn(
            new ModelAdapter.Turn(
                null, List.of(new ModelAdapter.ToolCall("health", "get_system_health", "{}"))))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              var evidence = json.readTree(history.get(3).content());
              var finalContent = json.createObjectNode();
              finalContent
                  .putArray("claims")
                  .addObject()
                  .put("evidenceId", evidence.path("evidenceId").asText())
                  .put("field", "/database")
                  .put("value", "UP");
              return new ModelAdapter.Turn(finalContent.toString(), List.of());
            });
    var response =
        login("demo-admin")
            .sendJson(
                "POST",
                "/api/admin/agent/chat",
                Map.of("question", "secret-value 请检查健康"),
                true,
                Map.of("X-Request-Id", "secret-value"));
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    var result = body(response);
    assertThat(result.path("status").asText()).isEqualTo("COMPLETE");
    assertThat(result.path("modelMode").asText()).isEqualTo("MOCK");
    assertThat(result.path("answerMode").asText()).isEqualTo("VERIFIED_CLAIMS");
    assertThat(result.path("answer").asText()).contains("数据库访问链路状态：UP");
    assertThat(result.path("evidence")).hasSize(1);
    assertThat(result.path("evidence").get(0).path("executionId").asText())
        .isEqualTo(result.path("executionId").asText());
    var requestId = response.headers().firstValue("X-Request-Id").orElseThrow();
    assertThat(requestId).matches("[0-9a-f-]{36}").isNotEqualTo("secret-value");
    assertThat(logs.list)
        .anySatisfy(
            log ->
                assertThat(log.getFormattedMessage())
                    .contains(
                        "event=agent_completed",
                        "requestId=" + requestId,
                        "executionId=" + result.path("executionId").asText(),
                        "status=COMPLETE",
                        "modelMode=MOCK"));
    assertThat(logs.list)
        .allSatisfy(
            log -> assertThat(log.getFormattedMessage()).doesNotContain("secret-value", "请检查健康"));
    assertThat(response.body()).doesNotContain("secret-value", "untrustedModelText");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void healthQuestionReturnsADirectEvidenceBackedConclusion(boolean healthy) throws Exception {
    if (!healthy)
      doReturn(new RuntimeDiagnostics.Health("DOWN", "UP", "DOWN", java.time.Instant.now()))
          .when(runtime)
          .health();
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(model.complete(anyList(), any()))
        .thenReturn(
            new ModelAdapter.Turn(
                null, List.of(new ModelAdapter.ToolCall("health", "get_system_health", "{}"))))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              var evidence = json.readTree(history.get(3).content());
              var content = json.createObjectNode();
              var claims = content.putArray("claims");
              for (var field : List.of("status", "service", "database"))
                claims
                    .addObject()
                    .put("evidenceId", evidence.path("evidenceId").asText())
                    .put("field", "/" + field)
                    .set("value", evidence.path("data").get(field));
              return new ModelAdapter.Turn(content.toString(), List.of());
            });
    var response =
        login("demo-admin")
            .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "现在系统状态正常吗？"), true);
    assertThat(response.statusCode()).isEqualTo(200);
    var result = body(response);
    assertThat(result.path("status").asText()).isEqualTo("COMPLETE");
    assertThat(result.path("answer").asText())
        .startsWith(healthy ? "结论：本次采集时系统状态正常" : "结论：本次采集发现系统状态异常")
        .contains("依据：");
    assertThat(result.path("facts")).hasSize(3);
    var evidence = result.path("evidence").get(0);
    for (var fact : result.path("facts")) {
      assertThat(fact.path("value"))
          .isEqualTo(evidence.path("data").at(fact.path("field").asText()));
      assertThat(result.path("answer").asText())
          .contains("[" + fact.path("evidenceId").asText() + "]", fact.path("observedAt").asText());
    }
  }

  @Test
  void modelUnavailableReturnsStructuredFailedExecutionWithNoInventedFacts() throws Exception {
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(model.complete(anyList(), any())).thenThrow(new ModelCallException("secret-value"));
    var response =
        login("demo-admin")
            .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "test"), true);
    assertThat(response.statusCode()).isEqualTo(200);
    var result = body(response);
    assertThat(result.path("status").asText()).isEqualTo("FAILED");
    assertThat(result.path("facts")).isEmpty();
    assertThat(result.path("answer").asText()).contains("无法判断");
    assertThat(response.body()).doesNotContain("secret-value");
  }

  @Test
  void unexpectedHostFailureIsSafeAndDoesNotReturnAnEmptySuccess() throws Exception {
    doThrow(new IllegalStateException("secret-value jdbc:private")).when(chat).ask(anyString());
    errorResponse(
        login("demo-admin")
            .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "test"), true),
        500,
        "INTERNAL_ERROR");
  }

  @Test
  void exactUnicodeQuestionAndBodyLimitsAreAcceptedWithoutChangingQuestion() throws Exception {
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    var questions = new java.util.concurrent.CopyOnWriteArrayList<String>();
    when(model.complete(anyList(), any()))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              questions.add(history.get(1).content());
              return new ModelAdapter.Turn("{\"claims\":[]}", List.of());
            });
    var admin = login("demo-admin");
    String unicode = "票".repeat(2000);
    assertThat(
            raw(admin, json.writeValueAsString(Map.of("question", unicode)), "application/json", "")
                .statusCode())
        .isEqualTo(200);
    String payload = "{\"question\":\"x\"}";
    assertThat(
            raw(admin, payload + " ".repeat(8192 - payload.length()), "application/json", "")
                .statusCode())
        .isEqualTo(200);
    assertThat(questions).containsExactly(unicode, "x");
  }

  @Test
  void dependencyFailureBeforeStructuredExecutionUsesSafeUnavailableError() throws Exception {
    doThrow(
            new org.springframework.dao.DataAccessResourceFailureException(
                "secret-value jdbc:private"))
        .when(chat)
        .ask(anyString());
    errorResponse(
        login("demo-admin")
            .sendJson("POST", "/api/admin/agent/chat", Map.of("question", "test"), true),
        503,
        "AGENT_UNAVAILABLE");
  }
}
