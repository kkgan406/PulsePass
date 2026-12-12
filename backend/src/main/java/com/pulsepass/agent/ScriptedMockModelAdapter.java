package com.pulsepass.agent;

import java.time.Duration;
import java.util.List;

public final class ScriptedMockModelAdapter implements ModelAdapter {
  private final List<Turn> script;

  public ScriptedMockModelAdapter() {
    this(
        List.of(
            new Turn(
                null,
                List.of(new ToolCall("mock-diagnostics", "get_operational_diagnostics", "{}"))),
            new Turn("MOCK：确定性协议演示已结束；事实请以本次工具结果为准，未生成模型诊断结论。", List.of())));
  }

  public ScriptedMockModelAdapter(List<Turn> script) {
    this.script = List.copyOf(script);
  }

  @Override
  public Mode mode() {
    return Mode.MOCK;
  }

  @Override
  public Turn complete(List<Message> messages, Duration budget) {
    if (budget == null || budget.isNegative() || budget.isZero())
      throw new ModelCallException("MODEL_TIMEOUT");
    long index = messages.stream().filter(message -> "assistant".equals(message.role())).count();
    if (index >= script.size()) throw new ModelCallException("MOCK_SCRIPT_EXHAUSTED");
    return script.get((int) index);
  }
}
