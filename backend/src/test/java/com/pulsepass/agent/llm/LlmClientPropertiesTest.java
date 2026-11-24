package com.pulsepass.agent.llm;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import static org.junit.jupiter.api.Assertions.*;

class LlmClientPropertiesTest {
    @Configuration @EnableConfigurationProperties(LlmClientProperties.class) static class Config { }
    @Test void defaultsAreDisabledAndEnabledRequiresSafeConfiguration(){
        var runner=new ApplicationContextRunner().withUserConfiguration(Config.class);
        runner.run(ctx->{assertNull(ctx.getStartupFailure());assertFalse(ctx.getBean(LlmClientProperties.class).enabled());});
        runner.withPropertyValues("pulsepass.llm.enabled=true").run(ctx->assertNotNull(ctx.getStartupFailure()));
        runner.withPropertyValues("pulsepass.llm.enabled=true","pulsepass.llm.base-url=http://example.com","pulsepass.llm.model=stub","pulsepass.llm.api-key=fake")
                .run(ctx->assertNotNull(ctx.getStartupFailure()));
    }
    @Test void secretsAreNotExposedThroughProperties(){
        var p=new LlmClientProperties(true,"https://example.com/v1","model","secret-value",Duration.ofSeconds(1),Duration.ofSeconds(2),32,1024,1024,1,1,10);
        assertFalse(p.toString().contains("secret-value"));assertEquals("https://example.com/v1/chat/completions",LlmClientProperties.endpoint(p.baseUrl()).toString());
        assertThrows(IllegalArgumentException.class,()->LlmClientProperties.endpoint("https://example.com/v1/chat/completions"));
        assertThrows(IllegalArgumentException.class,()->LlmClientProperties.endpoint("https://user:pass@example.com"));
        assertThrows(IllegalArgumentException.class,()->LlmClientProperties.endpoint("https://example.com:99999"));
    }
}
