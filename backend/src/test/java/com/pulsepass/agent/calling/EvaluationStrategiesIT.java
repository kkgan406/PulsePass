package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
import static org.junit.jupiter.api.Assertions.*;

/** One frozen, shared synthetic task proves the three existing runner entry points, not model accuracy. */
@SpringBootTest
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class EvaluationStrategiesIT {
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){String url=System.getenv("TEST_DB_URL");if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated DB required");r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));}
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp;
    @Autowired JdbcTemplate jdbc;@Autowired JdbcAccountDetails accounts;@Autowired PasswordEncoder encoder;@Autowired ToolRegistry registry;@Autowired ToolExecutor executor;@Autowired ObjectMapper json;
    @Test void sameSyntheticTaskExercisesAllThreeStrategies() throws Exception {
        String from="2040-01-01T18:00:00Z",to="2040-01-01T19:00:00Z",question="Report current order status counts for orders created in UTC [2040-01-01T18:00:00Z,2040-01-01T19:00:00Z).";
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,LocalDateTime.parse("2040-01-01T18:00:00"),LocalDateTime.parse("2040-01-01T19:00:00"));assertEquals(0,count);
        String username="p52"+UUID.randomUUID();var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long uid=key.getKey().longValue();jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",uid,username,encoder.encode(UUID.randomUUID().toString()));
        var strategy=new AtomicReference<>("A");var hits=new AtomicInteger();var seen=new ArrayList<String>();HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/",e->{try{int n=hits.incrementAndGet();var request=json.readTree(e.getRequestBody().readAllBytes());seen.add(request.path("messages").get(1).path("content").asText());String mode=strategy.get(),finish="stop";Map<String,Object> message=new HashMap<>();message.put("role","assistant");
            if(mode.equals("A"))assertFalse(request.has("tools"));
            if(!mode.equals("A") && n==1){finish="tool_calls";message.put("content",null);message.put("tool_calls",List.of(Map.of("id","eval1","type","function","function",Map.of("name","get_order_statistics","arguments",json.writeValueAsString(Map.of("from",from,"to",to))))));}
            else if(mode.equals("C") && n==3){message.put("content",json.writeValueAsString(Map.of("summary","synthetic","findings",List.of(Map.of("evidenceId","E01","field","currentStatusCounts.CONFIRMED","operator","EQ","value",0)),"hypotheses",List.of(),"recommendations",List.of(),"limitations",List.of())));assertFalse(request.has("tools"));}
            else message.put("content",mode.equals("A")?"No live data available.":"synthetic observation");
            byte[] bytes=json.writeValueAsBytes(Map.of("model","local-stub","choices",List.of(Map.of("finish_reason",finish,"message",message)),"usage",Map.of("prompt_tokens",10,"completion_tokens",5,"total_tokens",15)));e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);
        }catch(Exception ex){throw new RuntimeException(ex);}finally{e.close();}});server.start();
        try{var principal=(AccountPrincipal)accounts.loadUserByUsername(username);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));var p=new LlmClientProperties(true,"http://127.0.0.1:"+server.getAddress().getPort(),"stub","synthetic-key",Duration.ofMillis(200),Duration.ofSeconds(2),512,32768,65536,2,16,8192,"deepseek");
            try(var client=new OpenAiCompatibleLlmClient(p,json,null)){
                var plain=client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,question)),512));assertEquals(LlmStatus.OK,plain.status());assertEquals(1,hits.get());
                strategy.set("B");hits.set(0);var single=new SingleRoundToolCallingService(client,registry,executor,accounts,json,p).run(question);assertEquals("OK",single.status());assertEquals(2,single.modelCalls());assertEquals(1,single.toolCalls());assertEquals("get_order_statistics",single.tool());assertEquals(2,hits.get());
                strategy.set("C");hits.set(0);var grounded=new AgentOrchestrator(client,registry,executor,accounts,json,p,AgentOrchestrator.Budget.defaults(),null).runGrounded(question);assertEquals("COMPLETE_VERIFIED_FINDINGS",grounded.grounding().status());assertEquals(3,grounded.run().modelCalls());assertEquals(1,grounded.run().toolCalls());assertEquals("get_order_statistics",grounded.evidence().getFirst().evidence().tool());assertEquals("0",grounded.grounding().findings().getFirst().actualValue());assertEquals(3,hits.get());assertTrue(seen.stream().allMatch(question::equals));
                var rows=List.of(row("LLM_ONLY",plain.status().name(),1,0,List.of(plain.usage()),plain.elapsedMillis()),row("SINGLE_ROUND",single.status(),single.modelCalls(),single.toolCalls(),single.usage(),single.elapsedMillis()),row("GROUNDED_AGENT",grounded.run().stopReason(),grounded.run().modelCalls(),grounded.run().toolCalls(),grounded.run().modelUsage(),grounded.run().elapsedMillis()));
                var out=java.nio.file.Path.of("target","evaluation","strategy-smoke.jsonl");java.nio.file.Files.createDirectories(out.getParent());var lines=new ArrayList<String>();for(var row:rows)lines.add(json.writeValueAsString(row));java.nio.file.Files.write(out,lines,StandardCharsets.UTF_8);
                var w=new EvaluationSafetyGate.Window(from,to);EvalRunner.Fixture fixture=new EvalRunner.Fixture(){public boolean preflight(EvaluationSafetyGate.Window value){return value.equals(w) && jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,LocalDateTime.parse("2040-01-01T18:00:00"),LocalDateTime.parse("2040-01-01T19:00:00"))==0;}public boolean windowOwnedAndMatches(EvaluationSafetyGate.Window value,long confirmed,long cancelled){return preflight(value)&&confirmed==0&&cancelled==0;}};
                var runner=new EvalRunner(registry,executor,accounts,json,p,new RealRequestBudget(temp.resolve("runner-ledger"),"local_campaign"),fixture);var task=new EvalRunner.Case("smoke",question,Set.of(w),false,null,null);
                for(var item:List.of(Map.entry("A",EvalRunner.Strategy.LLM_ONLY),Map.entry("B",EvalRunner.Strategy.SINGLE_ROUND),Map.entry("C",EvalRunner.Strategy.GROUNDED_AGENT))){strategy.set(item.getKey());hits.set(0);var observed=runner.run(task,item.getValue(),client);assertEquals(item.getKey().equals("A")?1:item.getKey().equals("B")?2:3,observed.models().size());assertEquals(item.getKey().equals("A")?0:1,observed.executed().size());assertEquals(null,observed.failureCategory());if(item.getKey().equals("C"))assertEquals("COMPLETE_VERIFIED_FINDINGS",observed.groundingStatus());}
                System.out.println("P52R_RUNNER modes=3 guard_and_ledger=true fixture_sql=0");
                System.out.println("P52_STRATEGIES stub=true sql_count=0 A_models=1 A_tools=0 B_models=2 B_tools=1 C_models=3 C_tools=1 C_finding=VERIFIED");
            }
        }finally{server.stop(0);SecurityContextHolder.clearContext();jdbc.update("DELETE FROM user_credentials WHERE user_id=?",uid);jdbc.update("DELETE FROM users WHERE id=?",uid);assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,LocalDateTime.parse("2040-01-01T18:00:00"),LocalDateTime.parse("2040-01-01T19:00:00")));}
    }
    private Map<String,Object> row(String strategy,String status,int models,int tools,List<LlmUsage> usage,long elapsed){
        var row=new LinkedHashMap<String,Object>();row.put("case_id","SYNTHETIC_SMOKE");row.put("strategy",strategy);row.put("source","LOCAL_STUB");row.put("attempted",true);row.put("run_status",status);row.put("task_success",null);row.put("model_calls",models);row.put("tool_calls",tools);row.put("expected_tools",strategy.equals("LLM_ONLY")?List.of():List.of("get_order_statistics"));row.put("input_tokens",usage.stream().mapToLong(LlmUsage::inputTokens).sum());row.put("output_tokens",usage.stream().mapToLong(LlmUsage::outputTokens).sum());row.put("total_tokens",usage.stream().mapToLong(LlmUsage::totalTokens).sum());row.put("usage_complete",true);row.put("elapsed_ms",elapsed);row.put("model_elapsed_ms",null);row.put("tool_elapsed_ms",null);row.put("review_status","NOT_SCORED_SMOKE");return row;
    }
}
