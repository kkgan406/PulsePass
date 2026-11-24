package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.pulsepass.security.JdbcAccountDetails;
import com.pulsepass.security.AccountPrincipal;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AgentReliabilityHttpIT.FaultConfig.class)
class AgentReliabilityHttpIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");
        if(!"jdbc:mysql://127.0.0.1:3308/pulsepass_test".equals(url))throw new IllegalStateException("Dedicated test database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.basic-timeout",()->"1500ms");r.add("pulsepass.agent.diagnostics-timeout",()->"1500ms");
    }
    @TestConfiguration static class FaultConfig {
        @Bean(destroyMethod="close") ReadOnlyDatabaseIT.SwitchableProxy testProxy() throws Exception {return new ReadOnlyDatabaseIT.SwitchableProxy(3308);}
        @Bean(destroyMethod="close") FaultPool faultPool(ReadOnlyDatabaseIT.SwitchableProxy proxy){
            var config=new HikariConfig();config.setJdbcUrl("jdbc:mysql://127.0.0.1:"+proxy.port()+"/pulsepass_test");config.setUsername(System.getenv("PHASE5_RO_USER"));config.setPassword(System.getenv("PHASE5_RO_PASSWORD"));
            config.setMaximumPoolSize(2);config.setMinimumIdle(0);config.setReadOnly(true);config.setConnectionTimeout(1000);config.setValidationTimeout(1000);config.setInitializationFailTimeout(-1);
            config.addDataSourceProperty("connectTimeout","1000");config.addDataSourceProperty("socketTimeout","1500");return new FaultPool(new HikariDataSource(config));
        }
        @Bean @Primary OperationalDiagnosticService faultService(DataSource business,FaultPool pool,MeterRegistry registry){return new OperationalDiagnosticService(business,pool.pool,registry);}
    }
    static class FaultPool implements AutoCloseable {final HikariDataSource pool;FaultPool(HikariDataSource pool){this.pool=pool;}public void close(){pool.close();}}
    @Autowired ReadOnlyDatabaseIT.SwitchableProxy proxy;
    @Autowired FaultPool pool;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired ToolExecutor executor;
    @Autowired DataSource business;
    @Autowired OperationalDiagnosticService diagnostics;
    @Autowired JdbcAccountDetails accounts;
    @LocalServerPort int port;
    class Client {
        final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        final HttpClient http=HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(3)).build();
        HttpResponse<String> send(String method,String path,String body,String token)throws Exception{
            var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(45));if(token!=null)b.header("X-CSRF-TOKEN",token);
            if(method.equals("GET"))b.GET();else b.header("Content-Type",path.endsWith("login")?"application/x-www-form-urlencoded":"application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            return http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        String csrf()throws Exception{return json.readTree(send("GET","/api/v1/auth/csrf","",null).body()).path("token").asText();}
        void login(String user,String pass)throws Exception{assertEquals(204,send("POST","/api/v1/auth/login","username="+URLEncoder.encode(user,StandardCharsets.UTF_8)+"&password="+URLEncoder.encode(pass,StandardCharsets.UTF_8),csrf()).statusCode());}
        HttpResponse<String> buy(long user,long ticket,String key,String csrf)throws Exception{
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/purchases")).timeout(Duration.ofSeconds(10)).header("Content-Type","application/json").header("X-CSRF-TOKEN",csrf).header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofString("{\"userId\":"+user+",\"ticketTypeId\":"+ticket+"}")).build();
            return http.send(request,HttpResponse.BodyHandlers.ofString());
        }
    }
    @Test void readonlyPathFaultPreservesHttpFactsAndRecovers()throws Exception{
        String username="r2h"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        try{
            var client=new Client();client.login(username,password);String csrf=client.csrf();String window="{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}";
            String path="/api/v1/admin/agent/tools/execute",orders="{\"tool\":\"get_order_statistics\",\"arguments\":"+window+"}",diagnostic=orders.replace("get_order_statistics","get_operational_diagnostics");
            var before=client.send("POST",path,orders,csrf);assertEquals(200,before.statusCode());assertEquals("OK",json.readTree(before.body()).path("status").asText());
            proxy.setBlocked(true);long start=System.nanoTime();var failed=client.send("POST",path,orders,csrf);long millis=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            assertEquals(200,failed.statusCode());assertEquals("UNAVAILABLE",json.readTree(failed.body()).path("status").asText());
            var diag=client.send("POST",path,diagnostic,csrf);assertEquals(200,diag.statusCode());var node=json.readTree(diag.body());assertEquals("PARTIAL",node.path("status").asText());
            assertTrue(node.path("data").path("facts").size()>=2);
            proxy.setBlocked(false);boolean recovered=false;long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(12);
            while(System.nanoTime()<deadline && !recovered){var result=client.send("POST",path,orders,csrf);recovered=result.statusCode()==200 && "OK".equals(json.readTree(result.body()).path("status").asText());if(!recovered)Thread.sleep(200);}
            assertTrue(recovered);assertEquals(0,pool.pool.getHikariPoolMXBean().getActiveConnections());
            System.out.printf("PHASE50R2 HTTP_PATH before=OK fault=UNAVAILABLE fault_ms=%d diagnostic=PARTIAL restored=OK active=0%n",millis);
        } finally {proxy.setBlocked(false);jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
    @Test void outerDeadlineKeepsFactsWhileRealPoolAcquisitionIsBlocked()throws Exception{
        String username="r2b"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        try{
            var client=new Client();client.login(username,password);String csrf=client.csrf();
            pool.pool.getHikariConfigMXBean().setConnectionTimeout(3000);
            try(var one=pool.pool.getConnection();var two=pool.pool.getConnection()){
                assertEquals(2,pool.pool.getHikariPoolMXBean().getActiveConnections());long start=System.nanoTime();
                String request="{\"tool\":\"get_operational_diagnostics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}}";
                var response=client.send("POST","/api/v1/admin/agent/tools/execute",request,csrf);long elapsed=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                assertEquals(200,response.statusCode());var result=json.readTree(response.body());assertEquals("PARTIAL",result.path("status").asText());assertEquals("TIMEOUT",result.path("errorCode").asText());
                assertTrue(result.path("data").path("facts").size()>=2);assertTrue(result.path("limitations").toString().contains("Not observed: get_order_statistics"));String snapshot=result.path("data").toString();
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);while(executor.activeWorkers()!=0 && System.nanoTime()<deadline)Thread.onSpinWait();assertEquals(0,executor.activeWorkers());
                assertEquals(snapshot,result.path("data").toString());System.out.printf("PHASE50R2 HTTP_BLOCKED response=PARTIAL error=TIMEOUT elapsed_ms=%d facts=%d worker_after=0%n",elapsed,result.path("data").path("facts").size());
            } finally {pool.pool.getHikariConfigMXBean().setConnectionTimeout(1000);}
            assertEquals(0,pool.pool.getHikariPoolMXBean().getActiveConnections());
        } finally {jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
    @Test void authorizedDiagnosticObservesRealPoolPressureAndHttpWaits()throws Exception{
        String username="r2p"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        var held=new java.util.ArrayList<java.sql.Connection>();var gate=new java.util.concurrent.CountDownLatch(1);var entered=new java.util.concurrent.CountDownLatch(1);
        try {
            var client=new Client();client.login(username,password);var principal=(AccountPrincipal)accounts.loadUserByUsername(username);
            var auth=UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities());
            AgentTool<Void> controlled=new AgentTool<>(){
                public ToolDefinition definition(){return new ToolDefinition("get_operational_diagnostics","barrier",java.util.Map.of(),Duration.ofSeconds(15),true);}
                public Void parseArguments(com.fasterxml.jackson.databind.JsonNode n){return null;}
                public ToolResult execute(Void unused,ToolContext context){entered.countDown();try{if(!gate.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new ToolDeadlineException();}return diagnostics.diagnostics(new ToolArgumentValidator.Window(Instant.now().minusSeconds(60),Instant.now()),context);}
            };
            var output=new java.util.concurrent.atomic.AtomicReference<ToolResult>();
            try(var controlledExecutor=new ToolExecutor(new ToolRegistry(java.util.List.of(controlled)),()->AgentToolConfiguration.captureAuthorization(accounts),1,1,null)){
                Thread run=new Thread(()->{SecurityContextHolder.getContext().setAuthentication(auth);try{output.set(controlledExecutor.execute("get_operational_diagnostics",json.createObjectNode(),null));}finally{SecurityContextHolder.clearContext();}});run.start();assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));
                var primary=(HikariDataSource)business;int max=primary.getMaximumPoolSize();for(int i=0;i<max;i++)held.add(primary.getConnection());
                var waiting=new java.util.concurrent.CountDownLatch(1);Thread waiter=new Thread(()->{waiting.countDown();try(var c=business.getConnection()){}catch(java.sql.SQLException ignored){}});waiter.start();assertTrue(waiting.await(1,java.util.concurrent.TimeUnit.SECONDS));
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);while(primary.getHikariPoolMXBean().getThreadsAwaitingConnection()<1 && System.nanoTime()<deadline)Thread.onSpinWait();
                assertTrue(primary.getHikariPoolMXBean().getThreadsAwaitingConnection()>=1);assertEquals(max,primary.getHikariPoolMXBean().getActiveConnections());gate.countDown();run.join(7000);assertFalse(run.isAlive());
                var result=output.get();assertNotNull(result);var data=(java.util.Map<?,?>)result.data();var facts=(java.util.List<?>)data.get("facts");var findings=(java.util.List<?>)data.get("findings");
                var fact=(ToolResult)facts.stream().filter(f->((ToolResult)f).tool().equals("get_database_pool_metrics")).findFirst().orElseThrow();
                var finding=(java.util.Map<?,?>)findings.stream().map(f->(java.util.Map<?,?>)f).filter(f->"POOL_SATURATED_WITH_WAITERS".equals(f.get("rule"))).findFirst().orElseThrow();
                assertEquals(fact.executionId(),finding.get("executionId"));assertEquals(fact.source(),finding.get("source"));assertEquals(fact.observedAt(),finding.get("observedAt"));
                var actual=(java.util.Map<?,?>)fact.data();assertEquals(java.util.List.of(actual.get("active"),actual.get("max"),actual.get("pending")),finding.get("value"));
                var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/admin/agent/tools")).timeout(Duration.ofSeconds(2)).GET().build();
                assertThrows(java.net.http.HttpTimeoutException.class,()->client.http.send(request,HttpResponse.BodyHandlers.ofString()));
                System.out.printf("PHASE50R2 POOL_PRESSURE pool=%s active=%s idle=%s max=%s pending=%s http_client_timeout_ms=2000%n",primary.getPoolName(),actual.get("active"),actual.get("idle"),actual.get("max"),actual.get("pending"));
                for(var c:held)c.close();held.clear();waiter.join(5000);assertFalse(waiter.isAlive());assertEquals(200,client.send("GET","/api/v1/admin/agent/tools","",null).statusCode());
            }
        } finally {gate.countDown();for(var c:held)try{c.close();}catch(Exception ignored){}jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
    @Test void isolatedMysqlContainerStopAndRestartFailsClosedAndRecovers()throws Exception{
        String username="r2s"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        String container="pulsepass-phase11-test-mysql-1";boolean stopped=false;
        try{
            var client=new Client();client.login(username,password);assertEquals(200,client.send("GET","/api/v1/admin/agent/tools","",null).statusCode());
            String query="{\"tool\":\"get_order_statistics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}}";
            var initial=client.send("POST","/api/v1/admin/agent/tools/execute",query,client.csrf());assertEquals("OK",json.readTree(initial.body()).path("status").asText());
            var inspect=new ProcessBuilder("docker","inspect","--format","{{.Config.Image}}",container).redirectErrorStream(true).start();String info=new String(inspect.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertTrue(inspect.waitFor(10,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,inspect.exitValue(),info);assertTrue(info.contains("mysql:8.4.7"));
            var mapping=new ProcessBuilder("docker","port",container,"3306/tcp").redirectErrorStream(true).start();String mapped=new String(mapping.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertTrue(mapping.waitFor(10,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,mapping.exitValue(),mapped);assertTrue(mapped.contains("127.0.0.1:3308"));
            var stop=new ProcessBuilder("docker","stop","-t","3",container).redirectErrorStream(true).start();stop.getInputStream().readAllBytes();assertTrue(stop.waitFor(15,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,stop.exitValue());stopped=true;
            long began=System.nanoTime();var failed=client.send("GET","/api/v1/admin/agent/tools","",null);long ms=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-began);
            System.out.printf("PHASE50R2 MYSQL_STOP_OBSERVED http=%d elapsed_ms=%d jdbc_url_present=%s password_present=%s%n",failed.statusCode(),ms,failed.body().contains("jdbc:mysql"),failed.body().contains(password));
            assertTrue(java.util.List.of(401,403,503).contains(failed.statusCode()),"unexpected status="+failed.statusCode());assertFalse(failed.body().contains("jdbc:mysql"),"JDBC URL leaked");assertFalse(failed.body().contains(password),"password leaked");
            var start=new ProcessBuilder("docker","start",container).redirectErrorStream(true).start();start.getInputStream().readAllBytes();assertTrue(start.waitFor(15,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,start.exitValue());stopped=false;
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(75);boolean healthy=false;
            while(System.nanoTime()<deadline && !healthy){var health=new ProcessBuilder("docker","inspect","--format","{{.State.Health.Status}}",container).redirectErrorStream(true).start();String state=new String(health.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();health.waitFor();healthy=state.equals("healthy");if(!healthy)Thread.sleep(500);}
            assertTrue(healthy);assertEquals(1,jdbc.queryForObject("SELECT 1",Integer.class));var fresh=new Client();fresh.login(username,password);assertEquals(200,fresh.send("GET","/api/v1/admin/agent/tools","",null).statusCode());
            var after=fresh.send("POST","/api/v1/admin/agent/tools/execute",query,fresh.csrf());assertEquals(200,after.statusCode());assertEquals("OK",json.readTree(after.body()).path("status").asText());
            System.out.printf("PHASE50R2 MYSQL_STOP container=%s port=3308 stop_exit=0 failure_http=%d failure_ms=%d start_exit=0 sql=1 same_application_recovered=true%n",container,failed.statusCode(),ms);
        } finally {
            if(stopped){var start=new ProcessBuilder("docker","start",container).redirectErrorStream(true).start();start.getInputStream().readAllBytes();start.waitFor(20,java.util.concurrent.TimeUnit.SECONDS);}
            jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);
        }
    }
    @Test void twoConcurrentDiagnosticsCompleteThroughRealHttp()throws Exception{
        String username="r2d"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        try{
            var client=new Client();client.login(username,password);String csrf=client.csrf();String body="{\"tool\":\"get_operational_diagnostics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}}";
            var callers=java.util.concurrent.Executors.newFixedThreadPool(2);var go=new java.util.concurrent.CountDownLatch(1);
            try{
                var a=callers.submit(()->{go.await();return client.send("POST","/api/v1/admin/agent/tools/execute",body,csrf);});
                var b=callers.submit(()->{go.await();return client.send("POST","/api/v1/admin/agent/tools/execute",body,csrf);});go.countDown();
                for(var f:java.util.List.of(a,b)){var response=f.get(6,java.util.concurrent.TimeUnit.SECONDS);assertEquals(200,response.statusCode());assertTrue(java.util.List.of("OK","PARTIAL").contains(json.readTree(response.body()).path("status").asText()));}
                System.out.println("PHASE50R2 CONCURRENT_DIAGNOSTICS count=2 http=200 completed=true");
            }finally{go.countDown();callers.shutdownNow();}
        }finally{jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
    @Test void fortyConcurrentReadonlyCallsPreserveSevenTableRows()throws Exception{
        String username="r2i"+UUID.randomUUID(),password=UUID.randomUUID().toString();var key=new GeneratedKeyHolder();
        jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        try{
            var clients=new java.util.ArrayList<Client>();var tokens=new java.util.ArrayList<String>();
            for(int i=0;i<8;i++){var client=new Client();client.login(username,password);clients.add(client);tokens.add(client.csrf());}
            String before=tableHash();var start=new java.util.concurrent.CountDownLatch(1);var callers=java.util.concurrent.Executors.newFixedThreadPool(8);
            var status=new java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicInteger>();
            String window="{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}";
            String[] tools={"get_system_health","get_purchase_metrics","get_database_pool_metrics","get_order_statistics","get_operational_diagnostics"};
            try{
                var futures=new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for(int i=0;i<8;i++){final int index=i;futures.add(callers.submit(()->{start.await();for(String tool:tools){String arguments=tool.equals("get_order_statistics")||tool.equals("get_operational_diagnostics")?window:"{}";
                    var response=clients.get(index).send("POST","/api/v1/admin/agent/tools/execute","{\"tool\":\""+tool+"\",\"arguments\":"+arguments+"}",tokens.get(index));
                    assertTrue(java.util.List.of(200,429,504).contains(response.statusCode()));String result=json.readTree(response.body()).path("status").asText("missing");status.computeIfAbsent(response.statusCode()+":"+result,k->new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();}return null;}));}
                start.countDown();for(var future:futures)future.get(30,java.util.concurrent.TimeUnit.SECONDS);
            }finally{start.countDown();callers.shutdownNow();callers.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);while((executor.activeWorkers()!=0 || executor.queuedTasks()!=0 || pool.pool.getHikariPoolMXBean().getActiveConnections()!=0) && System.nanoTime()<deadline)Thread.onSpinWait();
            assertEquals(0,executor.activeWorkers());assertEquals(0,executor.queuedTasks());assertEquals(0,pool.pool.getHikariPoolMXBean().getActiveConnections());
            assertEquals(40,status.values().stream().mapToInt(java.util.concurrent.atomic.AtomicInteger::get).sum());String after=tableHash();assertEquals(before,after);
            try(var c=pool.pool.getConnection();var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(),CURRENT_USER(),CURRENT_ROLE()")){assertTrue(r.next());assertEquals("pulsepass_test",r.getString(1));assertTrue(r.getString(2).startsWith("pulsepass_p5_ro@"));assertEquals("NONE",r.getString(3));}
            try(var c=pool.pool.getConnection();var s=c.createStatement();var rows=s.executeQuery("SHOW GRANTS FOR CURRENT_USER")){var grants=new java.util.ArrayList<String>();while(rows.next())grants.add(rows.getString(1));assertEquals(2,grants.size());assertTrue(grants.stream().anyMatch(g->g.contains("GRANT SELECT ON `pulsepass_test`.`orders`")));assertTrue(grants.stream().anyMatch(g->g.contains("GRANT USAGE ON *.*")));}
            System.out.printf("PHASE50R2 INVARIANTS clients=8 each=5 requests=40 before=%s after=%s statuses=%s workers=0 queue=0%n",before,after,status);
        }finally{jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
    private String tableHash()throws Exception{
        var digest=java.security.MessageDigest.getInstance("SHA-256");String[][] tables={{"orders","id"},{"inventories","id"},{"purchase_requests","user_id,request_id"},{"users","id"},{"user_credentials","user_id"},{"activities","id"},{"ticket_types","id"}};
        try(var c=java.sql.DriverManager.getConnection(System.getenv("TEST_DB_URL"),System.getenv("TEST_DB_USERNAME"),System.getenv("TEST_DB_PASSWORD"))){c.setReadOnly(true);
            for(var table:tables){digest.update(table[0].getBytes(StandardCharsets.UTF_8));try(var s=c.createStatement();var rows=s.executeQuery("SELECT * FROM "+table[0]+" ORDER BY "+table[1])){
                int columns=rows.getMetaData().getColumnCount();while(rows.next())for(int i=1;i<=columns;i++){String value=rows.getString(i);if(value==null){digest.update((byte)0);}else{byte[] bytes=value.getBytes(StandardCharsets.UTF_8);digest.update((byte)1);digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);}}
            }}
        }return java.util.HexFormat.of().formatHex(digest.digest());
    }
    @Test void purchaseAndReplayRemainCorrectWhileDiagnosticsAreOverloaded()throws Exception{
        String pass=UUID.randomUUID().toString(),adminName="r2o"+UUID.randomUUID(),buyerName="r2u"+UUID.randomUUID();
        var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long buyer=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN'),(?,?,?,'USER')",admin,adminName,encoder.encode(pass),buyer,buyerName,encoder.encode(pass));
        key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('r2',DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY),'ON_SALE')",Statement.RETURN_GENERATED_KEYS),key);long activity=key.getKey().longValue();
        key=new GeneratedKeyHolder();jdbc.update(c->{var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'r2',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);s.setLong(1,activity);return s;},key);long ticket=key.getKey().longValue();jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,1)",ticket);
        var callers=java.util.concurrent.Executors.newFixedThreadPool(10);var gate=new java.util.concurrent.CountDownLatch(1);
        try{
            var operator=new Client();operator.login(adminName,pass);String token=operator.csrf();var user=new Client();user.login(buyerName,pass);String userToken=user.csrf(),purchaseKey=UUID.randomUUID().toString();
            pool.pool.getHikariConfigMXBean().setConnectionTimeout(3000);
            try(var held1=pool.pool.getConnection();var held2=pool.pool.getConnection()){
                String body="{\"tool\":\"get_operational_diagnostics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}}";
                var futures=new java.util.ArrayList<java.util.concurrent.Future<HttpResponse<String>>>();for(int i=0;i<10;i++)futures.add(callers.submit(()->{gate.await();return operator.send("POST","/api/v1/admin/agent/tools/execute",body,token);}));gate.countDown();
                long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);while((executor.activeWorkers()<2 || executor.queuedTasks()<1) && System.nanoTime()<deadline)Thread.onSpinWait();
                assertEquals(2,executor.activeWorkers());assertTrue(executor.queuedTasks()>=1);int queued=executor.queuedTasks();
                var first=user.buy(buyer,ticket,purchaseKey,userToken);var replay=user.buy(buyer,ticket,purchaseKey,userToken);
                assertEquals(201,first.statusCode());assertEquals(201,replay.statusCode());assertEquals(first.body(),replay.body());
                assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",Integer.class,activity));assertEquals(0,jdbc.queryForObject("SELECT available FROM inventories WHERE ticket_type_id=?",Integer.class,ticket));
                for(var f:futures)assertTrue(java.util.List.of(200,429,504).contains(f.get(10,java.util.concurrent.TimeUnit.SECONDS).statusCode()));
                System.out.printf("PHASE50R2 TRADE_OVERLOAD workers=2 queued=%d created=1 replay=1 inventory=0 orders=1%n",queued);
            }finally{pool.pool.getHikariConfigMXBean().setConnectionTimeout(1000);}
            long recovery=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);while((executor.activeWorkers()!=0||executor.queuedTasks()!=0)&&System.nanoTime()<recovery)Thread.onSpinWait();assertEquals(0,executor.activeWorkers());assertEquals(0,executor.queuedTasks());
            var after=operator.send("POST","/api/v1/admin/agent/tools/execute","{\"tool\":\"get_purchase_metrics\",\"arguments\":{}}",token);assertEquals(200,after.statusCode());assertEquals("OK",json.readTree(after.body()).path("status").asText());
            assertEquals(201,user.buy(buyer,ticket,purchaseKey,userToken).statusCode());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=?",Integer.class,activity));
        }finally{
            gate.countDown();callers.shutdownNow();callers.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);
            jdbc.update("DELETE FROM purchase_requests WHERE user_id=?",buyer);jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);jdbc.update("DELETE FROM activities WHERE id=?",activity);
            for(long id:new long[]{admin,buyer}){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",id);jdbc.update("DELETE FROM users WHERE id=?",id);}
        }
    }
    @Test void realHttpSensitiveSentinelsAreAbsentFromCapturedLogsAndResponse()throws Exception{
        String username="r2l"+UUID.randomUUID(),password="test-password-"+UUID.randomUUID(),authorization="test-authorization-"+UUID.randomUUID(),parameter="test-param-"+UUID.randomUUID(),jdbcSentinel="jdbc:mysql://test-secret-"+UUID.randomUUID();
        var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long admin=key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,username,encoder.encode(password));
        var root=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var captured=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();captured.start();root.addAppender(captured);
        try{
            var client=new Client();client.login(username,password);String csrf=client.csrf();String cookie=client.cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("JSESSIONID")).findFirst().orElseThrow().getValue();
            String body="{\"tool\":\"get_system_health\",\"arguments\":{\"sql\":\""+parameter+jdbcSentinel+"\"}}";
            var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/admin/agent/tools/execute")).timeout(Duration.ofSeconds(5)).header("Content-Type","application/json").header("X-CSRF-TOKEN",csrf).header("Authorization","Bearer "+authorization).POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response=client.http.send(request,HttpResponse.BodyHandlers.ofString());assertEquals(400,response.statusCode());
            String logs=captured.list.stream().map(e->e.getFormattedMessage()+(e.getThrowableProxy()==null?"":ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(e.getThrowableProxy()))).collect(java.util.stream.Collectors.joining("\n"));assertTrue(logs.contains("event=agent_tool"));
            for(String sentinel:java.util.List.of(password,authorization,parameter,jdbcSentinel,csrf,cookie)){assertFalse(logs.contains(sentinel));assertFalse(response.body().contains(sentinel));}
            System.out.println("PHASE50R2 REDACTION password cookie csrf authorization parameter jdbc_sentinel log_hits=0 response_hits=0");
        }finally{root.detachAppender(captured);captured.stop();jdbc.update("DELETE FROM user_credentials WHERE user_id=?",admin);jdbc.update("DELETE FROM users WHERE id=?",admin);}
    }
}
