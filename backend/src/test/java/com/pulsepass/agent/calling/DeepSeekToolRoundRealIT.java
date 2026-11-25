package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

/** Explicitly authorized paid external test. Never included in ordinary Maven regression. */
@EnabledIfSystemProperty(named="pulsepass.deepseek.tool.smoke",matches="true")
@SpringBootTest
class DeepSeekToolRoundRealIT {
    static final String FROM="2040-01-01T12:00:00Z", TO="2040-01-01T13:00:00Z";
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
    }
    @Autowired JdbcTemplate jdbc; @Autowired JdbcAccountDetails accounts; @Autowired PasswordEncoder encoder;
    @Autowired ToolRegistry registry; @Autowired ToolExecutor executor; @Autowired ObjectMapper json;
    @Test void authorizedSyntheticOrderRound() throws Exception {
        String secret=System.getenv("PULSEPASS_LLM_API_KEY");assumeTrue(secret!=null && !secret.isBlank(),"Missing authorized key");
        var start=java.time.LocalDateTime.parse("2040-01-01T12:00:00");var end=start.plusHours(1);
        assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end),"Synthetic-only window required");
        long user=0,activity=0,ticket=0;String username="p512real"+UUID.randomUUID();
        try {
            var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);user=key.getKey().longValue();
            jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",user,username,encoder.encode(UUID.randomUUID().toString()));
            key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('p512 synthetic','2041-01-03','2040-01-01','2040-12-31','ON_SALE')",Statement.RETURN_GENERATED_KEYS),key);activity=key.getKey().longValue();
            key=new GeneratedKeyHolder();long a=activity;jdbc.update(c->{var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'synthetic',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);s.setLong(1,a);return s;},key);ticket=key.getKey().longValue();
            jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,0)",ticket);
            jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',?)",user,activity,ticket,start.plusMinutes(10));
            assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<? AND status='CONFIRMED'",Long.class,start,end));
            assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end));
            var principal=(AccountPrincipal)accounts.loadUserByUsername(username);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));
            var p=new LlmClientProperties(true,"https://api.deepseek.com","deepseek-flash",secret,Duration.ofSeconds(3),Duration.ofSeconds(20),512,32768,65536,1,16,8192,"deepseek");
            try(var real=new OpenAiCompatibleLlmClient(p,json,null,fields->System.out.println("TEST_FIELD_NAMES "+fields))) {
                AtomicInteger calls=new AtomicInteger();
                LlmClient guard=request->{
                    if(calls.incrementAndGet()>2)throw new IllegalStateException("Request limit");
                    if(request.mode()==LlmRequest.Mode.TOOL_RESULT) {
                        try {var e=json.readTree(request.continuation().evidence());
                            if(!"OK".equals(e.path("status").asText()) || e.path("data").path("currentStatusCounts").path("CONFIRMED").asLong(-1)!=1
                                    || e.path("data").path("currentStatusCounts").path("CANCELLED").asLong(-1)!=0
                                    || jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end)!=1L
                                    || jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED' AND created_at>=? AND created_at<?",Long.class,a,start,end)!=1L)
                                throw new IllegalStateException("Unexpected evidence");
                        } catch(Exception e) { return new LlmResponse(UUID.randomUUID(),null,LlmStatus.INVALID_ARGUMENT,null,null,null,0,"UNSAFE_EVIDENCE"); }
                    }
                    System.out.println("REAL_BUDGET before_call="+calls.get()+" remaining="+(4-calls.get()));
                    var response=real.generate(request);
                    System.out.println("REAL_MODEL call="+calls.get()+" http="+response.httpStatus()+" status="+response.status()+" model="+("deepseek-flash".equals(response.model())?"deepseek-flash":"other")+" finish="+response.finishReason()+" usage="+response.usage()+" elapsed_ms="+response.elapsedMillis()+" error="+response.errorCode());
                    if(request.mode()==LlmRequest.Mode.TOOL_CALLING && response.toolCall()!=null) {
                        try {var intent=response.toolCall();var args=json.readTree(intent.arguments());
                            System.out.println("REAL_INTENT id="+intent.id()+" tool="+(ToolRegistry.ALLOWED.contains(intent.name())?intent.name():"unknown")+" arguments="+(FROM.equals(args.path("from").asText()) && TO.equals(args.path("to").asText()) && args.size()==2?"expected_window":"unexpected"));
                            if(!"get_order_statistics".equals(intent.name()) || !FROM.equals(args.path("from").asText()) || !TO.equals(args.path("to").asText()) || args.size()!=2)
                                return new LlmResponse(response.requestId(),null,LlmStatus.UNSUPPORTED_RESPONSE,null,null,null,response.elapsedMillis(),"UNEXPECTED_TOOL",response.httpStatus());
                        } catch(Exception e){return new LlmResponse(response.requestId(),null,LlmStatus.INVALID_RESPONSE,null,null,null,response.elapsedMillis(),"INVALID_ARGS",response.httpStatus());}
                    }
                    return response;
                };
                var service=new SingleRoundToolCallingService(guard,registry,executor,accounts,json,p);
                var result=service.run("Use the get_order_statistics tool to inspect orders created from 2040-01-01T12:00:00Z inclusive to 2040-01-01T13:00:00Z exclusive. Summarize the returned evidence.");
                System.out.println("REAL_TOOL status="+result.status()+" models="+result.modelCalls()+" tool_calls="+result.toolCalls()+" tool="+result.tool()+" call_id="+result.modelToolCallId()+" execution_id="+result.executionId()+" tool_status="+result.toolStatus()+" usage="+result.usage()+" elapsed_ms="+result.elapsedMillis()+" error="+result.errorCode());
                if(result.evidence()!=null)System.out.println("REAL_EVIDENCE "+json.writeValueAsString(result.evidence()));
                if(result.text()!=null)System.out.println("REAL_TOOL_TEXT "+result.text().replace(secret,"[REDACTED]").replaceAll("[\\r\\n]+"," "));
                assertEquals("OK",result.status());assertEquals(2,calls.get());assertEquals(1,result.toolCalls());assertEquals("get_order_statistics",result.tool());assertEquals(ToolStatus.OK,result.toolStatus());
                var counts=(java.util.Map<?,?>)((java.util.Map<?,?>)result.evidence().get("data")).get("currentStatusCounts");assertEquals(1L,((Number)counts.get("CONFIRMED")).longValue());assertEquals(0L,((Number)counts.get("CANCELLED")).longValue());
            }
        } finally {
            SecurityContextHolder.clearContext();if(activity!=0)jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);
            if(ticket!=0)jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);
            if(ticket!=0)jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);
            if(activity!=0)jdbc.update("DELETE FROM activities WHERE id=?",activity);
            if(user!=0){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",user);jdbc.update("DELETE FROM users WHERE id=?",user);}
            assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end),"Synthetic window cleanup");
            if(user!=0)assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Long.class,user),"Synthetic user cleanup");
            if(activity!=0)assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM activities WHERE id=?",Long.class,activity),"Synthetic activity cleanup");
            System.out.println("REAL_FIXTURE_CLEANUP window_empty=true fixture_deleted=true");
        }
    }
}
