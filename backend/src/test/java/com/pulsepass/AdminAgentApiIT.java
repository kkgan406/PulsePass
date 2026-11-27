package com.pulsepass;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AdminAgentApiIT {
 static HttpServer stub;static final AtomicInteger hits=new AtomicInteger();static volatile boolean wrong,leak;static volatile Runnable revoke;
 static final ObjectMapper MAPPER=new ObjectMapper();
 @DynamicPropertySource static void config(DynamicPropertyRegistry r)throws Exception {
  PurchaseIT.database(r);r.add("pulsepass.agent.readonly.url",()->System.getenv("TEST_DB_URL"));r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
  stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  stub.createContext("/",e->{try {
   int n=hits.getAndIncrement()%3;Map<String,Object> message;
   if(n==0) {String args="{\"from\":\"2040-01-01T16:00:00Z\",\"to\":\"2040-01-01T17:00:00Z\"}";message=new java.util.HashMap<>();message.put("role","assistant");message.put("content",null);message.put("tool_calls",java.util.List.of(Map.of("id","c1","type","function","function",Map.of("name","get_order_statistics","arguments",args))));}
   else {String text=n==1?"Ready.":MAPPER.writeValueAsString(Map.of("summary",leak?"unit-model-key-example":"Synthetic current status counts.","findings",java.util.List.of(Map.of("evidenceId","E01","field","currentStatusCounts.CONFIRMED","operator","EQ","value",wrong?1:0)),"hypotheses",java.util.List.of(),"recommendations",java.util.List.of(),"limitations",java.util.List.of()));message=Map.of("role","assistant","content",text);}
   if(n==1 && revoke!=null){revoke.run();revoke=null;}
   byte[] b=MAPPER.writeValueAsBytes(Map.of("model","stub","choices",java.util.List.of(Map.of("finish_reason",n==0?"tool_calls":"stop","message",message)),"usage",Map.of("prompt_tokens",10,"completion_tokens",5,"total_tokens",15)));e.sendResponseHeaders(200,b.length);e.getResponseBody().write(b);
  }finally{e.close();}});stub.start();
  r.add("pulsepass.agent.api.enabled",()->true);r.add("pulsepass.agent.api.mode",()->"LOCAL_DEMO");r.add("pulsepass.llm.enabled",()->true);r.add("pulsepass.llm.base-url",()->"http://127.0.0.1:"+stub.getAddress().getPort());r.add("pulsepass.llm.model",()->"stub");r.add("pulsepass.llm.api-key",()->"unit-model-key-example");
 }
 @AfterAll static void close(){if(stub!=null)stub.stop(0);}
 @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired PasswordEncoder encoder;@Autowired ObjectMapper json;
 record Login(MockHttpSession session,String token) { }
 Login login(String name,String password)throws Exception {
  var first=mvc.perform(get("/api/v1/auth/csrf")).andReturn();var session=(MockHttpSession)first.getRequest().getSession(false);String csrf=json.readTree(first.getResponse().getContentAsString()).path("token").asText();
  var result=mvc.perform(post("/api/v1/auth/login").session(session).param("username",name).param("password",password).header("X-CSRF-TOKEN",csrf)).andReturn();assertEquals(204,result.getResponse().getStatus());session=(MockHttpSession)result.getRequest().getSession(false);
  var next=mvc.perform(get("/api/v1/auth/csrf").session(session)).andReturn();return new Login((MockHttpSession)next.getRequest().getSession(false),json.readTree(next.getResponse().getContentAsString()).path("token").asText());
 }
 int query(Login login,String body,String token)throws Exception {var b=post("/api/admin/agent/query").session(login.session()).contentType("application/json").content(body);if(token!=null)b.header("X-CSRF-TOKEN",token);return mvc.perform(b).andReturn().getResponse().getStatus();}
 @Test void authenticatedHttpGroundingAndSecurity()throws Exception {
  String password=UUID.randomUUID().toString(),name="p531"+UUID.randomUUID(),userName="p531u"+UUID.randomUUID();long admin=user(name,password,"ADMIN"),user=user(userName,password,"USER");
  try {
   long count=jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,LocalDateTime.parse("2040-01-01T16:00:00"),LocalDateTime.parse("2040-01-01T17:00:00"));assertEquals(0,count);
   Login a=login(name,password),u=login(userName,password);String question="{\"question\":\"Inspect the synthetic test window.\"}";
   var anon=mvc.perform(get("/api/v1/auth/csrf")).andReturn();var anonSession=(MockHttpSession)anon.getRequest().getSession(false);String anonToken=json.readTree(anon.getResponse().getContentAsString()).path("token").asText();assertEquals(401,mvc.perform(post("/api/admin/agent/query").session(anonSession).header("X-CSRF-TOKEN",anonToken).header("X-Role","ADMIN").contentType("application/json").content(question)).andReturn().getResponse().getStatus());
   assertEquals(403,query(u,question,u.token()));assertEquals(403,query(a,question,null));assertEquals(403,query(a,question,"bad"));
   for(String bad:java.util.List.of("{}","{\"question\":\"  \"}","{\"question\":12}","{\"question\":\"x\",\"role\":\"ADMIN\"}","{\"question\":\"x\",\"history\":[]}","{\"question\":\""+"x".repeat(2001)+"\"}"))assertEquals(400,query(a,bad,a.token()));
   assertEquals(0,hits.get());wrong=false;var response=mvc.perform(post("/api/admin/agent/query").session(a.session()).header("X-CSRF-TOKEN",a.token()).contentType("application/json").content(question)).andReturn().getResponse();assertEquals(200,response.getStatus());var body=json.readTree(response.getContentAsString());assertEquals("COMPLETE",body.path("stopReason").asText());assertEquals("E01",body.path("evidence").get(0).path("evidenceId").asText());assertEquals("OK",body.path("evidence").get(0).path("status").asText());assertEquals(1,body.path("verifiedFindings").size());assertEquals(0,body.path("rejectedFindingCount").asInt());assertEquals(3,body.path("modelCalls").asInt());assertEquals(1,body.path("toolCalls").asInt());assertEquals(45,body.path("usage").path("totalTokens").asLong());assertFalse(body.path("summaryVerified").asBoolean());assertFalse(response.getContentAsString().contains("synthetic\"key"));
   wrong=true;var bad=mvc.perform(post("/api/admin/agent/query").session(a.session()).header("X-CSRF-TOKEN",a.token()).contentType("application/json").content(question)).andReturn().getResponse();assertEquals(200,bad.getStatus());var invalid=json.readTree(bad.getContentAsString());assertEquals(0,invalid.path("verifiedFindings").size());assertEquals(1,invalid.path("rejectedFindingCount").asInt());assertEquals(6,hits.get());
   leak=true;wrong=false;var leaked=mvc.perform(post("/api/admin/agent/query").session(a.session()).header("X-CSRF-TOKEN",a.token()).contentType("application/json").content(question)).andReturn().getResponse();assertEquals(500,leaked.getStatus());assertFalse(leaked.getContentAsString().contains("unit-model-key-example"));leak=false;
   revoke=()->jdbc.update("UPDATE user_credentials SET role='USER',auth_version=auth_version+1 WHERE user_id=?",admin);var revoked=mvc.perform(post("/api/admin/agent/query").session(a.session()).header("X-CSRF-TOKEN",a.token()).contentType("application/json").content(question)).andReturn().getResponse();assertEquals(403,revoked.getStatus());assertFalse(revoked.getContentAsString().contains("evidence"));assertEquals(11,hits.get());assertEquals(401,query(a,question,a.token()));
  }finally{for(long id:new long[]{admin,user}){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",id);jdbc.update("DELETE FROM users WHERE id=?",id);}}
 }
 long user(String name,String password,String role){var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),key);long id=key.getKey().longValue();jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,?)",id,name,encoder.encode(password),role);return id;}
}
