package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationHttpIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) throws Exception {PurchaseIT.database(registry);}
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext application;
    final List<Long> users=new ArrayList<>();long activity,ticket,userA,userB,admin;
    String userNameA,userNameB,adminName,password;
    boolean retain;
    long insert(String sql,Object... args){var key=new GeneratedKeyHolder();jdbc.update(c->{var p=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);return p;},key);return key.getKey().longValue();}
    long user(String username,String role){long id=insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))");users.add(id);jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,?)",id,username,encoder.encode(password),role);return id;}
    long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    @BeforeEach void setup(){
        String run=UUID.randomUUID().toString();password=UUID.randomUUID().toString()+UUID.randomUUID();userNameA="a"+run;userNameB="b"+run;adminName="z"+run;
        userA=user(userNameA,"USER");userB=user(userNameB,"USER");admin=user(adminName,"ADMIN");
        activity=insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')",run);
        ticket=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,123.45,'ON_SALE')",activity,run);jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,3,3)",ticket);
    }
    @AfterEach void cleanup(){if(retain)return;for(long u:users)jdbc.update("DELETE FROM purchase_requests WHERE user_id=?",u);jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);jdbc.update("DELETE FROM activities WHERE id=?",activity);for(long u:users){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",u);jdbc.update("DELETE FROM users WHERE id=?",u);}}
    Client client(){return new Client();}
    class Client {
        final int targetPort;
        Client(){this(port);}
        Client(int targetPort){this.targetPort=targetPort;}
        CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        HttpClient http=HttpClient.newBuilder().cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER).connectTimeout(java.time.Duration.ofSeconds(5)).build();
        HttpResponse<String> get(String path) throws Exception {return send("GET",path,null,null,null);}
        HttpResponse<String> send(String method,String path,String body,String token,String key) throws Exception {
            var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+targetPort+path)).timeout(java.time.Duration.ofSeconds(15));
            if(token!=null)b.header("X-CSRF-TOKEN",token);if(key!=null)b.header("Idempotency-Key",key);
            if(method.equals("GET"))b.GET();else {b.header("Content-Type",path.endsWith("/login")?"application/x-www-form-urlencoded":"application/json");b.POST(HttpRequest.BodyPublishers.ofString(body==null?"":body));}
            return http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        }
        String csrf() throws Exception {var r=get("/api/v1/auth/csrf");assertEquals(200,r.statusCode());return json.readTree(r.body()).get("token").asText();}
        String session(){return cookies.getCookieStore().getCookies().stream().filter(c->c.getName().equals("JSESSIONID")).findFirst().orElseThrow().getValue();}
        HttpResponse<String> login(String username,String pass,String csrf) throws Exception {return send("POST","/api/v1/auth/login","username="+URLEncoder.encode(username,StandardCharsets.UTF_8)+"&password="+URLEncoder.encode(pass,StandardCharsets.UTF_8),csrf,null);}
        HttpResponse<String> buy(long bodyUser,String key,String csrf) throws Exception {return send("POST","/api/v1/purchases","{\"userId\":"+bodyUser+",\"ticketTypeId\":"+ticket+"}",csrf,key);}
    }
    @Test void realHttpLoginPurchaseAuthorizationLogoutAndRevocation() throws Exception {
        String hash=jdbc.queryForObject("SELECT password_hash FROM user_credentials WHERE user_id=?",String.class,userA);
        assertNotEquals(password,hash);assertTrue(hash.startsWith("{bcrypt}"));assertTrue(encoder.matches(password,hash));
        var anonymous=client();assertEquals(401,anonymous.get("/api/v1/orders/1").statusCode());assertEquals(401,anonymous.get("/login").statusCode());assertEquals(200,anonymous.get("/api/v1/activities").statusCode());
        assertEquals(200,anonymous.get("/api/v1/activities/"+activity).statusCode());
        assertEquals(200,anonymous.get("/api/v1/activities/"+activity+"/ticket-types").statusCode());assertEquals(200,anonymous.get("/api/v1/ticket-types/"+ticket).statusCode());
        String token=anonymous.csrf();String anonymousSession=anonymous.session();var wrong=anonymous.login(userNameA,"incorrect",token);assertEquals(401,wrong.statusCode());assertEquals(anonymousSession,anonymous.session());assertEquals(401,anonymous.get("/api/v1/orders/1").statusCode());var missing=anonymous.login("missing-"+UUID.randomUUID(),"incorrect",anonymous.csrf());assertEquals(401,missing.statusCode());assertEquals(wrong.body(),missing.body());
        var a=client();var csrfResponse=a.get("/api/v1/auth/csrf");assertEquals(200,csrfResponse.statusCode());String pre=a.session();String cookie=csrfResponse.headers().firstValue("Set-Cookie").orElse("");assertTrue(cookie.toLowerCase(Locale.ROOT).contains("httponly"));assertTrue(cookie.toLowerCase(Locale.ROOT).contains("samesite=strict"));
        token=json.readTree(csrfResponse.body()).get("token").asText();assertEquals(204,a.login(userNameA,password,token).statusCode());String authenticated=a.session();assertNotEquals(pre,authenticated);String userToken=a.csrf();
        String key=UUID.randomUUID().toString();assertEquals(403,a.buy(userA,key,null).statusCode());var purchase=a.buy(userA,key,userToken);assertEquals(201,purchase.statusCode());long order=json.readTree(purchase.body()).get("orderId").asLong();assertEquals(purchase.body(),a.buy(userA,key,userToken).body());
        assertEquals(200,a.get("/api/v1/orders/"+order).statusCode());assertEquals(409,a.buy(userB,UUID.randomUUID().toString(),userToken).statusCode());
        var b=client();assertEquals(204,b.login(userNameB,password,b.csrf()).statusCode());String bToken=b.csrf();assertEquals(403,b.get("/api/v1/orders/"+order).statusCode());
        assertEquals(403,b.send("POST","/api/v1/orders/"+order+"/cancel","{\"userId\":"+userB+"}",bToken,null).statusCode());
        var other=b.buy(userB,key,bToken);assertEquals(201,other.statusCode());assertNotEquals(order,json.readTree(other.body()).get("orderId").asLong());
        assertEquals(2,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",activity));assertEquals(1,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",ticket));
        String activityBody="{\"name\":\"Security\",\"startsAt\":\"2030-02-01T00:00:00Z\",\"saleStartsAt\":\"2030-01-01T00:00:00Z\",\"saleEndsAt\":\"2030-01-31T00:00:00Z\",\"status\":\"DRAFT\"}";
        String ticketBody="{\"name\":\"Security\",\"price\":1.00,\"initialStock\":1,\"status\":\"ON_SALE\"}";
        assertEquals(403,a.send("POST","/api/v1/activities",activityBody,userToken,null).statusCode());assertEquals(403,a.send("POST","/api/v1/activities/"+activity+"/ticket-types",ticketBody,userToken,null).statusCode());
        assertEquals(1,scalar("SELECT COUNT(*) FROM ticket_types WHERE activity_id=?",activity));
        var z=client();assertEquals(204,z.login(adminName,password,z.csrf()).statusCode());String zToken=z.csrf();var created=z.send("POST","/api/v1/activities",activityBody,zToken,null);assertEquals(201,created.statusCode());long extra=json.readTree(created.body()).get("id").asLong();
        assertEquals(403,z.get("/api/v1/orders/"+order).statusCode());
        try {assertEquals(201,z.send("POST","/api/v1/activities/"+activity+"/ticket-types",ticketBody,zToken,null).statusCode());}finally{jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON t.id=i.ticket_type_id WHERE t.activity_id=? AND t.id<>?",activity,ticket);jdbc.update("DELETE FROM ticket_types WHERE activity_id=? AND id<>?",activity,ticket);jdbc.update("DELETE FROM activities WHERE id=?",extra);}
        assertEquals(204,a.send("POST","/api/v1/auth/logout","",userToken,null).statusCode());assertEquals(401,a.buy(userA,key,null).statusCode());
        var old=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/orders/"+order)).header("Cookie","JSESSIONID="+authenticated).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(401,old.statusCode());
        assertEquals(204,a.login(userNameA,password,a.csrf()).statusCode());userToken=a.csrf();assertEquals(purchase.body(),a.buy(userA,key,userToken).body());
        jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?",userA);assertEquals(401,a.get("/api/v1/orders/"+order).statusCode());assertEquals(401,a.login(userNameA,password,a.csrf()).statusCode());
        jdbc.update("UPDATE user_credentials SET role='USER',auth_version=auth_version+1 WHERE user_id=?",admin);assertEquals(401,z.send("POST","/api/v1/activities",activityBody,zToken,null).statusCode());assertEquals(204,z.login(adminName,password,z.csrf()).statusCode());assertEquals(403,z.send("POST","/api/v1/activities",activityBody,z.csrf(),null).statusCode());
        assertEquals(2,scalar("SELECT COUNT(*) FROM purchase_requests WHERE user_id IN (?,?) AND request_status='SUCCEEDED'",userA,userB));
        System.out.printf("PHASE42 HTTP port=%d login=204 bad=401 session_rotated=true cookie_httpOnly=true sameSite=Strict user=%d other=%d activity=%d ticket=%d order=%d stock=1 orders=2 logout_old_session=401 disabled=401 role_change=401%n",port,userA,userB,activity,ticket,order);
        retain=true;
    }
    @Test void expiredSessionIsRejected() throws Exception {
        var a=client();assertEquals(204,a.login(userNameA,password,a.csrf()).statusCode());String session=a.session();
        var server=(org.springframework.boot.web.embedded.tomcat.TomcatWebServer)application.getWebServer();
        org.apache.catalina.Session found=null;
        for(var child:server.getTomcat().getHost().findChildren()) if(child instanceof org.apache.catalina.Context context) {var candidate=context.getManager().findSession(session);if(candidate!=null)found=candidate;}
        assertNotNull(found);found.expire();assertEquals(401,a.get("/api/v1/orders/1").statusCode());
        System.out.println("PHASE42 SESSION explicit_expiry=401");
    }
    @Test void crashedProcessLosesInMemorySession() throws Exception {
        int childPort;try(var socket=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress())){childPort=socket.getLocalPort();}
        Process first=null,second=null;
        try {
            first=startChild(childPort);awaitHealth(first,childPort);var client=new Client(childPort);
            assertEquals(204,client.login(userNameA,password,client.csrf()).statusCode());String old=client.session();long firstPid=first.pid();
            first.destroyForcibly();assertTrue(first.waitFor(15,java.util.concurrent.TimeUnit.SECONDS));int firstExit=first.exitValue();
            second=startChild(childPort);awaitHealth(second,childPort);
            var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+childPort+"/api/v1/orders/1")).header("Cookie","JSESSIONID="+old).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(401,response.statusCode());assertNotEquals(firstPid,second.pid());
            System.out.printf("PHASE42 RESTART port=%d first_pid=%d first_exit=%d second_pid=%d old_session=401%n",childPort,firstPid,firstExit,second.pid());
        } finally {if(first!=null && first.isAlive()){first.destroyForcibly();first.waitFor(10,java.util.concurrent.TimeUnit.SECONDS);}if(second!=null && second.isAlive()){second.destroyForcibly();second.waitFor(10,java.util.concurrent.TimeUnit.SECONDS);}}
    }
    static Process startChild(int childPort) throws Exception {
        String javaExecutable=java.nio.file.Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
        String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        var log=java.nio.file.Files.createTempFile(java.nio.file.Path.of("target"),"phase42-child-",".log");
        var pb=new ProcessBuilder(javaExecutable,"-cp",cp,"com.pulsepass.PulsePassApplication").redirectErrorStream(true).redirectOutput(log.toFile());
        var env=pb.environment();env.put("DB_URL",System.getenv("TEST_DB_URL"));env.put("DB_USERNAME",System.getenv("TEST_DB_USERNAME"));env.put("DB_PASSWORD",System.getenv("TEST_DB_PASSWORD"));env.put("SERVER_PORT",Integer.toString(childPort));
        return pb.start();
    }
    static void awaitHealth(Process process,int childPort) throws Exception {
        var client=HttpClient.newBuilder().connectTimeout(java.time.Duration.ofMillis(500)).build();long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while(System.nanoTime()<deadline){if(!process.isAlive())throw new IllegalStateException("child exited "+process.exitValue());try{var r=client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+childPort+"/actuator/health")).timeout(java.time.Duration.ofSeconds(1)).GET().build(),HttpResponse.BodyHandlers.discarding());if(r.statusCode()==200)return;}catch(java.io.IOException ignored){}java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(150));}
        throw new java.util.concurrent.TimeoutException("child health");
    }
    @Test void rejectsForgedIdentityAndMissingOrBadCsrf() throws Exception {
        var a=client();String csrf=a.csrf();assertEquals(204,a.login(userNameA,password,csrf).statusCode());csrf=a.csrf();
        var forged=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/purchases")).header("X-User-Id",Long.toString(userB)).header("Content-Type","application/json").header("X-CSRF-TOKEN",csrf).header("Idempotency-Key",UUID.randomUUID().toString()).POST(HttpRequest.BodyPublishers.ofString("{\"userId\":"+userB+",\"ticketTypeId\":"+ticket+"}")).build();
        assertEquals(409,a.http.send(forged,HttpResponse.BodyHandlers.ofString()).statusCode());assertEquals(403,a.buy(userA,UUID.randomUUID().toString(),"invalid-token").statusCode());assertEquals(403,a.buy(userA,UUID.randomUUID().toString(),null).statusCode());
        assertEquals(3,scalar("SELECT available FROM inventories WHERE ticket_type_id=?",ticket));assertEquals(0,scalar("SELECT COUNT(*) FROM orders WHERE activity_id=?",activity));
        System.out.printf("PHASE42 FORGED activity=%d ticket=%d rejected=409 csrf=403 stock=3 orders=0%n",activity,ticket);
    }
}
