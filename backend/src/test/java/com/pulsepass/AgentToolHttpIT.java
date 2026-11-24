package com.pulsepass;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentToolHttpIT {
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) throws Exception {
        PurchaseIT.database(r);
        r.add("pulsepass.agent.readonly.url", () -> System.getenv("TEST_DB_URL"));
        r.add("pulsepass.agent.readonly.username", () -> System.getenv("PHASE5_RO_USER"));
        r.add("pulsepass.agent.readonly.password", () -> System.getenv("PHASE5_RO_PASSWORD"));
        r.add("pulsepass.agent.max-request-bytes", () -> 1024);
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired io.micrometer.core.instrument.MeterRegistry meters;
    class Client {
        HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("X-Role", "ADMIN");
            if (token != null) b.header("X-CSRF-TOKEN", token);
            if (method.equals("GET")) b.GET(); else b.header("Content-Type", path.endsWith("login") ? "application/x-www-form-urlencoded" : "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
        String csrf() throws Exception { return json.readTree(send("GET", "/api/v1/auth/csrf", "", null).body()).get("token").asText(); }
        void login(String name, String password) throws Exception {
            assertEquals(204, send("POST", "/api/v1/auth/login", "username=" + URLEncoder.encode(name, StandardCharsets.UTF_8) + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8), csrf()).statusCode());
        }
        HttpResponse<String> sendChunked(String path, String body, String token) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/json")
                    .header("X-CSRF-TOKEN", token).POST(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)))).build();
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
    long user(String username, String password, String role) {
        var key = new GeneratedKeyHolder();
        jdbc.update(c -> c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))", Statement.RETURN_GENERATED_KEYS), key);
        long id = key.getKey().longValue();
        jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,?)", id, username, encoder.encode(password), role);
        return id;
    }
    @Test void realHttpAuthorizationAndReadonlyObservations() throws Exception {
        String pass = UUID.randomUUID().toString(), adminName = "p5a" + UUID.randomUUID(), userName = "p5u" + UUID.randomUUID();
        long admin = user(adminName, pass, "ADMIN"), user = user(userName, pass, "USER");
        String path = "/api/v1/admin/agent/tools", execute = path + "/execute";
        try {
            String health = "{\"tool\":\"get_system_health\",\"arguments\":{}}";
            double beforeDenied = meters.find("pulsepass.agent.tool.executions").counters().stream().mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
            var anonymous = new Client(); assertEquals(401, anonymous.send("GET", path, "", null).statusCode());
            assertEquals(401, anonymous.send("POST", execute, health, anonymous.csrf()).statusCode());
            var normal = new Client(); normal.login(userName, pass); assertEquals(403, normal.send("GET", path, "", null).statusCode());
            assertEquals(403, normal.send("POST", execute, health, normal.csrf()).statusCode());
            assertEquals(beforeDenied, meters.find("pulsepass.agent.tool.executions").counters().stream().mapToDouble(io.micrometer.core.instrument.Counter::count).sum());
            var client = new Client(); client.login(adminName, pass); String csrf = client.csrf();
            assertEquals(5, json.readTree(client.send("GET", path, "", null).body()).size());
            var snapshot = List.of(jdbc.queryForList("SELECT * FROM orders ORDER BY id"), jdbc.queryForList("SELECT * FROM inventories ORDER BY id"),
                    jdbc.queryForList("SELECT * FROM purchase_requests ORDER BY user_id,request_id"), jdbc.queryForList("SELECT * FROM user_credentials ORDER BY user_id"),
                    jdbc.queryForList("SELECT * FROM users ORDER BY id"));
            assertEquals(403, client.send("POST", execute, health, null).statusCode());
            assertEquals(403, client.send("POST", execute, health, "invalid-csrf").statusCode());
            var h = client.send("POST", execute, health, csrf); assertEquals(200, h.statusCode());
            assertTrue(h.body().getBytes(StandardCharsets.UTF_8).length<=16384);
            assertEquals("UP", json.readTree(h.body()).path("data").path("mysql").asText());
            assertEquals(200, client.send("POST",execute,health+" ".repeat(1024-health.length()),csrf).statusCode());
            var purchase = client.send("POST", execute, "{\"tool\":\"get_purchase_metrics\",\"arguments\":{}}", csrf);
            assertEquals(200, purchase.statusCode()); assertEquals("current_process_since_start", json.readTree(purchase.body()).path("scope").asText());
            var pool = client.send("POST", execute, "{\"tool\":\"get_database_pool_metrics\",\"arguments\":{}}", csrf);
            assertEquals(200, pool.statusCode()); assertTrue(json.readTree(pool.body()).path("data").path("max").isNumber());
            assertEquals(400, client.send("POST", execute, "{\"tool\":\"get_system_health\",\"arguments\":{\"sql\":\"DROP\"}}", csrf).statusCode());
            for(String key:List.of("window","duration","last30Minutes","from","to"))
                assertEquals(400,client.send("POST",execute,"{\"tool\":\"get_purchase_metrics\",\"arguments\":{\""+key+"\":\"30m\"}}",csrf).statusCode());
            assertEquals(400,client.send("POST",execute,"{\"tool\":\"get_order_statistics\",\"arguments\":{\"from\":\"2026-01-01T00:00:00Z' OR 1=1 --\",\"to\":\"2026-01-01T01:00:00Z\"}}",csrf).statusCode());
            for(String invalid:List.of("null","[]","{\"from\":1,\"to\":\"2026-01-01T01:00:00Z\"}","{}","{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\"}"))
                assertEquals(400,client.send("POST",execute,"{\"tool\":\"get_order_statistics\",\"arguments\":"+invalid+"}",csrf).statusCode());
            for (String key : List.of("shell", "url", "class", "method", "nested"))
                assertEquals(400, client.send("POST", execute, "{\"tool\":\"get_system_health\",\"arguments\":{\"" + key + "\":\"sentinel\"}}", csrf).statusCode());
            assertEquals(400, client.send("POST", execute, "{\"tool\":\"get_system_health\",\"tool\":\"get_system_health\",\"arguments\":{}}", csrf).statusCode());
            assertEquals(400, client.send("POST", execute, "{invalid", csrf).statusCode());
            assertEquals(404, client.send("POST", execute, "{\"tool\":\"unknown\",\"arguments\":{}}", csrf).statusCode());
            assertEquals(413, client.send("POST", execute, "x".repeat(1025), csrf).statusCode());
            assertEquals(413, client.sendChunked(execute, "x".repeat(1025), csrf).statusCode());
            assertEquals(413, client.send("POST", execute, "x".repeat(8193), csrf).statusCode());
            var before = jdbc.queryForList("SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot,created_at FROM orders ORDER BY id");
            Instant from = Instant.now().minusSeconds(3600), to = Instant.now().plusSeconds(3600);
            String body = "{\"tool\":\"get_order_statistics\",\"arguments\":{\"from\":\"" + from + "\",\"to\":\"" + to + "\"}}";
            var stats = client.send("POST", execute, body, csrf); assertEquals(200, stats.statusCode());
            assertEquals("OK", json.readTree(stats.body()).path("status").asText());
            var diagnostics = client.send("POST", execute, body.replace("get_order_statistics", "get_operational_diagnostics"), csrf);
            assertEquals(200, diagnostics.statusCode()); assertEquals(4, json.readTree(diagnostics.body()).path("data").path("facts").size());
            long expected = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<? AND status='CONFIRMED'", Long.class, java.time.LocalDateTime.ofInstant(from, java.time.ZoneOffset.UTC), java.time.LocalDateTime.ofInstant(to, java.time.ZoneOffset.UTC));
            assertEquals(expected, json.readTree(stats.body()).path("data").path("currentStatusCounts").path("CONFIRMED").asLong());
            assertEquals(before, jdbc.queryForList("SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot,created_at FROM orders ORDER BY id"));
            assertEquals(snapshot, List.of(jdbc.queryForList("SELECT * FROM orders ORDER BY id"), jdbc.queryForList("SELECT * FROM inventories ORDER BY id"),
                    jdbc.queryForList("SELECT * FROM purchase_requests ORDER BY user_id,request_id"), jdbc.queryForList("SELECT * FROM user_credentials ORDER BY user_id"),
                    jdbc.queryForList("SELECT * FROM users ORDER BY id")));
            jdbc.update("UPDATE user_credentials SET role='USER',auth_version=auth_version+1 WHERE user_id=?", admin);
            assertEquals(401, client.send("POST", execute, health, csrf).statusCode());
            jdbc.update("UPDATE user_credentials SET role='ADMIN',auth_version=auth_version+1 WHERE user_id=?", admin);
            client.login(adminName, pass);
            String csrfAfterLogin = client.csrf();
            jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?", admin);
            assertEquals(401, client.send("POST", execute, health, csrfAfterLogin).statusCode());
            System.out.println("PHASE50 HTTP anonymous=401 user=403 admin=200 csrf=403 health=UP readonly_orders=OK invalid=400 oversized=413 downgraded=401");
        } finally {
            for (long id : List.of(admin, user)) { jdbc.update("DELETE FROM user_credentials WHERE user_id=?", id); jdbc.update("DELETE FROM users WHERE id=?", id); }
        }
    }
    @Test void ordersUseUtcHalfOpenWindowAndCurrentStatuses() throws Exception {
        String pass=UUID.randomUUID().toString(),name="r1a"+UUID.randomUUID();long admin=user(name,pass,"ADMIN");
        var users=new java.util.ArrayList<Long>();long activity=0,ticket=0;
        try {
            var keys=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('r1', '2041-01-03', '2040-01-01', '2040-12-31', 'ON_SALE')",Statement.RETURN_GENERATED_KEYS),keys);activity=keys.getKey().longValue();
            keys=new GeneratedKeyHolder();long a=activity;jdbc.update(c->{var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'r1',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);s.setLong(1,a);return s;},keys);ticket=keys.getKey().longValue();
            jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,5,4)",ticket);
            java.time.LocalDateTime start=java.time.LocalDateTime.parse("2040-01-01T12:00:00"),end=start.plusSeconds(1);
            var times=List.of(start.minusNanos(1_000_000),start,start.plusNanos(500_000_000),end.minusNanos(1_000_000),end);
            long changeId=0;
            for(int i=0;i<times.size();i++){
                long u=user("r1u"+UUID.randomUUID(),pass,"USER");users.add(u);var key=new GeneratedKeyHolder();long t=ticket;int j=i;
                jdbc.update(c->{var s=c.prepareStatement("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,?,?)",Statement.RETURN_GENERATED_KEYS);s.setLong(1,u);s.setLong(2,a);s.setLong(3,t);s.setString(4,j==2?"CANCELLED":"CONFIRMED");s.setObject(5,times.get(j));return s;},key);
                if(i==3)changeId=key.getKey().longValue();
            }
            var client=new Client();client.login(name,pass);String csrf=client.csrf(),path="/api/v1/admin/agent/tools/execute";
            String args="{\"from\":\"2040-01-01T12:00:00Z\",\"to\":\"2040-01-01T12:00:01Z\"}";
            String body="{\"tool\":\"get_order_statistics\",\"arguments\":"+args+"}";
            var first=client.send("POST",path,body,csrf);assertEquals(200,first.statusCode());var data=json.readTree(first.body()).path("data").path("currentStatusCounts");
            for(String status:List.of("CONFIRMED","CANCELLED"))assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<? AND status=?",Long.class,start,end,status),data.path(status).asLong());
            assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start,end),data.path("CONFIRMED").asLong()+data.path("CANCELLED").asLong());
            assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND created_at>=? AND created_at<?",Long.class,activity,start,end));
            long cancelUser=users.get(3);String cancelName=jdbc.queryForObject("SELECT username FROM user_credentials WHERE user_id=?",String.class,cancelUser);
            var owner=new Client();owner.login(cancelName,pass);
            assertEquals(200,owner.send("POST","/api/v1/orders/"+changeId+"/cancel","{\"userId\":"+cancelUser+"}",owner.csrf()).statusCode());
            var second=json.readTree(client.send("POST",path,body,csrf).body()).path("data").path("currentStatusCounts");
            assertEquals(data.path("CONFIRMED").asLong()-1,second.path("CONFIRMED").asLong());assertEquals(data.path("CANCELLED").asLong()+1,second.path("CANCELLED").asLong());
            String empty=body.replace("2040-01-01T12:00:00Z","2040-01-01T12:00:02Z").replace("2040-01-01T12:00:01Z","2040-01-01T12:00:03Z");
            var emptyResult=json.readTree(client.send("POST",path,empty,csrf).body());assertEquals("OK",emptyResult.path("status").asText());
            assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,start.plusSeconds(2),start.plusSeconds(3)),emptyResult.path("data").path("currentStatusCounts").path("CONFIRMED").asLong()+emptyResult.path("data").path("currentStatusCounts").path("CANCELLED").asLong());
            String exact=body.replace("2040-01-01T12:00:01Z","2040-01-02T12:00:00Z");assertEquals(200,client.send("POST",path,exact,csrf).statusCode());
            String longer=body.replace("2040-01-01T12:00:01Z","2040-01-02T12:00:00.001Z");assertEquals(400,client.send("POST",path,longer,csrf).statusCode());
            System.out.printf("PHASE50R1 ORDER confirmed=%d cancelled=%d fixture_inside=3 left_inclusive=true right_exclusive=true current_status_changed=true%n",data.path("CONFIRMED").asLong(),data.path("CANCELLED").asLong());
        } finally {
            if(activity!=0)jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);
            if(ticket!=0)jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);
            if(ticket!=0)jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);
            if(activity!=0)jdbc.update("DELETE FROM activities WHERE id=?",activity);
            users.add(admin);for(long u:users){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",u);jdbc.update("DELETE FROM users WHERE id=?",u);}
        }
    }
}
