package com.pulsepass;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Statement;
import java.util.UUID;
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

@SpringBootTest @AutoConfigureMockMvc
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class CurrentUserOrdersIT {
 @DynamicPropertySource static void database(DynamicPropertyRegistry r)throws Exception{PurchaseIT.database(r);}
 @Autowired JdbcTemplate jdbc;@Autowired PasswordEncoder encoder;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
 @Test void identityAndListAreBoundToCurrentSession()throws Exception {
  String name="p532"+UUID.randomUUID(),password=UUID.randomUUID().toString();long a=user(),b=user(),activity=0,ticket=0;
  try {
   jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'USER')",a,name,encoder.encode(password));
   var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('synthetic','2041-01-03','2040-01-01','2040-12-31','ON_SALE')",Statement.RETURN_GENERATED_KEYS),key);activity=key.getKey().longValue();long aid=activity;
   key=new GeneratedKeyHolder();jdbc.update(c->{var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'synthetic',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);s.setLong(1,aid);return s;},key);ticket=key.getKey().longValue();
   jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',UTC_TIMESTAMP(3))",a,activity,ticket);jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',UTC_TIMESTAMP(3))",b,activity,ticket);
   assertEquals(401,mvc.perform(get("/api/v1/orders")).andReturn().getResponse().getStatus());
   var first=mvc.perform(get("/api/v1/auth/csrf")).andReturn();var session=(MockHttpSession)first.getRequest().getSession(false);String token=json.readTree(first.getResponse().getContentAsString()).path("token").asText();var logged=mvc.perform(post("/api/v1/auth/login").session(session).header("X-CSRF-TOKEN",token).param("username",name).param("password",password)).andReturn();assertEquals(204,logged.getResponse().getStatus());session=(MockHttpSession)logged.getRequest().getSession(false);
   var me=mvc.perform(get("/api/v1/auth/me").session(session)).andReturn().getResponse();assertEquals(200,me.getStatus());assertEquals(a,json.readTree(me.getContentAsString()).path("userId").asLong());
   var list=mvc.perform(get("/api/v1/orders").session(session).param("userId",Long.toString(b))).andReturn().getResponse();assertEquals(200,list.getStatus());var rows=json.readTree(list.getContentAsString());assertEquals(1,rows.size());assertEquals(a,rows.get(0).path("userId").asLong());assertEquals(400,mvc.perform(get("/api/v1/orders").session(session).param("page","-1")).andReturn().getResponse().getStatus());
   jdbc.update("UPDATE user_credentials SET enabled=0,auth_version=auth_version+1 WHERE user_id=?",a);assertEquals(401,mvc.perform(get("/api/v1/orders").session(session)).andReturn().getResponse().getStatus());
  }finally{if(activity!=0)jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);if(ticket!=0)jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);if(activity!=0)jdbc.update("DELETE FROM activities WHERE id=?",activity);jdbc.update("DELETE FROM user_credentials WHERE user_id=?",a);jdbc.update("DELETE FROM users WHERE id IN (?,?)",a,b);}
 }
 long user(){var k=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),k);return k.getKey().longValue();}
}
