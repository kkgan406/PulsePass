package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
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

/** Separately authorized, bounded paid test; excluded from normal regression. */
@EnabledIfSystemProperty(named="pulsepass.deepseek.multiround.smoke",matches="true")
@SpringBootTest
class DeepSeekMultiRoundRealIT {
    static final String A="2040-01-01T12:00:00Z", AE="2040-01-01T13:00:00Z", B="2040-01-01T14:00:00Z", BE="2040-01-01T15:00:00Z";
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
    }
    @Autowired JdbcTemplate jdbc;@Autowired JdbcAccountDetails accounts;@Autowired PasswordEncoder encoder;@Autowired ToolRegistry registry;@Autowired ToolExecutor executor;@Autowired ObjectMapper json;
    private long user() {var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);return key.getKey().longValue();}
    private long count(String from,String to,String status) {
        var start=LocalDateTime.parse(from.substring(0,19));var end=LocalDateTime.parse(to.substring(0,19));
        return status==null?jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end):jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<? AND status=?",Long.class,start,end,status);
    }
    @Test void twoSyntheticWindowsOnly() throws Exception {
        String secret=System.getenv("PULSEPASS_LLM_API_KEY");assumeTrue(secret!=null&&!secret.isBlank(),"Authorized key required");
        assertEquals(0,count(A,AE,null));assertEquals(0,count(B,BE,null));
        var users=new ArrayList<Long>();long activity=0,ticket=0;String username="p513real"+UUID.randomUUID();
        try {
            long admin=user();users.add(admin);long buyer1=user();users.add(buyer1);long buyer2=user();users.add(buyer2);
            jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(UUID.randomUUID().toString()));
            var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('p513 synthetic','2041-01-03','2040-01-01','2040-12-31','ON_SALE')",Statement.RETURN_GENERATED_KEYS),key);activity=key.getKey().longValue();
            key=new GeneratedKeyHolder();long aid=activity;jdbc.update(c->{var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'synthetic',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);s.setLong(1,aid);return s;},key);ticket=key.getKey().longValue();
            jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,3,0)",ticket);
            jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',?)",admin,activity,ticket,LocalDateTime.parse("2040-01-01T12:10:00"));
            jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',?)",buyer1,activity,ticket,LocalDateTime.parse("2040-01-01T14:10:00"));
            jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CANCELLED',?)",buyer2,activity,ticket,LocalDateTime.parse("2040-01-01T14:20:00"));
            assertEquals(1,count(A,AE,null));assertEquals(1,count(A,AE,"CONFIRMED"));assertEquals(2,count(B,BE,null));assertEquals(1,count(B,BE,"CONFIRMED"));assertEquals(1,count(B,BE,"CANCELLED"));
            var principal=(AccountPrincipal)accounts.loadUserByUsername(username);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));
            var p=new LlmClientProperties(true,"https://api.deepseek.com","deepseek-flash",secret,Duration.ofSeconds(3),Duration.ofSeconds(20),512,32768,65536,1,16,8192,"deepseek");
            try(var real=new OpenAiCompatibleLlmClient(p,json,null)) {
                var calls=new AtomicInteger();var selected=new HashSet<String>();
                LlmClient guard=request->{int n=calls.incrementAndGet();if(n>3)throw new IllegalStateException("request limit");
                    try {
                        if(n>1) {
                            var history=request.conversation();if(history==null || history.exchanges().size()!=selected.size())throw new IllegalArgumentException();
                            for(var exchange:history.exchanges()) {
                                JsonNode args=json.readTree(exchange.call().arguments()),evidence=json.readTree(exchange.evidence());String from=args.path("from").asText(),to=args.path("to").asText();
                                boolean isA=A.equals(from)&&AE.equals(to),isB=B.equals(from)&&BE.equals(to);if(!isA&&!isB)throw new IllegalArgumentException();
                                if(!"OK".equals(evidence.path("status").asText()) || !from.equals(evidence.path("data").path("from").asText()) || !to.equals(evidence.path("data").path("to").asText())
                                        || !"current status of orders created in UTC [from,to); not cancellation events".equals(evidence.path("scope").asText()) || !only(evidence,Set.of("status","data","scope")) || !only(evidence.path("data"),Set.of("from","to","currentStatusCounts"))
                                        || !only(evidence.path("data").path("currentStatusCounts"),Set.of("CONFIRMED","CANCELLED")))throw new IllegalArgumentException();
                                long total=count(from,to,null),confirmed=count(from,to,"CONFIRMED"),cancelled=count(from,to,"CANCELLED");
                                if(total!=(isA?1:2) || confirmed!=1 || cancelled!=(isA?0:1) || evidence.path("data").path("currentStatusCounts").path("CONFIRMED").asLong(-1)!=confirmed || evidence.path("data").path("currentStatusCounts").path("CANCELLED").asLong(-1)!=cancelled)throw new IllegalArgumentException();
                                long owned=jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND created_at>=? AND created_at<?",Long.class,aid,LocalDateTime.parse(from.substring(0,19)),LocalDateTime.parse(to.substring(0,19)));
                                if(owned!=total)throw new IllegalArgumentException();
                            }
                        }
                        System.out.println("REAL_BUDGET before_call="+n+" remaining="+(4-n));var response=real.generate(request);
                        System.out.println("REAL_MODEL call="+n+" http="+response.httpStatus()+" status="+response.status()+" model="+("deepseek-flash".equals(response.model())?"deepseek-flash":"other")+" finish="+response.finishReason()+" usage="+response.usage()+" elapsed_ms="+response.elapsedMillis()+" error="+response.errorCode());
                        if(response.status()!=LlmStatus.OK)return response;
                        if(response.toolCalls().isEmpty()) {
                            if(selected.size()!=2)return rejected(response);
                        } else {
                            if(selected.size()==2 || response.toolCalls().size()>2-selected.size())return rejected(response);
                            var next=new HashSet<String>();
                            for(var call:response.toolCalls()) {
                                if(!"get_order_statistics".equals(call.name()))return rejected(response);
                                JsonNode args=json.readTree(call.arguments());String from=args.path("from").asText(),to=args.path("to").asText();String window=A.equals(from)&&AE.equals(to)?"A":B.equals(from)&&BE.equals(to)?"B":"OTHER";
                                System.out.println("REAL_CHOICE call="+n+" tool=get_order_statistics call_id="+call.id()+" window="+window);
                                if("OTHER".equals(window)||args.size()!=2||selected.contains(window)||!next.add(window))return rejected(response);
                            }
                            selected.addAll(next);
                        }
                        return response;
                    }catch(Exception e){return new LlmResponse(UUID.randomUUID(),null,LlmStatus.INVALID_ARGUMENT,null,null,null,0,"SYNTHETIC_GUARD");}
                };
                var agent=new AgentOrchestrator(guard,registry,executor,accounts,json,p,new AgentOrchestrator.Budget(3,2,Duration.ofSeconds(90),1),null);
                var result=agent.run("Use get_order_statistics to inspect both UTC creation-time windows [2040-01-01T12:00:00Z, 2040-01-01T13:00:00Z) and [2040-01-01T14:00:00Z, 2040-01-01T15:00:00Z). You may request both queries together or in separate turns. After obtaining both results compare the counts and current statuses. Do not interpret current statuses as cancellation events in the window.");
                System.out.println("REAL_AGENT status="+result.status()+" stop="+result.stopReason()+" models="+result.modelCalls()+" tools="+result.toolCalls()+" elapsed_ms="+result.elapsedMillis()+" usage="+result.modelUsage()+" error="+result.errorCode());
                for(var evidence:result.evidence())System.out.println("REAL_EVIDENCE execution_id="+evidence.executionId()+" tool="+evidence.tool()+" status="+evidence.status()+" safe="+evidence.safeJson());
                if(result.finalText()!=null)System.out.println("REAL_FINAL "+result.finalText().replace(secret,"[REDACTED]").replaceAll("[\\r\\n]+"," "));
                assertEquals("COMPLETE",result.stopReason());assertTrue(calls.get()==2 || calls.get()==3);assertEquals(2,result.toolCalls());assertEquals(2,result.evidence().size());assertTrue(result.evidence().stream().allMatch(e->e.status()==ToolStatus.OK));
            }
        } finally {
            SecurityContextHolder.clearContext();if(activity!=0)jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);if(ticket!=0)jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);if(ticket!=0)jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);if(activity!=0)jdbc.update("DELETE FROM activities WHERE id=?",activity);
            for(long u:users){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",u);jdbc.update("DELETE FROM users WHERE id=?",u);}
            assertEquals(0,count(A,AE,null));assertEquals(0,count(B,BE,null));
            if(activity!=0)assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM activities WHERE id=?",Long.class,activity));
            for(long u:users)assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=?",Long.class,u));
            System.out.println("REAL_FIXTURE_CLEANUP windows_empty=true fixtures_deleted=true");
        }
    }
    private LlmResponse rejected(LlmResponse response){return new LlmResponse(response.requestId(),null,LlmStatus.UNSUPPORTED_RESPONSE,null,null,response.usage(),response.elapsedMillis(),"UNEXPECTED_TOOL",response.httpStatus());}
    private static boolean only(JsonNode node,Set<String> fields){if(!node.isObject())return false;var it=node.fieldNames();while(it.hasNext())if(!fields.contains(it.next()))return false;return true;}
}
