package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.common.ApiException;
import com.pulsepass.order.OrderRepository;
import com.pulsepass.purchase.PurchaseRepository;
import com.pulsepass.purchase.PurchaseRequest;
import com.pulsepass.purchase.PurchaseService;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc(addFilters=false)
@org.springframework.context.annotation.Import(TestIdentity.class)
class PurchaseIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws Exception {
        String url=System.getenv("TEST_DB_URL"), user=System.getenv("TEST_DB_USERNAME"), password=System.getenv("TEST_DB_PASSWORD");
        if (url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?") || user==null || password==null) throw new IllegalStateException("Isolated test database required");
        try (var c=DriverManager.getConnection(url,user,password); var s=c.createStatement(); var r=s.executeQuery("SELECT DATABASE(),VERSION()")) {
            if (!r.next() || !"pulsepass_test".equals(r.getString(1)) || !r.getString(2).startsWith("8.4.7")) throw new IllegalStateException("Unexpected test database");
        }
        properties.add("spring.datasource.url",()->url); properties.add("spring.datasource.username",()->user); properties.add("spring.datasource.password",()->password);
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired PurchaseService service;
    @SpyBean PurchaseRepository purchaseRepo;
    @SpyBean OrderRepository orderRepo;
    final List<Long> users=new ArrayList<>();
    long activity, ticket;

    long insert(String sql,Object... args) {
        var keys=new GeneratedKeyHolder();
        jdbc.update(c -> { var s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS); for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]); return s; },keys);
        return keys.getKey().longValue();
    }
    long user() { long id=insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))"); users.add(id); return id; }
    long ticket(int stock) {
        long id=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?, ?, 123.45, 'ON_SALE')",activity,UUID.randomUUID().toString());
        jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)",id,stock,stock); return id;
    }
    @BeforeEach void setup() {
        activity=insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')",UUID.randomUUID().toString());
        ticket=ticket(10);
    }
    @AfterEach void cleanup() {
        reset(purchaseRepo,orderRepo);
        TestIdentity.clear();
        for(long id:users) jdbc.update("DELETE FROM purchase_requests WHERE user_id=?",id);
        jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);
        jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON t.id=i.ticket_type_id WHERE t.activity_id=?",activity);
        jdbc.update("DELETE FROM ticket_types WHERE activity_id=?",activity);
        jdbc.update("DELETE FROM activities WHERE id=?",activity);
        for(long id:users) jdbc.update("DELETE FROM users WHERE id=?",id);
    }
    int stock(long t) { return jdbc.queryForObject("SELECT available FROM inventories WHERE ticket_type_id=?",Integer.class,t); }
    int orderCount() { return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=?",Integer.class,activity); }
    String body(long u,long t) { return "{\"userId\":"+u+",\"ticketTypeId\":"+t+"}"; }
    void postPurchase(long u,long t,int expected) throws Exception {
        TestIdentity.set(u>0?u:1);
        mvc.perform(post("/api/v1/purchases").header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content(body(u,t))).andExpect(status().is(expected));
    }

    @Test void successfulPurchaseAndOrderQuery() throws Exception {
        assertTrue(AopUtils.isAopProxy(service));
        long u=user();
        TestIdentity.set(u);
        var result=mvc.perform(post("/api/v1/purchases").header("Idempotency-Key",UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON).content(body(u,ticket)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.priceSnapshot").value(123.45)).andReturn();
        var node=json.readTree(result.getResponse().getContentAsString());
        long id=node.get("orderId").asLong();
        assertTrue(node.get("createdAt").asText().endsWith("Z"));
        mvc.perform(get("/api/v1/orders/{id}",id)).andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(id)).andExpect(jsonPath("$.priceSnapshot").value(123.45)).andExpect(jsonPath("$.status").value("CONFIRMED"));
        mvc.perform(get("/api/v1/orders/{id}",Long.MAX_VALUE)).andExpect(status().isNotFound());
        assertEquals(9,stock(ticket)); assertEquals(10,jdbc.queryForObject("SELECT total FROM inventories WHERE ticket_type_id=?",Integer.class,ticket)); assertEquals(1,orderCount());
        assertEquals("123.45",jdbc.queryForObject("SELECT price_snapshot FROM orders WHERE id=?",java.math.BigDecimal.class,id).toPlainString());
        assertEquals(jdbc.queryForObject("SELECT created_at FROM orders WHERE id=?",java.time.LocalDateTime.class,id).atOffset(java.time.ZoneOffset.UTC).toInstant(),java.time.OffsetDateTime.parse(node.get("createdAt").asText()).toInstant());
    }
    @Test void soldOutAndDifferentUsers() throws Exception {
        long a=user(), b=user(); jdbc.update("UPDATE inventories SET available=0 WHERE ticket_type_id=?",ticket);
        postPurchase(a,ticket,409); assertEquals(0,orderCount()); assertEquals(0,stock(ticket));
        jdbc.update("UPDATE inventories SET available=10 WHERE ticket_type_id=?",ticket);
        postPurchase(a,ticket,201); postPurchase(b,ticket,201); assertEquals(2,orderCount()); assertEquals(8,stock(ticket));
    }
    @Test void duplicateAndCrossTicket() throws Exception {
        long u=user(), vip=ticket(4); postPurchase(u,ticket,201); postPurchase(u,ticket,409); postPurchase(u,vip,409);
        assertEquals(1,orderCount()); assertEquals(9,stock(ticket)); assertEquals(4,stock(vip));
    }
    @Test void statusWindowsAndMissingResources() throws Exception {
        long u=user();
        jdbc.update("UPDATE activities SET sale_starts_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY),sale_ends_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 2 DAY) WHERE id=?",activity); postPurchase(u,ticket,409);
        jdbc.update("UPDATE activities SET sale_starts_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 2 DAY),sale_ends_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 DAY) WHERE id=?",activity); postPurchase(u,ticket,409);
        jdbc.update("UPDATE activities SET sale_starts_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 DAY),sale_ends_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY),status='CLOSED' WHERE id=?",activity); postPurchase(u,ticket,409);
        jdbc.update("UPDATE activities SET status='ON_SALE' WHERE id=?",activity); jdbc.update("UPDATE ticket_types SET status='CLOSED' WHERE id=?",ticket); postPurchase(u,ticket,409);
        postPurchase(Long.MAX_VALUE,ticket,404); postPurchase(u,Long.MAX_VALUE,404); postPurchase(0,ticket,400);
        assertEquals(0,orderCount()); assertEquals(10,stock(ticket));
        // Foreign keys prevent a committed ticket from referencing a missing activity; exercise the absence branch without altering data.
        assertTrue(purchaseRepo.lockActivity(Long.MAX_VALUE).isEmpty());
    }
    @Test void actualOrderConstraintFailureRollsBackInventory() throws Exception {
        long existing=user(), failing=user(); postPurchase(existing,ticket,201);
        var errorCode=new AtomicInteger();
        doAnswer(inv -> { assertEquals(8,stock(ticket)); try { jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,-1,'CONFIRMED',UTC_TIMESTAMP(3))",inv.getArgument(0),inv.getArgument(1),inv.getArgument(2)); } catch(DataAccessException e) { errorCode.set(((SQLException)e.getMostSpecificCause()).getErrorCode()); throw e; } return 0L; }).when(orderRepo).insert(anyLong(),anyLong(),anyLong(),any());
        postPurchase(failing,ticket,500); assertEquals(3819,errorCode.get()); assertEquals(9,stock(ticket)); assertEquals(1,orderCount());
    }
    @Test void sharedLocksBlockConcurrentWriters() throws Exception {
        String url=System.getenv("TEST_DB_URL"), name=System.getenv("TEST_DB_USERNAME"), password=System.getenv("TEST_DB_PASSWORD");
        try (var reader=DriverManager.getConnection(url,name,password); var writer=DriverManager.getConnection(url,name,password)) {
            reader.setAutoCommit(false); writer.setAutoCommit(false);
            try (var s=reader.prepareStatement("SELECT id FROM activities WHERE id=? FOR SHARE")) { s.setLong(1,activity); try(var r=s.executeQuery()) { assertTrue(r.next()); } }
            try (var s=reader.prepareStatement("SELECT id FROM ticket_types WHERE id=? FOR SHARE")) { s.setLong(1,ticket); try(var r=s.executeQuery()) { assertTrue(r.next()); } }
            try (var s=writer.createStatement()) { s.execute("SET innodb_lock_wait_timeout=1"); }
            for(String sql:List.of("UPDATE activities SET status='CLOSED' WHERE id="+activity,"UPDATE ticket_types SET price=5 WHERE id="+ticket)) {
                try (var s=writer.createStatement()) { SQLException error=assertThrows(SQLException.class,()->s.executeUpdate(sql)); assertEquals(1205,error.getErrorCode()); }
            }
            reader.rollback();
            try (var s=writer.prepareStatement("UPDATE ticket_types SET price=5 WHERE id=?")) { s.setLong(1,ticket); assertEquals(1,s.executeUpdate()); }
            writer.rollback();
        }
    }
    @Test void concurrentStockAndDuplicateRequests() throws Exception {
        for(int run=1;run<=3;run++) {
            long t=ticket(1), u1=user(), u2=user();
            int[] outcomes=compete(t,u1,u2,false);
            assertArrayEquals(new int[]{1,1,0},outcomes); assertEquals(0,stock(t));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE ticket_type_id=?",Integer.class,t));
            System.out.println("CONCURRENCY stock run="+run+" success=1 conflict=1 unexpected=0 available=0 orders=1");
        }
        for(int run=1;run<=3;run++) {
            long t=ticket(10), u=user();
            int[] outcomes=compete(t,u,u,true);
            assertArrayEquals(new int[]{1,1,0},outcomes); assertEquals(9,stock(t));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE ticket_type_id=?",Integer.class,t));
            System.out.println("CONCURRENCY duplicate run="+run+" success=1 conflict=1 unexpected=0 available=9 orders=1 unique=1062");
        }
    }
    int[] compete(long t,long u1,long u2,boolean requireUnique) throws Exception {
        reset(purchaseRepo,orderRepo);
        var rendezvous=new CountDownLatch(2); var unique=new AtomicBoolean();
        doAnswer(inv -> { rendezvous.countDown(); if(!rendezvous.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Both transactions did not reach decrement"); return inv.callRealMethod(); }).when(purchaseRepo).decrement(eq(t));
        doAnswer(inv -> { try { return inv.callRealMethod(); } catch (DuplicateKeyException e) { if(e.getMostSpecificCause() instanceof SQLException sql && sql.getErrorCode()==1062 && sql.getMessage().contains("uq_order_active")) unique.set(true); throw e; } }).when(orderRepo).insert(anyLong(),anyLong(),anyLong(),any());
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Callable<String> one=()->attempt(u1,t), two=()->attempt(u2,t);
            var f1=pool.submit(one); var f2=pool.submit(two);
            String x=f1.get(20,TimeUnit.SECONDS), y=f2.get(20,TimeUnit.SECONDS);
            int ok=0,conflict=0,unexpected=0;
            String expectedConflict=requireUnique ? "conflict:Active order already exists" : "conflict:Sold out";
            for(String outcome:List.of(x,y)) { if(outcome.equals("success")) ok++; else if(outcome.equals(expectedConflict)) conflict++; else { unexpected++; System.out.println("Unexpected: "+outcome); } }
            if(requireUnique) assertTrue(unique.get(),"Expected actual uq_order_active duplicate");
            return new int[]{ok,conflict,unexpected};
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS)); reset(purchaseRepo,orderRepo); }
    }
    String attempt(long u,long t) {
        try { service.purchase(new PurchaseRequest(u,t)); return "success"; }
        catch(ApiException e) { return e.status().value()==409 ? "conflict:"+e.getMessage() : "ApiException "+e.status(); }
        catch(Exception e) { return e.getClass().getName()+": "+e.getMessage(); }
    }
}
