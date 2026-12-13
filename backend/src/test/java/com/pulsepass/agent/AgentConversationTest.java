package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.diagnostics.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AgentConversationTest {
  @Test
  void modelReceivesStructuredFactContractWithEvidenceScopeAndSixDecimalRounding() {
    admin();
    when(model.complete(anyList(), any()))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> messages = invocation.getArgument(0);
              assertThat(messages.get(0).content())
                  .contains(
                      "\"claims\"",
                      "\"evidenceId\"",
                      "\"field\"",
                      "\"value\"",
                      "6 位小数",
                      "HALF_EVEN",
                      "本次 SUCCESS 证据",
                      "JSON Pointer",
                      "必须以 / 开头",
                      "不得使用 status、data.status 或 /data/status");
              return end();
            });
    assertThat(conversation.run("test").stopReason()).isEqualTo("MODEL_FINISHED");
  }

  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  private final ModelAdapter model = mock(ModelAdapter.class);
  private final RuntimeDiagnostics runtime = mock(RuntimeDiagnostics.class);
  private final OrderStatisticsService statistics = mock(OrderStatisticsService.class);
  private final ReadOnlyToolExecutor tools =
      new ReadOnlyToolExecutor(new ToolCatalog(), runtime, new PurchaseMetrics(), statistics, json);
  private final AgentExecutionGate gate = new AgentExecutionGate();
  private final AgentConversation conversation =
      new AgentConversation(model, tools, json, gate, AgentExecutionLimits.defaults());
  private final Instant now = Instant.parse("2026-12-12T00:00:00Z");

  private void admin() {
    identity(new AccountPrincipal(1, "admin", "hash", "ADMIN"), "ROLE_ADMIN");
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(runtime.health()).thenReturn(new RuntimeDiagnostics.Health("UP", "UP", "UP", now));
  }

  private void identity(Object principal, String authority) {
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList(authority)));
  }

  private ModelAdapter.Turn call(String id, String name, String arguments) {
    return new ModelAdapter.Turn(null, List.of(new ModelAdapter.ToolCall(id, name, arguments)));
  }

  private ModelAdapter.Turn end() {
    return new ModelAdapter.Turn("未经验证：健康 DOWN，成功率 100%，[E999]", List.of());
  }

  @AfterEach
  void clear() {
    gate.close();
    SecurityContextHolder.clearContext();
    TransactionSynchronizationManager.clear();
  }

  @Test
  void modelSelectsMultipleToolsAcrossRoundsAndReceivesActualResultsAsToolMessages()
      throws Exception {
    admin();
    when(runtime.pool())
        .thenReturn(new RuntimeDiagnostics.Pool(false, now, null, null, null, null, "POOL_CLOSED"));
    var histories = new ArrayList<List<ModelAdapter.Message>>();
    var turns =
        List.of(
            call("c1", "get_system_health", "{}"),
            new ModelAdapter.Turn(
                null,
                List.of(
                    new ModelAdapter.ToolCall("c2", "get_database_pool_metrics", "{}"),
                    new ModelAdapter.ToolCall("c3", "get_purchase_metrics", "{}"))),
            end());
    when(model.complete(anyList(), any(Duration.class)))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> messages = invocation.getArgument(0);
              histories.add(List.copyOf(messages));
              return turns.get(histories.size() - 1);
            });
    var draft = conversation.run("系统正常吗？");
    assertThat(draft.stopReason()).isEqualTo("MODEL_FINISHED");
    assertThat(draft.modelMode()).isEqualTo(ModelAdapter.Mode.MOCK);
    assertThat(draft.modelRounds()).isEqualTo(3);
    assertThat(UUID.fromString(draft.executionId())).isNotNull();
    assertThat(draft.steps())
        .extracting(AgentConversation.ToolStep::callId)
        .containsExactly("c1", "c2", "c3");
    assertThat(histories.get(0))
        .extracting(ModelAdapter.Message::role)
        .containsExactly("system", "user");
    assertThat(histories.get(0).get(0).content()).contains("只读", "数据", "证据");
    assertThat(histories.get(0).get(1).content()).isEqualTo("系统正常吗？");
    var returned = histories.get(1).get(3);
    assertThat(returned.role()).isEqualTo("tool");
    assertThat(returned.toolCallId()).isEqualTo("c1");
    assertThat(json.readTree(returned.content()).path("data").path("database").asText())
        .isEqualTo("UP");
    var unavailable = json.readTree(histories.get(2).get(5).content());
    assertThat(unavailable.path("data").path("active").isNull()).isTrue();
    assertThat(unavailable.path("data").path("unavailableReason").asText())
        .isEqualTo("POOL_CLOSED");
    assertThat(
            json.readTree(histories.get(2).get(6).content())
                .path("data")
                .path("purchase")
                .path("successRate")
                .isNull())
        .isTrue();
    assertThat(draft.untrustedModelText()).contains("E999");
    assertThat(json.writeValueAsString(draft)).doesNotContain("E999", "untrustedModelText", "100%");
    assertThatThrownBy(() -> draft.steps().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "user", "generic", "mismatch", "unauthenticated"})
  void rejectsIdentityBeforeCallingModelOrTools(String kind) {
    switch (kind) {
      case "user" -> identity(new AccountPrincipal(2, "user", "hash", "USER"), "ROLE_ADMIN");
      case "generic" -> identity("admin", "ROLE_ADMIN");
      case "mismatch" -> identity(new AccountPrincipal(1, "admin", "hash", "ADMIN"), "ROLE_USER");
      case "unauthenticated" ->
          SecurityContextHolder.getContext()
              .setAuthentication(
                  UsernamePasswordAuthenticationToken.unauthenticated(
                      new AccountPrincipal(1, "admin", "hash", "ADMIN"), null));
      default -> SecurityContextHolder.clearContext();
    }
    assertThatThrownBy(() -> conversation.run("test")).isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(model, runtime, statistics);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void refusesEmptyQuestionBeforeModel(String question) {
    admin();
    clearInvocations(model, runtime);
    assertThatThrownBy(() -> conversation.run(question))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("INVALID_AGENT_QUESTION");
    verifyNoInteractions(model, runtime, statistics);
  }

  @Test
  void refusesOversizedQuestionAndActiveTransactionBeforeModel() {
    admin();
    clearInvocations(model, runtime);
    assertThatThrownBy(() -> conversation.run("x".repeat(2001)))
        .hasMessage("INVALID_AGENT_QUESTION");
    TransactionSynchronizationManager.setActualTransactionActive(true);
    assertThatThrownBy(() -> conversation.run("test"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("AGENT_TRANSACTION_NOT_ALLOWED");
    verifyNoInteractions(model, runtime, statistics);
  }

  @ParameterizedTest
  @ValueSource(strings = {"execute_sql", "get_order_statistics"})
  void unknownToolOrInvalidArgumentsStopWithoutExecutingOrEchoingRawArguments(String name)
      throws Exception {
    admin();
    when(model.complete(anyList(), any()))
        .thenReturn(call("c1", name, "{\"sql\":\"secret DELETE\"}"));
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("TOOL_REJECTED");
    assertThat(draft.steps()).isEmpty();
    assertThat(json.writeValueAsString(draft)).doesNotContain("secret", "DELETE", "sql");
    verify(runtime, never()).health();
    verifyNoInteractions(statistics);
    verify(model, times(1)).complete(anyList(), any());
  }

  @Test
  void failedToolIsReturnedToModelWithNullDataAndKeepsIncompleteReason() throws Exception {
    admin();
    when(runtime.health()).thenThrow(new IllegalStateException("jdbc:secret"));
    when(model.complete(anyList(), any()))
        .thenReturn(call("c1", "get_system_health", "{}"))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              var returned = json.readTree(history.get(3).content());
              assertThat(returned.path("status").asText()).isEqualTo("FAILED");
              assertThat(returned.path("data").isNull()).isTrue();
              assertThat(returned.toString()).doesNotContain("jdbc:", "secret");
              return end();
            });
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("TOOL_FAILED");
    assertThat(draft.steps()).hasSize(1);
  }

  @Test
  void modelFailurePreservesPreviousResultsAndNeverEchoesException() throws Exception {
    admin();
    when(model.complete(anyList(), any()))
        .thenReturn(call("c1", "get_system_health", "{}"))
        .thenThrow(new ModelCallException("secret-api-key"));
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("MODEL_FAILED");
    assertThat(draft.steps()).hasSize(1);
    assertThat(draft.untrustedModelText()).isNull();
    assertThat(json.writeValueAsString(draft)).doesNotContain("secret-api-key");
  }

  @Test
  void repeatedModelRequestsEndAfterSixRounds() {
    admin();
    final int[] calls = {0};
    when(model.complete(anyList(), any()))
        .thenAnswer(invocation -> call("c" + (++calls[0]), "get_system_health", "{}"));
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("ROUND_LIMIT");
    assertThat(draft.modelRounds()).isEqualTo(6);
    assertThat(draft.steps()).hasSize(6);
    verify(model, times(6)).complete(anyList(), any());
  }

  @Test
  void cumulativeToolLimitRetainsFirstTenResultsAndDoesNotRunEleventh() {
    admin();
    var first =
        new ModelAdapter.Turn(
            null,
            IntStream.range(0, 8)
                .mapToObj(i -> new ModelAdapter.ToolCall("c" + i, "get_system_health", "{}"))
                .toList());
    var second =
        new ModelAdapter.Turn(
            null,
            IntStream.range(8, 11)
                .mapToObj(i -> new ModelAdapter.ToolCall("c" + i, "get_system_health", "{}"))
                .toList());
    when(model.complete(anyList(), any())).thenReturn(first, second);
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("TOOL_CALL_LIMIT");
    assertThat(draft.steps()).hasSize(10);
    verify(runtime, times(10)).health();
    verify(model, times(2)).complete(anyList(), any());
  }

  @Test
  void reusedCallIdsCannotOverwritePriorResults() {
    admin();
    when(model.complete(anyList(), any())).thenReturn(call("c1", "get_system_health", "{}"));
    var draft = conversation.run("test");
    assertThat(draft.stopReason()).isEqualTo("INVALID_MODEL_RESPONSE");
    assertThat(draft.steps()).hasSize(1);
    verify(runtime, times(1)).health();
  }

  @Test
  void duplicateIdsInSameBatchRejectBeforeAnyToolExecutes() {
    admin();
    var call = new ModelAdapter.ToolCall("c1", "get_system_health", "{}");
    when(model.complete(anyList(), any()))
        .thenReturn(new ModelAdapter.Turn(null, List.of(call, call)));
    assertThat(conversation.run("test").stopReason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(runtime, never()).health();
  }

  @Test
  void eachRunHasFreshHistoryAndExecutionId() {
    admin();
    when(model.complete(anyList(), any()))
        .thenAnswer(
            invocation -> {
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              assertThat(history).hasSize(2);
              return end();
            });
    var first = conversation.run("one");
    var second = conversation.run("two");
    assertThat(first.executionId()).isNotEqualTo(second.executionId());
    assertThat(first.steps()).isEmpty();
    assertThat(second.steps()).isEmpty();
  }
}
