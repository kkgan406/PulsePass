package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ModelConfigurationTest {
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
  void defaultModeIsExplicitMockWithoutCredentialsOrNetwork() {
    context.run(
        ctx -> {
          assertThat(ctx).hasNotFailed().hasSingleBean(ModelAdapter.class);
          assertThat(ctx.getBean(ModelAdapter.class).mode()).isEqualTo(ModelAdapter.Mode.MOCK);
        });
  }

  @Test
  void realModeUsesServerSettingsAndFixedProviderWithoutRequestTimeOverrides() {
    context
        .withPropertyValues(
            "PULSEPASS_LLM_MODE=REAL",
            "PULSEPASS_LLM_API_KEY=synthetic-configuration-key",
            "PULSEPASS_LLM_MODEL=deepseek-chat")
        .run(
            ctx -> {
              assertThat(ctx).hasNotFailed();
              var model = ctx.getBean(ModelAdapter.class);
              assertThat(model).isInstanceOf(DeepSeekModelAdapter.class);
              assertThat(model.mode()).isEqualTo(ModelAdapter.Mode.REAL);
              assertThat(model.toString()).doesNotContain("synthetic-configuration-key");
            });
  }

  @Test
  void missingRealCredentialsFailsClosedInsteadOfSwitchingToMock() {
    context
        .withPropertyValues("PULSEPASS_LLM_MODE=REAL")
        .run(
            ctx -> {
              assertThat(ctx).hasFailed();
              assertThat(ctx.getStartupFailure())
                  .hasRootCauseInstanceOf(ModelCallException.class)
                  .hasRootCauseMessage("模型调用未完成");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"real", "AUTO", ""})
  void unknownModeCannotSilentlyBecomeMock(String mode) {
    context
        .withPropertyValues("PULSEPASS_LLM_MODE=" + mode)
        .run(ctx -> assertThat(ctx).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "bad model", "bad\nmodel"})
  void unsafeOrMissingModelSettingFailsWithoutEchoingSecrets(String name) {
    assertThatThrownBy(
            () ->
                new DeepSeekModelAdapter(
                    "synthetic-configuration-key", name, new ToolCatalog(), new ObjectMapper()))
        .isInstanceOf(ModelCallException.class)
        .hasMessage("模型调用未完成")
        .extracting("code")
        .isEqualTo("MODEL_CONFIGURATION_ERROR");
  }
}
