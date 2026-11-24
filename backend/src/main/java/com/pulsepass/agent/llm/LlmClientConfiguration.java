package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(LlmClientProperties.class)
public class LlmClientConfiguration {
    @Bean(destroyMethod="close") OpenAiCompatibleLlmClient llmClient(LlmClientProperties properties,ObjectMapper mapper,MeterRegistry metrics){
        return new OpenAiCompatibleLlmClient(properties,mapper,metrics);
    }
}
