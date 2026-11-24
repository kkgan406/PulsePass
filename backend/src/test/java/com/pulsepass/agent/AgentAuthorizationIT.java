package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

@SpringBootTest
class AgentAuthorizationIT {
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired JdbcAccountDetails accounts;
    @Autowired PasswordEncoder encoder;
    @Autowired OperationalDiagnosticService service;
    @Autowired ToolExecutor actualExecutor;
    @Test void internalExecutorRequiresRealCurrentAdmin()throws Exception{
        String name="r2a"+UUID.randomUUID(),pass=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long id=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'USER')",id,name,encoder.encode(pass));
        var json=new ObjectMapper();var args=json.createObjectNode();
        try{
            SecurityContextHolder.clearContext();assertEquals(ToolStatus.FORBIDDEN,actualExecutor.execute("get_purchase_metrics",json.readTree("{\"userId\":1,\"role\":\"ADMIN\"}"),null).status());
            var user=(AccountPrincipal)accounts.loadUserByUsername(name);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated(user,null));assertEquals(ToolStatus.FORBIDDEN,actualExecutor.execute("get_purchase_metrics",args,null).status());
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,user.getAuthorities()));assertEquals(ToolStatus.FORBIDDEN,actualExecutor.execute("get_purchase_metrics",args,null).status());
            jdbc.update("UPDATE user_credentials SET role='ADMIN',auth_version=auth_version+1 WHERE user_id=?",id);var admin=(AccountPrincipal)accounts.loadUserByUsername(name);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(admin,null,admin.getAuthorities()));
            assertEquals(ToolStatus.OK,actualExecutor.execute("get_purchase_metrics",args,null).status());
            jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?",id);assertEquals(ToolStatus.FORBIDDEN,actualExecutor.execute("get_purchase_metrics",args,null).status());
            jdbc.update("UPDATE user_credentials SET enabled=1,role='USER',auth_version=auth_version+1 WHERE user_id=?",id);assertEquals(ToolStatus.FORBIDDEN,actualExecutor.execute("get_purchase_metrics",args,null).status());
            System.out.println("PHASE50R2 INTERNAL no_auth=FORBIDDEN unauthenticated=FORBIDDEN user=FORBIDDEN admin=OK disabled=FORBIDDEN downgraded=FORBIDDEN forged=FORBIDDEN");
        }finally{SecurityContextHolder.clearContext();jdbc.update("DELETE FROM user_credentials WHERE user_id=?",id);jdbc.update("DELETE FROM users WHERE id=?",id);}
    }
    @Test void queuedDisabledAndDowngradedAdminsNeverReachOrderQuery() throws Exception {
        String name="r2"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long user=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",user,name,encoder.encode(password));
        try {
            for(String change:List.of("disabled","downgraded","expired")) {
                jdbc.update("UPDATE user_credentials SET enabled=1,role='ADMIN',auth_version=auth_version+1 WHERE user_id=?",user);
                var principal=(AccountPrincipal)accounts.loadUserByUsername(name);var auth=UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities());
                var occupied=new CountDownLatch(1);var release=new CountDownLatch(1);var realQueries=new AtomicInteger();
                AgentTool<Void> blocker=new AgentTool<>() {
                    public ToolDefinition definition(){return new ToolDefinition("get_system_health","blocker",Map.of(),Duration.ofSeconds(10),true);}
                    public Void parseArguments(JsonNode n){ToolArgumentValidator.empty(n);return null;}
                    public ToolResult execute(Void n,ToolContext ctx){occupied.countDown();try{release.await(8,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return new ToolResult(ctx.executionId(),definition().name(),ToolStatus.OK,Instant.now(),"test","test",null,List.of(),null);}
                };
                AgentTool<Void> order=new AgentTool<>() {
                    public ToolDefinition definition(){return new ToolDefinition("get_order_statistics","real query",Map.of(),change.equals("expired")?Duration.ofMillis(400):Duration.ofSeconds(10),true);}
                    public Void parseArguments(JsonNode n){ToolArgumentValidator.empty(n);return null;}
                    public ToolResult execute(Void n,ToolContext ctx){realQueries.incrementAndGet();return service.orders(new ToolArgumentValidator.Window(Instant.now().minusSeconds(60),Instant.now()),ctx);}
                };
                try(var executor=new ToolExecutor(new ToolRegistry(List.of(blocker,order)),()->AgentToolConfiguration.captureAuthorization(accounts),1,1,null)) {
                    var out1=new AtomicReference<ToolResult>();var out2=new AtomicReference<ToolResult>();
                    Thread first=new Thread(()->{SecurityContextHolder.getContext().setAuthentication(auth);try{out1.set(executor.execute("get_system_health",new ObjectMapper().createObjectNode(),null));}finally{SecurityContextHolder.clearContext();}});
                    Thread queued=new Thread(()->{SecurityContextHolder.getContext().setAuthentication(auth);try{out2.set(executor.execute("get_order_statistics",new ObjectMapper().createObjectNode(),null));}finally{SecurityContextHolder.clearContext();}});
                    first.start();assertTrue(occupied.await(5,TimeUnit.SECONDS));queued.start();long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                    while(executor.queuedTasks()!=1 && System.nanoTime()<until)Thread.onSpinWait();assertEquals(1,executor.queuedTasks());
                    if(change.equals("disabled"))jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?",user);
                    else if(change.equals("downgraded"))jdbc.update("UPDATE user_credentials SET role='USER',auth_version=auth_version+1 WHERE user_id=?",user);
                    if(change.equals("expired")){queued.join(3000);assertFalse(queued.isAlive());assertEquals(0,executor.queuedTasks());}
                    release.countDown();queued.join(6000);first.join(6000);assertFalse(queued.isAlive());assertNotNull(out2.get());assertEquals(change.equals("expired")?ToolStatus.TIMEOUT:ToolStatus.FORBIDDEN,out2.get().status());assertEquals(0,realQueries.get());
                    System.out.printf("PHASE50R2 QUEUED change=%s queue_observed=1 status=%s order_queries=0%n",change,out2.get().status());
                } finally {release.countDown();}
            }
        } finally {jdbc.update("DELETE FROM user_credentials WHERE user_id=?",user);jdbc.update("DELETE FROM users WHERE id=?",user);}
    }
}
