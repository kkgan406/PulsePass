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
        when(accounts.stillCurrent(admin)).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("test failure"));assertFalse(AgentToolConfiguration.authorized(accounts));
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
    @Test void saturatedQueueExpiresWithoutExecutingAndRecovers()throws Exception{
        var occupied=new CountDownLatch(2);var release=new CountDownLatch(1);var calls=new java.util.concurrent.atomic.AtomicInteger();
        AgentTool<Void> tool=new AgentTool<>(){
            public ToolDefinition definition(){return new ToolDefinition("get_system_health","bounded test",Map.of(),Duration.ofMillis(1800),true);}
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){return null;}
            public ToolResult execute(Void n,ToolContext context){calls.incrementAndGet();occupied.countDown();boolean done=false;while(!done)try{done=release.await(4,TimeUnit.SECONDS);}catch(InterruptedException ignored){}return new ToolResult(context.executionId(),definition().name(),ToolStatus.OK,Instant.now(),"fake","test",null,List.of(),null);}
        };
        var callers=java.util.concurrent.Executors.newFixedThreadPool(10);
        try(var executor=new ToolExecutor(new ToolRegistry(List.of(tool)),()->true,2,8)){
            var futures=new java.util.ArrayList<java.util.concurrent.Future<ToolResult>>();var input=new ObjectMapper().createObjectNode();
            for(int i=0;i<2;i++)futures.add(callers.submit(()->executor.execute("get_system_health",input,null)));assertTrue(occupied.await(2,TimeUnit.SECONDS));
            for(int i=0;i<8;i++)futures.add(callers.submit(()->executor.execute("get_system_health",input,null)));
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);while(executor.queuedTasks()!=8 && System.nanoTime()<deadline)Thread.onSpinWait();assertEquals(8,executor.queuedTasks());
            assertEquals(ToolStatus.BUSY,executor.execute("get_system_health",input,null).status());
            for(var future:futures)assertEquals(ToolStatus.TIMEOUT,future.get(4,TimeUnit.SECONDS).status());
            assertEquals(0,executor.queuedTasks());assertEquals(2,calls.get());release.countDown();
            deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(executor.activeWorkers()!=0 && System.nanoTime()<deadline)Thread.onSpinWait();assertEquals(0,executor.activeWorkers());
            assertEquals(ToolStatus.OK,executor.execute("get_system_health",input,null).status());assertEquals(3,calls.get());
            System.out.println("PHASE50R2 EXECUTOR workers=2 queue=8 busy=true expired_queries=0 queue_recovered=true subsequent=OK");
        }finally{release.countDown();callers.shutdownNow();callers.awaitTermination(5,TimeUnit.SECONDS);}
    }
    @Test void sameWorkerClearsCorrelationAfterTimeoutAndLogsEachExecution()throws Exception{
        var seen=new java.util.concurrent.CopyOnWriteArrayList<String>();var step=new java.util.concurrent.atomic.AtomicInteger();var finished=new CountDownLatch(1);
        AgentTool<Void> tool=new AgentTool<>(){
            public ToolDefinition definition(){return new ToolDefinition("get_system_health","test",Map.of(),Duration.ofMillis(300),true);}
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){return null;}
            public ToolResult execute(Void n,ToolContext context){int i=step.getAndIncrement();seen.add(String.valueOf(org.slf4j.MDC.get("correlation_id")));if(i==1)throw new IllegalStateException("test-only");if(i==2)try{Thread.sleep(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{finished.countDown();}return new ToolResult(context.executionId(),definition().name(),ToolStatus.OK,Instant.now(),"fake","test",null,List.of(),null);}
        };
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ToolExecutor.class);var appender=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();appender.start();logger.addAppender(appender);
        try(var executor=new ToolExecutor(new ToolRegistry(List.of(tool)),()->true,1,1)){
            var input=new ObjectMapper().createObjectNode();String[] ids={"00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002","00000000-0000-4000-8000-000000000003","00000000-0000-4000-8000-000000000004"};
            var results=new java.util.ArrayList<ToolResult>();for(int i=0;i<4;i++){results.add(executor.execute("get_system_health",input,ids[i]));if(i==2)assertTrue(finished.await(2,TimeUnit.SECONDS));}
            assertEquals(List.of(ToolStatus.OK,ToolStatus.ERROR,ToolStatus.TIMEOUT,ToolStatus.OK),results.stream().map(ToolResult::status).toList());assertEquals(List.of(ids),seen);
            var logs=appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
            for(int i=0;i<4;i++){final int index=i;assertTrue(logs.stream().anyMatch(line->line.contains(results.get(index).executionId().toString())&&line.contains(ids[index])));}
            System.out.println("PHASE50R2 MDC success_exception_timeout_reuse=true correlated_logs=4");
        }finally{logger.detachAppender(appender);appender.stop();}
    }
    @Test void deadlineWithoutAnyEvidenceDoesNotInventFacts(){
        AgentTool<Void> tool=new AgentTool<>(){
            public ToolDefinition definition(){return new ToolDefinition("get_operational_diagnostics","no evidence",Map.of(),Duration.ofMillis(200),true);}
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){return null;}
            public ToolResult execute(Void n,ToolContext c){try{Thread.sleep(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();}return ToolResult.error(c.executionId(),definition().name(),ToolStatus.ERROR,"unexpected");}
        };
        try(var executor=new ToolExecutor(new ToolRegistry(List.of(tool)),()->true,1,1)){
            var result=executor.execute("get_operational_diagnostics",new ObjectMapper().createObjectNode(),null);assertEquals(ToolStatus.TIMEOUT,result.status());assertNull(result.data());
        }
    }
    @Test void injectedJdbcExceptionDoesNotLeakConnectionSentinel()throws Exception{
        String sentinel="jdbc-credential-"+java.util.UUID.randomUUID();var readonly=mock(javax.sql.DataSource.class);when(readonly.getConnection()).thenThrow(new java.sql.SQLException(sentinel));
        var service=new OperationalDiagnosticService(null,readonly,new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        AgentTool<Void> tool=new AgentTool<>(){
            public ToolDefinition definition(){return new ToolDefinition("get_system_health","test",Map.of(),Duration.ofSeconds(1),true);}
            public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){return null;}
            public ToolResult execute(Void n,ToolContext c){return service.health(c);}
        };
        var root=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);var capture=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();capture.start();root.addAppender(capture);
        try(var executor=new ToolExecutor(new ToolRegistry(List.of(tool)),()->true,1,1)){
            var result=executor.execute("get_system_health",new ObjectMapper().createObjectNode(),null);assertEquals(ToolStatus.UNAVAILABLE,result.status());
            assertFalse(new ObjectMapper().findAndRegisterModules().writeValueAsString(result).contains(sentinel));
            assertFalse(capture.list.stream().anyMatch(event->event.getFormattedMessage().contains(sentinel)));System.out.println("PHASE50R2 JDBC_EXCEPTION_SENTINEL injection=mock log_hits=0 response_hits=0");
        }finally{root.detachAppender(capture);capture.stop();}
    }
    @Test void unknownToolMetricsUseOnlyBoundedLabels(){
        var registry=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try(var executor=new ToolExecutor(new ToolRegistry(List.of()),()->true,1,1,registry)){
            var input=new ObjectMapper().createObjectNode();assertEquals(ToolStatus.NOT_FOUND,executor.execute("untrusted-one",input,null).status());assertEquals(ToolStatus.NOT_FOUND,executor.execute("untrusted-two",input,null).status());
            var counters=registry.find("pulsepass.agent.tool.executions").counters();assertEquals(1,counters.size());var counter=counters.iterator().next();assertEquals(2.0,counter.count());assertEquals("unknown",counter.getId().getTag("tool"));assertEquals("NOT_FOUND",counter.getId().getTag("status"));
        }
    }
}
