package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScriptedMockModelAdapterTest {
  private final Duration budget = Duration.ofSeconds(1);

  @Test
  void defaultMockRequestsRealDiagnosticsThenReportsItsModeWithoutInventingFacts() {
    var model = new ScriptedMockModelAdapter();
    var history = new ArrayList<ModelAdapter.Message>();
    history.add(ModelAdapter.Message.user("系统正常吗"));
    var first = model.complete(history, budget);
    assertThat(model.mode()).isEqualTo(ModelAdapter.Mode.MOCK);
    assertThat(first.toolCalls())
        .containsExactly(
            new ModelAdapter.ToolCall("mock-diagnostics", "get_operational_diagnostics", "{}"));
    history.add(ModelAdapter.Message.assistant(first));
    history.add(ModelAdapter.Message.tool("mock-diagnostics", "{\"status\":\"FAILED\"}"));
    var last = model.complete(history, budget);
    assertThat(last.toolCalls()).isEmpty();
    assertThat(last.content()).contains("MOCK").doesNotContain("UP", "成功率", "100%");
  }

  @Test
  void scriptSupportsMultipleCallsAndSubsequentTurnsWithoutSharedExecutionCursor() {
    var calls =
        new ArrayList<>(
            List.of(
                new ModelAdapter.ToolCall("c1", "get_system_health", "{}"),
                new ModelAdapter.ToolCall("c2", "get_database_pool_metrics", "{}")));
    var first = new ModelAdapter.Turn(null, calls);
    calls.clear();
    var script = new ArrayList<>(List.of(first, new ModelAdapter.Turn("仅测试协议", List.of())));
    var model = new ScriptedMockModelAdapter(script);
    script.clear();
    var initial = List.of(ModelAdapter.Message.user("问题"));
    assertThat(model.complete(initial, budget).toolCalls()).hasSize(2);
    assertThat(model.complete(initial, budget)).isEqualTo(first);
    var next =
        List.of(
            initial.get(0),
            ModelAdapter.Message.assistant(first),
            ModelAdapter.Message.tool("c1", "{}"),
            ModelAdapter.Message.tool("c2", "{}"));
    assertThat(model.complete(next, budget).content()).isEqualTo("仅测试协议");
    assertThatThrownBy(
            () ->
                model.complete(
                    List.of(
                        next.get(0),
                        next.get(1),
                        ModelAdapter.Message.assistant(new ModelAdapter.Turn("done", List.of()))),
                    budget))
        .isInstanceOf(ModelCallException.class)
        .extracting("code")
        .isEqualTo("MOCK_SCRIPT_EXHAUSTED");
  }

  @Test
  void expiredBudgetFailsInsteadOfReturningAResponse() {
    assertThatThrownBy(
            () ->
                new ScriptedMockModelAdapter()
                    .complete(List.of(ModelAdapter.Message.user("x")), Duration.ZERO))
        .isInstanceOf(ModelCallException.class)
        .extracting("code")
        .isEqualTo("MODEL_TIMEOUT");
  }
}
