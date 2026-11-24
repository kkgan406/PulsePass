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
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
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
            var anonymous = new Client(); assertEquals(401, anonymous.send("GET", path, "", null).statusCode());
            var normal = new Client(); normal.login(userName, pass); assertEquals(403, normal.send("GET", path, "", null).statusCode());
            var client = new Client(); client.login(adminName, pass); String csrf = client.csrf();
            assertEquals(5, json.readTree(client.send("GET", path, "", null).body()).size());
            var snapshot = List.of(jdbc.queryForList("SELECT * FROM orders ORDER BY id"), jdbc.queryForList("SELECT * FROM inventories ORDER BY id"),
                    jdbc.queryForList("SELECT * FROM purchase_requests ORDER BY user_id,request_id"), jdbc.queryForList("SELECT * FROM user_credentials ORDER BY user_id"),
                    jdbc.queryForList("SELECT * FROM users ORDER BY id"));
            String health = "{\"tool\":\"get_system_health\",\"arguments\":{}}";
            assertEquals(403, client.send("POST", execute, health, null).statusCode());
            var h = client.send("POST", execute, health, csrf); assertEquals(200, h.statusCode());
            assertEquals("UP", json.readTree(h.body()).path("data").path("mysql").asText());
            var purchase = client.send("POST", execute, "{\"tool\":\"get_purchase_metrics\",\"arguments\":{}}", csrf);
            assertEquals(200, purchase.statusCode()); assertEquals("current_process_since_start", json.readTree(purchase.body()).path("scope").asText());
            var pool = client.send("POST", execute, "{\"tool\":\"get_database_pool_metrics\",\"arguments\":{}}", csrf);
            assertEquals(200, pool.statusCode()); assertTrue(json.readTree(pool.body()).path("data").path("max").isNumber());
            assertEquals(400, client.send("POST", execute, "{\"tool\":\"get_system_health\",\"arguments\":{\"sql\":\"DROP\"}}", csrf).statusCode());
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
            assertEquals(401, client.send("GET", path, "", null).statusCode());
            jdbc.update("UPDATE user_credentials SET role='ADMIN',auth_version=auth_version+1 WHERE user_id=?", admin);
            client.login(adminName, pass);
            jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?", admin);
            assertEquals(401, client.send("GET", path, "", null).statusCode());
            System.out.println("PHASE50 HTTP anonymous=401 user=403 admin=200 csrf=403 health=UP readonly_orders=OK invalid=400 oversized=413 downgraded=401");
        } finally {
            for (long id : List.of(admin, user)) { jdbc.update("DELETE FROM user_credentials WHERE user_id=?", id); jdbc.update("DELETE FROM users WHERE id=?", id); }
        }
    }
}
