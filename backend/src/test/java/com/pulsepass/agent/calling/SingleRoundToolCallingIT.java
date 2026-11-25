package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class SingleRoundToolCallingIT {
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
    }
    @Autowired JdbcTemplate jdbc; @Autowired JdbcAccountDetails accounts; @Autowired PasswordEncoder encoder;
    @Autowired ToolRegistry registry; @Autowired ToolExecutor executor; @Autowired ObjectMapper json; @Autowired MeterRegistry meters;
    @Test void realExecutorAndAdminWithLocalModelStub() throws Exception {
        String name="p512"+UUID.randomUUID();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long id=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",id,name,encoder.encode(UUID.randomUUID().toString()));
        AtomicInteger hits=new AtomicInteger();var firstRequest=new java.util.concurrent.atomic.AtomicReference<com.fasterxml.jackson.databind.JsonNode>();var revoke=new java.util.concurrent.atomic.AtomicBoolean();var failSecond=new java.util.concurrent.atomic.AtomicBoolean();HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String call="{\"model\":\"stub\",\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"get_purchase_metrics\",\"arguments\":\"{}\"}}]}}]}";
        server.createContext("/",e->{int n=hits.incrementAndGet();String request=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);if(n==1)firstRequest.set(json.readTree(request));if(revoke.get())jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?",id);String out=n%2==1?call:"{\"model\":\"stub\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"synthetic explanation\"}}]}";
            if(n%2==0){var parsed=json.readTree(request);assertEquals("call_1",parsed.path("messages").get(3).path("tool_call_id").asText());}
            byte[] b=out.getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(failSecond.get() && n%2==0?500:200,b.length);try(var stream=e.getResponseBody()){stream.write(b);}});server.start();
        try {
            var p=new LlmClientProperties(true,"http://127.0.0.1:"+server.getAddress().getPort(),"stub","fake-key",Duration.ofMillis(200),Duration.ofSeconds(2),128,32768,65536,1,16,8192,"deepseek");
            try(var client=new OpenAiCompatibleLlmClient(p,json,meters)) {
                var service=new SingleRoundToolCallingService(client,registry,executor,accounts,json,p);
                SecurityContextHolder.clearContext();assertEquals("FORBIDDEN",service.run("synthetic").status());assertEquals(0,hits.get());
                var admin=(AccountPrincipal)accounts.loadUserByUsername(name);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin,null,admin.getAuthorities()));
                var result=service.run("Show purchase counters");assertEquals("OK",result.status());assertEquals(2,result.modelCalls());assertEquals(1,result.toolCalls());assertEquals(ToolStatus.OK,result.toolStatus());assertNotNull(result.executionId());
                var sent=firstRequest.get().path("tools");assertEquals(5,sent.size());
                for(var definition:registry.definitions()) {
                    var found=java.util.stream.StreamSupport.stream(sent.spliterator(),false).filter(n->definition.name().equals(n.path("function").path("name").asText())).toList();
                    assertEquals(1,found.size());assertEquals(json.valueToTree(definition.inputSchema()),found.getFirst().path("function").path("parameters"));
                }
                var data=(java.util.Map<?,?>)result.evidence().get("data");assertEquals(meters.get("pulsepass.purchase.results").tag("result","created").counter().count(),((Number)data.get("created")).doubleValue());
                failSecond.set(true);var failed=service.run("synthetic");assertEquals("MODEL_ERROR",failed.status());assertEquals(2,failed.modelCalls());assertEquals(1,failed.toolCalls());assertEquals(ToolStatus.OK,failed.toolStatus());assertNotNull(failed.evidence());assertEquals(4,hits.get());
                failSecond.set(false);revoke.set(true);var denied=service.run("synthetic");assertEquals("FORBIDDEN",denied.status());assertEquals(ToolStatus.FORBIDDEN,denied.toolStatus());assertNull(denied.evidence());assertEquals(5,hits.get());
                assertEquals("FORBIDDEN",service.run("synthetic").status());assertEquals(5,hits.get());
            }
        } finally {server.stop(0);SecurityContextHolder.clearContext();jdbc.update("DELETE FROM user_credentials WHERE user_id=?",id);jdbc.update("DELETE FROM users WHERE id=?",id);}
    }
    @Test void injectedFailureStatusesRemainDistinctAndSafe() throws Exception {
        String name="p512f"+UUID.randomUUID();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long id=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",id,name,encoder.encode(UUID.randomUUID().toString()));
        var root=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var captured=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();captured.start();root.addAppender(captured);
        try {
            var admin=(AccountPrincipal)accounts.loadUserByUsername(name);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin,null,admin.getAuthorities()));
            var p=new LlmClientProperties(true,"http://127.0.0.1:1","stub","fake-key",Duration.ofMillis(200),Duration.ofSeconds(2),128,32768,65536,1,16,8192,"deepseek");
            var never=mock(ToolExecutor.class);
            LlmClient unknown=request->new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,null,"tool_calls",null,1,null,200,new LlmToolCall("call_1","shell","{}"));
            assertEquals("INVALID_RESPONSE",new SingleRoundToolCallingService(unknown,registry,never,accounts,json,p).run("synthetic").status());
            LlmClient malformed=request->new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,null,"tool_calls",null,1,null,200,new LlmToolCall("call_1","get_purchase_metrics","{\"sql\":\"SELECT 1\"}"));
            assertEquals("INVALID_RESPONSE",new SingleRoundToolCallingService(malformed,registry,never,accounts,json,p).run("synthetic").status());
            LlmClient inconsistent=request->new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,null,"stop",null,1,null,200,new LlmToolCall("call_1","get_purchase_metrics","{}"));
            assertEquals("INVALID_RESPONSE",new SingleRoundToolCallingService(inconsistent,registry,never,accounts,json,p).run("synthetic").status());
            LlmClient direct=request->new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,"synthetic text","stop",null,1,null,200);
            assertEquals("NO_TOOL_EVIDENCE",new SingleRoundToolCallingService(direct,registry,never,accounts,json,p).run("synthetic").status());
            for(var status:java.util.List.of(LlmStatus.DISABLED,LlmStatus.TIMEOUT)) {
                LlmClient failed=request->new LlmResponse(UUID.randomUUID(),null,status,null,null,null,1,status.name());
                var output=new SingleRoundToolCallingService(failed,registry,never,accounts,json,p).run("synthetic");
                assertEquals("MODEL_ERROR",output.status());assertEquals(status.name(),output.errorCode());assertEquals(1,output.modelCalls());
            }
            verifyNoInteractions(never);
            for(ToolStatus status:java.util.List.of(ToolStatus.FORBIDDEN,ToolStatus.TIMEOUT,ToolStatus.BUSY,ToolStatus.UNAVAILABLE,ToolStatus.PARTIAL)) {
                var fake=mock(ToolExecutor.class);var result=new com.pulsepass.agent.ToolResult(UUID.randomUUID(),"get_purchase_metrics",status,java.time.Instant.now(),"secret-sentinel","scope",java.util.Map.of("created",2,"password","secret-sentinel"),java.util.List.of("secret-sentinel"),null);
                when(fake.execute(anyString(),any(),anyString())).thenReturn(result);
                var hits=new AtomicInteger();LlmClient model=request->{int n=hits.incrementAndGet();return n==1?
                        new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,null,"tool_calls",null,1,null,200,new LlmToolCall("call_1","get_purchase_metrics","{}")):
                        new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,"synthetic explanation","stop",null,1,null,200);};
                var metric=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
                var service=new SingleRoundToolCallingService(model,registry,fake,accounts,json,p,metric);
                var actual=service.run("synthetic");verify(fake,times(1)).execute(anyString(),any(),anyString());assertEquals(status,actual.toolStatus());
                if(status==ToolStatus.FORBIDDEN){assertEquals("FORBIDDEN",actual.status());assertNull(actual.evidence());assertEquals(1,hits.get());}
                else {assertEquals("OK",actual.status());assertEquals(2,hits.get());assertFalse(json.writeValueAsString(actual.evidence()).contains("secret-sentinel"));}
                for(var meter:metric.getMeters())for(var tag:meter.getId().getTags())assertTrue(java.util.List.of("tool","status").contains(tag.getKey()));
            }
            String logs=captured.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));assertFalse(logs.contains("secret-sentinel"));
        } finally {root.detachAppender(captured);captured.stop();SecurityContextHolder.clearContext();jdbc.update("DELETE FROM user_credentials WHERE user_id=?",id);jdbc.update("DELETE FROM users WHERE id=?",id);}
    }
}
