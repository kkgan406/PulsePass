package com.pulsepass.agent.calling;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.llm.LlmClient;
import com.pulsepass.agent.llm.LlmClientProperties;
import com.pulsepass.security.JdbcAccountDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
@Configuration
class ToolCallingConfiguration {
    @Bean AgentOrchestrator agentOrchestrator(LlmClient llm, ToolRegistry registry, ToolExecutor executor, JdbcAccountDetails accounts, ObjectMapper mapper, LlmClientProperties properties, io.micrometer.core.instrument.MeterRegistry meters) {
        return new AgentOrchestrator(llm,registry,executor,accounts,mapper,properties,AgentOrchestrator.Budget.defaults(),meters);
    }
    @Bean SingleRoundToolCallingService singleRoundToolCallingService(LlmClient llm, ToolRegistry registry, ToolExecutor executor, JdbcAccountDetails accounts, ObjectMapper mapper, LlmClientProperties properties, io.micrometer.core.instrument.MeterRegistry meters) {
        return new SingleRoundToolCallingService(llm,registry,executor,accounts,mapper,properties,meters);
    }
}
