package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.observability.CorrelationFilter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
class ObservabilityHttpIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) throws Exception {PurchaseIT.database(registry);}
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired MeterRegistry meters;
    @Autowired CorrelationFilter filter;
    @SpyBean org.springframework.transaction.PlatformTransactionManager tx;
    @SpyBean com.pulsepass.order.OrderRepository orders;
    @SpyBean com.pulsepass.order.CancellationRepository cancellationRepo;
    final List<Long> users=new ArrayList<>(),activities=new ArrayList<>();
    long user,other,admin;String userName,otherName,adminName,password;boolean retain;
    record Fixture(long activity,long ticket,int initial){}
    long insert(String sql,Object... args){var key=new GeneratedKeyHolder();jdbc.update(c->{var p=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);return p;},key);return key.getKey().longValue();}
    long user(String name,String role){long id=insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))");users.add(id);jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,?)",id,name,encoder.encode(password),role);return id;}
    Fixture fixture(int stock){long a=insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')",UUID.randomUUID().toString());activities.add(a);long t=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,123.45,'ON_SALE')",a,UUID.randomUUID().toString());jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)",t,stock,stock);return new Fixture(a,t,stock);}
    long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    @BeforeEach void setup(){String id=UUID.randomUUID().toString();password=UUID.randomUUID().toString()+UUID.randomUUID();userName="u"+id;otherName="v"+id;adminName="a"+id;user=user(userName,"USER");other=user(otherName,"USER");admin=user(adminName,"ADMIN");}
    @AfterEach void cleanup(){org.mockito.Mockito.reset(tx,orders,cancellationRepo);if(retain)return;for(long u:users)jdbc.update("DELETE FROM purchase_requests WHERE user_id=?",u);for(long a:activities){jdbc.update("DELETE FROM orders WHERE activity_id=?",a);jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON t.id=i.ticket_type_id WHERE t.activity_id=?",a);jdbc.update("DELETE FROM ticket_types WHERE activity_id=?",a);jdbc.update("DELETE FROM activities WHERE id=?",a);}for(long u:users){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",u);jdbc.update("DELETE FROM users WHERE id=?",u);}}
    double metric(String name,String tag,String value){return meters.get(name).tag(tag,value).counter().count();}
    class Client {
        final int target;final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);final HttpClient http=HttpClient.newBuilder().cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER).connectTimeout(java.time.Duration.ofSeconds(5)).build();
        Client(int target){this.target=target;}
        HttpResponse<String> request(String method,String path,String body,String csrf,String key,String correlation)throws Exception{
            var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+target+path)).timeout(java.time.Duration.ofSeconds(15));if(csrf!=null)b.header("X-CSRF-TOKEN",csrf);if(key!=null)b.header("Idempotency-Key",key);if(correlation!=null)b.header("X-Correlation-ID",correlation);
            if(method.equals("GET"))b.GET();else{b.header("Content-Type",path.endsWith("/login")?"application/x-www-form-urlencoded":"application/json");b.POST(HttpRequest.BodyPublishers.ofString(body==null?"":body));}return http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        String csrf()throws Exception{return json.readTree(request("GET","/api/v1/auth/csrf",null,null,null,null).body()).get("token").asText();}
        int login(String name,String pass)throws Exception{return request("POST","/api/v1/auth/login","username="+URLEncoder.encode(name,StandardCharsets.UTF_8)+"&password="+URLEncoder.encode(pass,StandardCharsets.UTF_8),csrf(),null,null).statusCode();}
        HttpResponse<String> buy(long u,long t,String key,String csrf)throws Exception{return request("POST","/api/v1/purchases","{\"userId\":"+u+",\"ticketTypeId\":"+t+"}",csrf,key,null);}
    }
    Client client(){return new Client(port);}
    @Test void realHttpMetricsDiagnosticsAndCorrelation() throws Exception {
        Fixture f=fixture(1);long otherTicket=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,222.00,'ON_SALE')",f.activity(),UUID.randomUUID().toString());jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,1)",otherTicket);
        double created=metric("pulsepass.purchase.results","result","created"),replay=metric("pulsepass.purchase.results","result","replay"),sold=metric("pulsepass.purchase.results","result","sold_out"),active=metric("pulsepass.purchase.results","result","active_order"),conflict=metric("pulsepass.purchase.results","result","key_conflict");
        double loginFail=metric("pulsepass.security.events","result","login_failure"),loginOk=metric("pulsepass.security.events","result","login_success"),denied=metric("pulsepass.security.events","result","authorization_rejected"),authRejected=metric("pulsepass.security.events","result","authentication_rejected");
        var anon=client();assertEquals(401,anon.request("GET","/api/v1/admin/diagnostics/summary",null,null,null,null).statusCode());assertEquals(401,anon.request("GET","/actuator/prometheus",null,null,null,null).statusCode());assertEquals(401,anon.request("GET","/actuator/metrics",null,null,null,null).statusCode());
        assertEquals(401,anon.login(userName,"invalid-password"));var u=client();assertEquals(204,u.login(userName,password));String csrf=u.csrf();
        assertEquals(403,u.request("GET","/api/v1/admin/diagnostics/summary",null,null,null,null).statusCode());assertEquals(403,u.request("GET","/actuator/prometheus",null,null,null,null).statusCode());String key=UUID.randomUUID().toString();var first=u.buy(user,f.ticket(),key,csrf);assertEquals(201,first.statusCode());assertEquals(first.body(),u.buy(user,f.ticket(),key,csrf).body());
        assertEquals(409,u.buy(user,otherTicket,key,csrf).statusCode());assertEquals(409,u.buy(user,f.ticket(),UUID.randomUUID().toString(),csrf).statusCode());
        var v=client();assertEquals(204,v.login(otherName,password));assertEquals(409,v.buy(other,f.ticket(),UUID.randomUUID().toString(),v.csrf()).statusCode());
        assertEquals(created+1,metric("pulsepass.purchase.results","result","created"));assertEquals(replay+1,metric("pulsepass.purchase.results","result","replay"));assertEquals(sold+1,metric("pulsepass.purchase.results","result","sold_out"));assertEquals(active+1,metric("pulsepass.purchase.results","result","active_order"));assertEquals(conflict+1,metric("pulsepass.purchase.results","result","key_conflict"));
        long order=json.readTree(first.body()).get("orderId").asLong();double cancel=metric("pulsepass.cancellation.results","result","success"),again=metric("pulsepass.cancellation.results","result","already_cancelled");
        String body="{\"userId\":"+user+"}";assertEquals(200,u.request("POST","/api/v1/orders/"+order+"/cancel",body,csrf,null,null).statusCode());assertEquals(409,u.request("POST","/api/v1/orders/"+order+"/cancel",body,csrf,null,null).statusCode());
        assertEquals(cancel+1,metric("pulsepass.cancellation.results","result","success"));assertEquals(again+1,metric("pulsepass.cancellation.results","result","already_cancelled"));
        assertTrue(metric("pulsepass.security.events","result","login_failure")>=loginFail+1);assertTrue(metric("pulsepass.security.events","result","login_success")>=loginOk+2);assertTrue(metric("pulsepass.security.events","result","authorization_rejected")>=denied+1);assertTrue(metric("pulsepass.security.events","result","authentication_rejected")>=authRejected+1);
        assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CANCELLED'",f.activity()));assertEquals(1,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));assertEquals(1,scalar("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_status='SUCCEEDED'",user));
        String valid="00000000-0000-4000-8000-000000000001";var response=anon.request("GET","/api/v1/activities",null,null,null,valid);assertEquals(valid,response.headers().firstValue("X-Correlation-ID").orElseThrow());String invalid="x".repeat(90);String generated=anon.request("GET","/api/v1/activities",null,null,null,invalid).headers().firstValue("X-Correlation-ID").orElseThrow();assertNotEquals(invalid,generated);assertNotNull(UUID.fromString(generated));
        var a=client();assertEquals(204,a.login(adminName,password));var diag=a.request("GET","/api/v1/admin/diagnostics/summary",null,null,null,null);assertEquals(200,diag.statusCode());JsonNode node=json.readTree(diag.body());assertFalse(node.path("historicalWindow").path("available").asBoolean());assertFalse(node.path("databaseOrderTotals").path("available").asBoolean());for(String gauge:List.of("max","active","idle","pending"))assertTrue(node.path("hikari").path(gauge).path("available").asBoolean(),gauge);assertTrue(node.path("http").path("available").asBoolean());
        assertEquals(200,a.request("GET","/actuator/metrics",null,null,null,null).statusCode());assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=?",f.activity()));assertEquals(1,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));
        var prom=a.request("GET","/actuator/prometheus",null,null,null,null);assertEquals(200,prom.statusCode());assertTrue(prom.body().contains("pulsepass_purchase_results_total"));assertTrue(prom.body().contains("hikaricp_connections_active"));assertTrue(prom.body().contains("http_server_requests_seconds_bucket"));assertTrue(prom.body().contains("jvm_memory_used_bytes"));assertTrue(prom.body().contains("process_cpu_usage"));assertFalse(prom.body().contains(key));assertFalse(prom.body().contains(password));assertFalse(prom.body().contains("uri=\"/api/v1/orders/"+order+"\""));
        String samples=prom.body().lines().filter(line->line.startsWith("pulsepass_purchase_results_total{")||line.startsWith("hikaricp_connections_active{")).limit(12).collect(java.util.stream.Collectors.joining(";"));System.out.println("PHASE44 SCRAPE "+samples);
        for(var m:meters.getMeters())if(m.getId().getName().startsWith("pulsepass."))for(var tag:m.getId().getTags())assertTrue(Set.of("result","kind").contains(tag.getKey()));
        System.out.printf("PHASE44 HTTP activity=%d ticket=%d user=%d order=%d created_delta=1 replay_delta=1 sold_delta=1 conflict_delta=1 active_delta=1 cancelled=1 stock=1 direct_scrape=200 hikari_max=%s%n",f.activity(),f.ticket(),user,order,node.path("hikari").path("max").path("value"));retain=true;
    }
    @Test void concurrentReplayCountsThreeRounds() throws Exception {
        var u=client();assertEquals(204,u.login(userName,password));String csrf=u.csrf();double created=metric("pulsepass.purchase.results","result","created"),replay=metric("pulsepass.purchase.results","result","replay");
        for(int round=1;round<=3;round++){Fixture f=fixture(1);String key=UUID.randomUUID().toString();var pool=Executors.newFixedThreadPool(20);var ready=new CountDownLatch(20);var go=new CountDownLatch(1);List<Future<HttpResponse<String>>> fs=new ArrayList<>();
            try{for(int i=0;i<20;i++)fs.add(pool.submit(()->{ready.countDown();if(!go.await(15,TimeUnit.SECONDS))throw new TimeoutException();return u.buy(user,f.ticket(),key,csrf);}));assertTrue(ready.await(15,TimeUnit.SECONDS));go.countDown();Set<String> bodies=new HashSet<>();for(var future:fs){var r=future.get(45,TimeUnit.SECONDS);assertEquals(201,r.statusCode());bodies.add(r.body());}assertEquals(1,bodies.size());assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",f.activity()));assertEquals(0,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));System.out.printf("PHASE44 CONCURRENCY round=%d requests=20 orders=1 replay=19%n",round);
            }finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}}
        assertEquals(created+3,metric("pulsepass.purchase.results","result","created"));assertEquals(replay+57,metric("pulsepass.purchase.results","result","replay"));
    }
    @Test void rollbackAndUnknownDoNotCountCreated() throws Exception {
        Fixture f=fixture(1);var u=client();assertEquals(204,u.login(userName,password));String csrf=u.csrf();double created=metric("pulsepass.purchase.results","result","created"),unknown=metric("pulsepass.purchase.results","result","unknown");
        org.mockito.Mockito.doAnswer(inv->{jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,-1,'CONFIRMED',UTC_TIMESTAMP(3))",inv.getArgument(0),inv.getArgument(1),inv.getArgument(2));return 0L;}).when(orders).insert(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any());
        assertEquals(500,u.buy(user,f.ticket(),UUID.randomUUID().toString(),csrf).statusCode());org.mockito.Mockito.reset(orders);assertEquals(created,metric("pulsepass.purchase.results","result","created"));assertEquals(1,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));
        org.mockito.Mockito.doAnswer(inv->{tx.rollback(inv.getArgument(0));throw new org.springframework.transaction.TransactionSystemException("test uncertainty");}).when(tx).commit(org.mockito.ArgumentMatchers.any());
        assertEquals(503,u.buy(user,f.ticket(),UUID.randomUUID().toString(),csrf).statusCode());org.mockito.Mockito.reset(tx);assertEquals(created,metric("pulsepass.purchase.results","result","created"));assertEquals(unknown+1,metric("pulsepass.purchase.results","result","unknown"));assertEquals(0,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=?",f.activity()));
        System.out.println("PHASE44 FAULT mysql_check_3819=rollback commit_unknown=simulated http=503 created_delta=0 unknown_delta=1");
    }
    @Test void cancellationDatabaseFaultIsObservedAfterRollback() throws Exception {
        Fixture f=fixture(1);var u=client();assertEquals(204,u.login(userName,password));String csrf=u.csrf();var result=u.buy(user,f.ticket(),UUID.randomUUID().toString(),csrf);assertEquals(201,result.statusCode());long id=json.readTree(result.body()).get("orderId").asLong();double errors=metric("pulsepass.cancellation.results","result","db_error");
        org.mockito.Mockito.doAnswer(inv->{jdbc.update("UPDATE inventories SET available=total+1 WHERE ticket_type_id=?",(Object)inv.getArgument(0));return 0;}).when(cancellationRepo).restoreInventory(org.mockito.ArgumentMatchers.anyLong());
        var response=u.request("POST","/api/v1/orders/"+id+"/cancel","{\"userId\":"+user+"}",csrf,null,null);assertEquals(500,response.statusCode());assertEquals(errors+1,metric("pulsepass.cancellation.results","result","db_error"));assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE id=? AND status='CONFIRMED'",id));assertEquals(0,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));
        System.out.println("PHASE44 CANCEL_FAULT mysql_check_3819 rollback=true db_error_delta=1");
    }
    @Test void processRestartResetsCountersButNotOrders() throws Exception {
        Fixture f=fixture(1);int childPort;try(var socket=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress())){childPort=socket.getLocalPort();}Process first=null,second=null;
        try {
            first=AuthenticationHttpIT.startChild(childPort);AuthenticationHttpIT.awaitHealth(first,childPort);var buyer=new Client(childPort);assertEquals(204,buyer.login(userName,password));assertEquals(201,buyer.buy(user,f.ticket(),UUID.randomUUID().toString(),buyer.csrf()).statusCode());
            var adminClient=new Client(childPort);assertEquals(204,adminClient.login(adminName,password));var before=adminClient.request("GET","/actuator/metrics/pulsepass.purchase.results?tag=result:created",null,null,null,null);assertEquals(200,before.statusCode());assertEquals(1.0,json.readTree(before.body()).path("measurements").get(0).path("value").asDouble());
            long pid=first.pid();first.destroyForcibly();assertTrue(first.waitFor(15,TimeUnit.SECONDS));second=AuthenticationHttpIT.startChild(childPort);AuthenticationHttpIT.awaitHealth(second,childPort);
            var freshAdmin=new Client(childPort);assertEquals(204,freshAdmin.login(adminName,password));var after=freshAdmin.request("GET","/actuator/metrics/pulsepass.purchase.results?tag=result:created",null,null,null,null);assertEquals(200,after.statusCode());assertEquals(0.0,json.readTree(after.body()).path("measurements").get(0).path("value").asDouble());
            assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",f.activity()));System.out.printf("PHASE44 RESTART first_pid=%d first_exit=%d second_pid=%d process_counter=1_to_0 db_orders=1%n",pid,first.exitValue(),second.pid());
        } finally {if(first!=null&&first.isAlive()){first.destroyForcibly();first.waitFor(10,TimeUnit.SECONDS);}if(second!=null&&second.isAlive()){second.destroyForcibly();second.waitFor(10,TimeUnit.SECONDS);}}
    }
    @Test void agentMetricsAreIsolatedAcrossTwoJvmsAndRestart() throws Exception {
        Fixture f=fixture(3); int portA,portB;
        try(var a=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress());var b=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress())){portA=a.getLocalPort();portB=b.getLocalPort();}
        Process first=null,second=null,restarted=null;
        try {
            first=AuthenticationHttpIT.startChild(portA);second=AuthenticationHttpIT.startChild(portB);
            AuthenticationHttpIT.awaitHealth(first,portA);AuthenticationHttpIT.awaitHealth(second,portB);
            var buyerA=new Client(portA);var buyerB=new Client(portB);assertEquals(204,buyerA.login(userName,password));assertEquals(204,buyerB.login(otherName,password));
            String keyA=UUID.randomUUID().toString(),keyB=UUID.randomUUID().toString(),tokenA=buyerA.csrf(),tokenB=buyerB.csrf();
            assertEquals(201,buyerA.buy(user,f.ticket(),keyA,tokenA).statusCode());assertEquals(201,buyerA.buy(user,f.ticket(),keyA,tokenA).statusCode());
            assertEquals(201,buyerB.buy(other,f.ticket(),keyB,tokenB).statusCode());
            var adminA=new Client(portA);var adminB=new Client(portB);assertEquals(204,adminA.login(adminName,password));assertEquals(204,adminB.login(adminName,password));
            JsonNode a=agentPurchase(adminA),b=agentPurchase(adminB);
            assertEquals(1.0,a.path("data").path("created").asDouble());assertEquals(1.0,a.path("data").path("replay").asDouble());
            assertEquals(1.0,b.path("data").path("created").asDouble());assertEquals(0.0,b.path("data").path("replay").asDouble());
            long pidA=first.pid(),pidB=second.pid();first.destroyForcibly();assertTrue(first.waitFor(15,TimeUnit.SECONDS));
            restarted=AuthenticationHttpIT.startChild(portA);AuthenticationHttpIT.awaitHealth(restarted,portA);var fresh=new Client(portA);assertEquals(204,fresh.login(adminName,password));
            assertEquals(0.0,agentPurchase(fresh).path("data").path("created").asDouble());assertEquals(1.0,agentPurchase(adminB).path("data").path("created").asDouble());
            assertEquals(2,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",f.activity()));
            System.out.printf("PHASE50R JVM a_pid=%d b_pid=%d restart_pid=%d a_created=1_to_0 a_replay=1 b_created=1 b_replay=0 db_orders=2%n",pidA,pidB,restarted.pid());
        } finally {for(Process p:new Process[]{first,second,restarted})if(p!=null&&p.isAlive()){p.destroyForcibly();p.waitFor(10,TimeUnit.SECONDS);}}
    }
    private JsonNode agentPurchase(Client client)throws Exception{
        var response=client.request("POST","/api/v1/admin/agent/tools/execute","{\"tool\":\"get_purchase_metrics\",\"arguments\":{}}",client.csrf(),null,null);
        assertEquals(200,response.statusCode());return json.readTree(response.body());
    }
    @Test @org.springframework.test.annotation.DirtiesContext(methodMode=org.springframework.test.annotation.DirtiesContext.MethodMode.AFTER_METHOD)
    void agentPurchaseCountersMatchRealHttpOutcomes() throws Exception {
        Fixture f=fixture(1); long another=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,222.00,'ON_SALE')",f.activity(),UUID.randomUUID().toString());
        jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,1)",another);
        var buyer=client();var otherBuyer=client();var operator=client();
        assertEquals(204,buyer.login(userName,password));assertEquals(204,otherBuyer.login(otherName,password));assertEquals(204,operator.login(adminName,password));
        String csrf=buyer.csrf(),otherCsrf=otherBuyer.csrf(),key=UUID.randomUUID().toString();
        var baseline=agentPurchase(operator); assertEquals("current_process_since_start",baseline.path("scope").asText());
        assertEquals("micrometer:pulsepass.purchase.results",baseline.path("source").asText());assertNotNull(java.time.Instant.parse(baseline.path("observedAt").asText()));
        assertTrue(baseline.path("limitations").toString().contains("No historical window"));assertFalse(baseline.path("data").has("p95"));assertFalse(baseline.path("data").has("rate"));
        var created=buyer.buy(user,f.ticket(),key,csrf);assertEquals(201,created.statusCode());
        var after=agentPurchase(operator);verifyDelta("created",baseline,after,"created",1,201);baseline=after;
        var replay=buyer.buy(user,f.ticket(),key,csrf);assertEquals(201,replay.statusCode());assertEquals(created.body(),replay.body());
        after=agentPurchase(operator);verifyDelta("replay",baseline,after,"replay",1,201);assertEquals(baseline.path("data").path("created"),after.path("data").path("created"));baseline=after;
        var conflict=buyer.buy(user,another,key,csrf);assertEquals(409,conflict.statusCode());assertEquals("Idempotency key parameters differ",json.readTree(conflict.body()).path("error").asText());
        after=agentPurchase(operator);verifyDelta("key_conflict",baseline,after,"key_conflict",1,409);baseline=after;
        var active=buyer.buy(user,f.ticket(),UUID.randomUUID().toString(),csrf);assertEquals(409,active.statusCode());assertEquals("Active order already exists",json.readTree(active.body()).path("error").asText());
        after=agentPurchase(operator);verifyDelta("active_order",baseline,after,"active_order",1,409);baseline=after;
        var sold=otherBuyer.buy(other,f.ticket(),UUID.randomUUID().toString(),otherCsrf);assertEquals(409,sold.statusCode());assertEquals("Sold out",json.readTree(sold.body()).path("error").asText());
        after=agentPurchase(operator);verifyDelta("sold_out",baseline,after,"sold_out",1,409);
        assertEquals(1,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",f.activity()));
        assertEquals(0,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",f.ticket()));
        for(String name:List.of("unknown","recovered")) assertEquals(meters.find("pulsepass.purchase.results").tag("result",name).counter().count(),after.path("data").path(name).asDouble());
        String diag="{\"tool\":\"get_operational_diagnostics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}}";
        var result=operator.request("POST","/api/v1/admin/agent/tools/execute",diag,operator.csrf(),null,null);assertEquals(200,result.statusCode());
        var diagnosis=json.readTree(result.body()).path("data");var findings=diagnosis.path("findings");var evidence=new HashMap<String,JsonNode>();
        for(var fact:diagnosis.path("facts"))evidence.put(fact.path("executionId").asText(),fact);
        Set<String> rules=new HashSet<>(); for(var finding:findings){rules.add(finding.path("rule").asText());var fact=evidence.get(finding.path("executionId").asText());assertNotNull(fact);assertEquals(fact.path("source"),finding.path("source"));assertEquals(fact.path("observedAt"),finding.path("observedAt"));assertFalse(finding.path("value").isMissingNode());
            if(List.of("sold_out","replay").contains(finding.path("field").asText()))assertEquals(fact.path("data").path(finding.path("field").asText()),finding.path("value"));}
        assertTrue(rules.containsAll(List.of("SOLD_OUT_SINCE_START","REPLAY_SINCE_START")));
    }
    private void verifyDelta(String scenario,JsonNode before,JsonNode after,String field,int expected,int http){
        double b=before.path("data").path(field).asDouble(),a=after.path("data").path(field).asDouble();assertEquals(expected,a-b);
        System.out.printf("PHASE50R1 COUNTER scenario=%s http=%d field=%s before=%.0f after=%.0f delta=%.0f expected=%d%n",scenario,http,field,b,a,a-b,expected);
    }
    @Test void unavailableMetricsAreNotFabricated() {
        var empty=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();var health=org.mockito.Mockito.mock(org.springframework.boot.actuate.health.HealthEndpoint.class);
        org.mockito.Mockito.when(health.health()).thenReturn(org.springframework.boot.actuate.health.Health.up().build());
        var controller=new com.pulsepass.observability.DiagnosticsController(empty,health);JsonNode node=json.valueToTree(controller.summary());
        assertFalse(node.path("hikari").path("max").path("available").asBoolean());assertTrue(node.path("hikari").path("max").path("value").isNull());assertFalse(node.path("http").path("available").asBoolean());
        System.out.println("PHASE44 UNAVAILABLE hikari_max=null http_timer=absent");empty.close();
    }
    @Test void correlationFilterClearsMdc() throws Exception {
        var request=new org.springframework.mock.web.MockHttpServletRequest("GET","/");request.addHeader("X-Correlation-ID","00000000-0000-4000-8000-000000000001");var response=new org.springframework.mock.web.MockHttpServletResponse();MDC.put("correlation_id","stale");
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(CorrelationFilter.class);var appender=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();appender.start();logger.addAppender(appender);
        try{
            filter.doFilter(request,response,(req,res)->assertEquals("00000000-0000-4000-8000-000000000001",MDC.get("correlation_id")));assertNull(MDC.get("correlation_id"));assertEquals("00000000-0000-4000-8000-000000000001",response.getHeader("X-Correlation-ID"));
            var bad=new org.springframework.mock.web.MockHttpServletRequest("POST","/");bad.addHeader("X-Correlation-ID","secret-"+"x".repeat(90));bad.setContent("password=secret-test-body".getBytes(StandardCharsets.UTF_8));var out=new org.springframework.mock.web.MockHttpServletResponse();
            assertThrows(jakarta.servlet.ServletException.class,()->filter.doFilter(bad,out,(req,res)->{throw new jakarta.servlet.ServletException("secret-test-exception");}));assertNull(MDC.get("correlation_id"));
            var text=appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).collect(java.util.stream.Collectors.joining("\n"));assertTrue(text.contains("result=exception"));assertFalse(text.contains("secret-test"));assertFalse(text.contains("secret-"+"x".repeat(90)));
            System.out.println("PHASE44 CORRELATION generated_invalid=true exception_mdc_cleared=true body_logged=false");
        }finally{logger.detachAppender(appender);appender.stop();MDC.clear();}
    }
}
