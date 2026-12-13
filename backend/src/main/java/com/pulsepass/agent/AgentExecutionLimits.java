package com.pulsepass.agent;

import java.time.Duration;

public record AgentExecutionLimits(Duration overall, Duration model, Duration tool) {
  public AgentExecutionLimits {
    for (var duration : new Duration[] {overall, model, tool}) {
      if (duration == null
          || duration.isNegative()
          || duration.isZero()
          || duration.compareTo(Duration.ofSeconds(60)) > 0)
        throw new IllegalArgumentException("INVALID_AGENT_BUDGET");
    }
  }

  public static AgentExecutionLimits defaults() {
    return new AgentExecutionLimits(
        Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofSeconds(3));
  }
}
