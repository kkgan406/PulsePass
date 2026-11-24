package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentHardeningTest {
    @Configuration @EnableConfigurationProperties(AgentToolProperties.class) static class Config { }
    @AfterEach void clean() { SecurityContextHolder.clearContext(); }
    @Test void nonDefaultLimitsBindAndInvalidValuesFailStartup() {
        var runner = new ApplicationContextRunner().withUserConfiguration(Config.class);
        runner.withPropertyValues("pulsepass.agent.workers=1", "pulsepass.agent.queue-capacity=3", "pulsepass.agent.order-max-window=2h", "pulsepass.agent.max-request-bytes=1024")
                .run(ctx -> { assertNull(ctx.getStartupFailure()); var p = ctx.getBean(AgentToolProperties.class); assertEquals(1, p.workers()); assertEquals(3, p.queueCapacity()); assertEquals(Duration.ofHours(2), p.orderMaxWindow()); assertEquals(1024, p.maxRequestBytes()); });
        runner.withPropertyValues("pulsepass.agent.workers=0").run(ctx -> assertNotNull(ctx.getStartupFailure()));
        runner.withPropertyValues("pulsepass.agent.sql-timeout=5s", "pulsepass.agent.basic-timeout=2s").run(ctx -> assertNotNull(ctx.getStartupFailure()));
    }
    @Test void productionAuthorizerUsesAuthenticatedCurrentAdmin() {
        var accounts = mock(JdbcAccountDetails.class);
        assertFalse(AgentToolConfiguration.authorized(accounts));
        var user = new AccountPrincipal(1, "user", null, "USER", true, 1);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        assertFalse(AgentToolConfiguration.authorized(accounts)); verifyNoInteractions(accounts);
        var admin = new AccountPrincipal(2, "admin", null, "ADMIN", true, 1);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated(admin, null));
        assertFalse(AgentToolConfiguration.authorized(accounts));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));
        when(accounts.stillCurrent(admin)).thenReturn(false, true);
        assertFalse(AgentToolConfiguration.authorized(accounts)); assertTrue(AgentToolConfiguration.authorized(accounts));
        var disabled = new AccountPrincipal(3, "disabled", null, "ADMIN", false, 1);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(disabled, null, disabled.getAuthorities()));
        assertFalse(AgentToolConfiguration.authorized(accounts));
    }
    @Test void outerTimeoutReturnsImmutableEvidenceSnapshot() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        AgentTool<Void> tool = new AgentTool<>() {
            public ToolDefinition definition() { return new ToolDefinition("get_operational_diagnostics", "test", Map.of(), Duration.ofMillis(200), true); }
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode input) { return null; }
            public ToolResult execute(Void input, ToolContext ctx) {
                var facts = new java.util.ArrayList<String>(); facts.add("first");
                ctx.publishEvidence(new ToolResult(ctx.executionId(), definition().name(), ToolStatus.PARTIAL, Instant.now(), "fake", "test", Map.of("facts", List.copyOf(facts)), List.of(), null));
                entered.countDown();
                try { release.await(); } catch (InterruptedException ignored) { }
                facts.add("late");
                return ToolResult.error(ctx.executionId(), definition().name(), ToolStatus.ERROR, "late");
            }
        };
        try (var executor = new ToolExecutor(new ToolRegistry(List.of(tool)), () -> true, 1, 1)) {
            var result = executor.execute("get_operational_diagnostics", new ObjectMapper().createObjectNode(), null);
            assertTrue(entered.await(1, TimeUnit.SECONDS)); assertEquals(ToolStatus.PARTIAL, result.status()); assertEquals("TIMEOUT", result.errorCode());
            release.countDown(); Thread.sleep(50);
            assertEquals(List.of("first"), ((Map<?, ?>) result.data()).get("facts"));
        } finally { release.countDown(); }
    }
    @Test void oversizedResponseIsStructuredJson() throws Exception {
        var accounts = mock(JdbcAccountDetails.class);
        var admin = new AccountPrincipal(2, "admin", null, "ADMIN", true, 1);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));
        when(accounts.stillCurrent(admin)).thenReturn(true);
        AgentTool<?> tool = mock(AgentTool.class);
        when(tool.definition()).thenReturn(new ToolDefinition("get_system_health", "x".repeat(2000), Map.of(), Duration.ofSeconds(1), true));
        var registry = new ToolRegistry(List.of(tool));
        var properties = new AgentToolProperties(1, 1, Duration.ofSeconds(2), Duration.ofSeconds(5), 1024, 1024, Duration.ofHours(1), Duration.ofSeconds(1), 1);
        var mapper = new ObjectMapper().findAndRegisterModules();
        try (var executor = new ToolExecutor(registry, () -> true, 1, 1)) {
            var response = new AgentToolController(registry, executor, accounts, mapper, properties).list();
            assertEquals(500, response.getStatusCode().value());
            assertEquals("RESPONSE_TOO_LARGE", mapper.readTree(response.getBody()).path("errorCode").asText());
        }
    }
    @Test void reusedWorkerCleansMdcAfterSuccessAndException() {
        var observations = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var invocation = new java.util.concurrent.atomic.AtomicInteger();
        AgentTool<Void> tool = new AgentTool<>() {
            public ToolDefinition definition() { return new ToolDefinition("get_system_health", "test", Map.of(), Duration.ofSeconds(1), true); }
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode input) { return null; }
            public ToolResult execute(Void input, ToolContext ctx) {
                observations.add(String.valueOf(org.slf4j.MDC.get("correlation_id")));
                if (invocation.getAndIncrement() == 1) throw new IllegalStateException("hidden sentinel");
                return new ToolResult(ctx.executionId(), definition().name(), ToolStatus.OK, Instant.now(), "fake", "test", null, List.of(), null);
            }
        };
        try (var executor = new ToolExecutor(new ToolRegistry(List.of(tool)), () -> true, 1, 1)) {
            var empty = new ObjectMapper().createObjectNode(); String id = "00000000-0000-4000-8000-000000000001";
            assertEquals(ToolStatus.OK, executor.execute("get_system_health", empty, id).status());
            assertEquals(ToolStatus.ERROR, executor.execute("get_system_health", empty, null).status());
            assertEquals(ToolStatus.OK, executor.execute("get_system_health", empty, null).status());
            assertEquals(List.of(id, "null", "null"), observations);
        }
    }
    @Test void defaultRequestLimitAcceptsExactAndRejectsOneExtraByte()throws Exception{
        var accounts=mock(JdbcAccountDetails.class);var admin=new AccountPrincipal(2,"admin",null,"ADMIN",true,1);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin,null,admin.getAuthorities()));when(accounts.stillCurrent(admin)).thenReturn(true);
        AgentTool<Void> tool=new AgentTool<>(){
            public ToolDefinition definition(){return new ToolDefinition("get_system_health","test",Map.of(),Duration.ofSeconds(1),true);}
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){ToolArgumentValidator.empty(n);return null;}
            public ToolResult execute(Void n,ToolContext c){return new ToolResult(c.executionId(),definition().name(),ToolStatus.OK,Instant.now(),"fake","test",null,List.of(),null);}
        };
        var props=new AgentToolProperties(2,8,Duration.ofSeconds(2),Duration.ofSeconds(5),8192,16384,Duration.ofHours(24),Duration.ofSeconds(1),2);
        var registry=new ToolRegistry(List.of(tool));var mapper=new ObjectMapper().findAndRegisterModules();String body="{\"tool\":\"get_system_health\",\"arguments\":{}}";
        try(var executor=new ToolExecutor(registry,()->true,1,1)){
            var controller=new AgentToolController(registry,executor,accounts,mapper,props);
            var exact=new org.springframework.mock.web.MockHttpServletRequest();exact.setContent((body+" ".repeat(8192-body.length())).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(200,controller.execute(exact).getStatusCode().value());
            var over=new org.springframework.mock.web.MockHttpServletRequest();over.setContent((body+" ".repeat(8193-body.length())).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var response=controller.execute(over);assertEquals(413,response.getStatusCode().value());assertEquals("REQUEST_TOO_LARGE",mapper.readTree(response.getBody()).path("errorCode").asText());
        }
    }
}
