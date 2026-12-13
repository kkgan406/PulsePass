package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentExecutionLimitsTest {
  private final ApplicationContextRunner context =
      new ApplicationContextRunner()
          .withInitializer(
              ctx -> {
                ctx.getEnvironment().getPropertySources().remove("systemEnvironment");
                ctx.getEnvironment().getPropertySources().remove("systemProperties");
              })
          .withUserConfiguration(ModelConfiguration.class)
          .withBean(ToolCatalog.class, ToolCatalog::new)
          .withBean(ObjectMapper.class, ObjectMapper::new);

  @Test
  void defaultsAllowSixtySecondsOverallAndThirtyForEachModelTurn() {
    context.run(
        ctx ->
            assertThat(ctx.getBean(AgentExecutionLimits.class))
                .isEqualTo(
                    new AgentExecutionLimits(
                        Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofSeconds(3))));
  }

  @Test
  void directConversationDefaultsMatchTheServerConfiguration() {
    assertThat(AgentExecutionLimits.defaults())
        .isEqualTo(
            new AgentExecutionLimits(
                Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofSeconds(3)));
  }

  @Test
  void serverCanSetIndependentBudgetsAndEachOperationStillUsesRemainingOverallTime() {
    context
        .withPropertyValues(
            "PULSEPASS_AGENT_TIMEOUT_MS=12000",
            "PULSEPASS_AGENT_MODEL_TIMEOUT_MS=500",
            "PULSEPASS_AGENT_TOOL_TIMEOUT_MS=700")
        .run(
            ctx ->
                assertThat(ctx.getBean(AgentExecutionLimits.class))
                    .isEqualTo(
                        new AgentExecutionLimits(
                            Duration.ofSeconds(12),
                            Duration.ofMillis(500),
                            Duration.ofMillis(700))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1", "60001", "invalid"})
  void invalidServerBudgetFailsStartupInsteadOfDisablingDeadline(String value) {
    context
        .withPropertyValues("PULSEPASS_AGENT_TIMEOUT_MS=" + value)
        .run(ctx -> assertThat(ctx).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(strings = {"overall", "model", "tool"})
  void nullOrNonPositiveOrExcessiveDurationsAreRejectedAtBoundary(String field) {
    for (var invalid :
        new Duration[] {null, Duration.ZERO, Duration.ofMillis(-1), Duration.ofSeconds(61)}) {
      assertThatThrownBy(
              () ->
                  new AgentExecutionLimits(
                      field.equals("overall") ? invalid : Duration.ofSeconds(30),
                      field.equals("model") ? invalid : Duration.ofSeconds(10),
                      field.equals("tool") ? invalid : Duration.ofSeconds(3)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("INVALID_AGENT_BUDGET");
    }
  }
}
