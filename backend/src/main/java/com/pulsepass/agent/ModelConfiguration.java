package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
public class ModelConfiguration {
  @Bean
  AgentExecutionLimits agentExecutionLimits(Environment environment) {
    try {
      return new AgentExecutionLimits(
          Duration.ofMillis(
              environment.getProperty("PULSEPASS_AGENT_TIMEOUT_MS", Long.class, 60000L)),
          Duration.ofMillis(
              environment.getProperty("PULSEPASS_AGENT_MODEL_TIMEOUT_MS", Long.class, 30000L)),
          Duration.ofMillis(
              environment.getProperty("PULSEPASS_AGENT_TOOL_TIMEOUT_MS", Long.class, 3000L)));
    } catch (RuntimeException invalid) {
      throw new IllegalArgumentException("INVALID_AGENT_BUDGET");
    }
  }

  @Bean
  ModelAdapter modelAdapter(Environment environment, ToolCatalog catalog, ObjectMapper json) {
    return switch (environment.getProperty("PULSEPASS_LLM_MODE", "MOCK")) {
      case "MOCK" -> new ScriptedMockModelAdapter();
      case "REAL" ->
          new DeepSeekModelAdapter(
              environment.getProperty("PULSEPASS_LLM_API_KEY"),
              environment.getProperty("PULSEPASS_LLM_MODEL"),
              catalog,
              json);
      default -> throw new ModelCallException("MODEL_CONFIGURATION_ERROR");
    };
  }
}
