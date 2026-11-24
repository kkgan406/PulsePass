package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.pulsepass.common.ApiException;
import com.pulsepass.order.CancellationRepository;
import com.pulsepass.order.CancellationService;
import com.pulsepass.order.OrderRepository;
import com.pulsepass.purchase.PurchaseRepository;
import com.pulsepass.purchase.PurchaseRequest;
import com.pulsepass.purchase.PurchaseService;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc(addFilters=false)
@org.springframework.context.annotation.Import(TestIdentity.class)
class CancellationIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry p) throws Exception {
        String url=System.getenv("TEST_DB_URL"), user=System.getenv("TEST_DB_USERNAME"), password=System.getenv("TEST_DB_PASSWORD");
        if (url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?") || user==null || password==null) throw new IllegalStateException("Isolated test database required");
        try(var c=DriverManager.getConnection(url,user,password); var s=c.createStatement(); var r=s.executeQuery("SELECT DATABASE(),VERSION()")) {
            if (!r.next() || !"pulsepass_test".equals(r.getString(1)) || !r.getString(2).startsWith("8.4.7")) throw new IllegalStateException("Unexpected test database");
        }
        p.add("spring.datasource.url",()->url); p.add("spring.datasource.username",()->user); p.add("spring.datasource.password",()->password);
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired PurchaseService purchase;
    @Autowired CancellationService cancellation;
    @SpyBean CancellationRepository cancelRepo;
    @SpyBean PurchaseRepository purchaseRepo;
    @SpyBean OrderRepository orders;
    final List<Long> users=new ArrayList<>();
    long activity,ticket,owner,order;

    long insert(String sql,Object... args) {
        var keys=new GeneratedKeyHolder();
        jdbc.update(c->{var s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS); for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]); return s;},keys);
        return keys.getKey().longValue();
    }
    long user() { long id=insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))"); users.add(id); return id; }
    @BeforeEach void setup() {
        activity=insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')",UUID.randomUUID().toString());
        ticket=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,? ,123.45,'ON_SALE')",activity,UUID.randomUUID().toString());
        jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,10,10)",ticket);
        owner=user(); TestIdentity.set(owner); order=purchase.purchase(new PurchaseRequest(owner,ticket)).orderId();
    }
    @AfterEach void cleanup() {
        TestIdentity.clear();
        reset(cancelRepo,purchaseRepo,orders);
        jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);
        jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON t.id=i.ticket_type_id WHERE t.activity_id=?",activity);
        jdbc.update("DELETE FROM ticket_types WHERE activity_id=?",activity);
        jdbc.update("DELETE FROM activities WHERE id=?",activity);
        for(long id:users) jdbc.update("DELETE FROM users WHERE id=?",id);
    }
    int stock(){ return jdbc.queryForObject("SELECT available FROM inventories WHERE ticket_type_id=?",Integer.class,ticket); }
    String orderStatus(long id){ return jdbc.queryForObject("SELECT status FROM orders WHERE id=?",String.class,id); }
    int confirmed(){ return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",Integer.class,activity); }
    int count(){ return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=?",Integer.class,activity); }
    void invariants(int expectedStock,int expectedConfirmed,int expectedOrders){
        assertEquals(expectedStock,stock()); assertTrue(stock()>=0 && stock()<=10); assertEquals(expectedConfirmed,confirmed()); assertEquals(expectedOrders,count());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT user_id,COUNT(*) n FROM orders WHERE activity_id=? AND status='CONFIRMED' GROUP BY user_id HAVING n>1) x",Integer.class,activity));
    }
    String body(long u){return "{\"userId\":"+u+"}";}
    void cancelHttp(long id,long user,int expected) throws Exception {
        TestIdentity.set(user>0?user:owner);
        mvc.perform(post("/api/v1/orders/{id}/cancel",id).contentType(MediaType.APPLICATION_JSON).content(body(user))).andExpect(status().is(expected));
    }

    @Test void cancellationRepeatAndRepurchase() throws Exception {
        cancelHttp(order,owner,200); assertEquals("CANCELLED",orderStatus(order)); invariants(10,0,1);
        mvc.perform(post("/api/v1/orders/{id}/cancel",order).contentType(MediaType.APPLICATION_JSON).content(body(owner))).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("ORDER_ALREADY_CANCELLED"));
        invariants(10,0,1);
        long next=purchase.purchase(new PurchaseRequest(owner,ticket)).orderId(); assertNotEquals(order,next); assertEquals("CANCELLED",orderStatus(order)); assertEquals("CONFIRMED",orderStatus(next)); invariants(9,1,2);
    }
    @Test void requestErrorsAndOwnership() throws Exception {
        long other=user(); cancelHttp(order,other,403); cancelHttp(Long.MAX_VALUE,owner,404); cancelHttp(order,0,400); cancelHttp(0,owner,400);
        mvc.perform(post("/api/v1/orders/{id}/cancel",order).contentType(MediaType.APPLICATION_JSON).content("{}" )).andExpect(status().isBadRequest());
        assertEquals("CONFIRMED",orderStatus(order)); invariants(9,1,1);
    }
    @Test void cancellationDeadlineAndUntrustedClientTime() throws Exception {
        LocalDateTime start=jdbc.queryForObject("SELECT starts_at FROM activities WHERE id=?",LocalDateTime.class,activity);
        doReturn(start).when(cancelRepo).databaseUtcNow();
        mvc.perform(post("/api/v1/orders/{id}/cancel",order).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":"+owner+",\"now\":\"1900-01-01T00:00:00Z\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("CANCELLATION_DEADLINE_PASSED"));
        assertEquals("CONFIRMED",orderStatus(order)); invariants(9,1,1);
        reset(cancelRepo);
        jdbc.update("UPDATE activities SET starts_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 DAY) WHERE id=?",activity);
        cancelHttp(order,owner,409); assertEquals("CONFIRMED",orderStatus(order)); invariants(9,1,1);
    }
    @Test void failedRestoreRollsBackOrderAndProtectsOtherOrders() throws Exception {
        long other=user(), otherOrder=purchase.purchase(new PurchaseRequest(other,ticket)).orderId();
        var errorCode=new AtomicInteger();
        doAnswer(inv->{assertEquals("CANCELLED",orderStatus(order)); try {jdbc.update("UPDATE inventories SET available=total+1 WHERE ticket_type_id=?",ticket);} catch(DataAccessException e){errorCode.set(((SQLException)e.getMostSpecificCause()).getErrorCode()); throw e;} return 0;}).when(cancelRepo).restoreInventory(ticket);
        cancelHttp(order,owner,500); assertEquals(3819,errorCode.get()); assertEquals("CONFIRMED",orderStatus(order)); assertEquals("CONFIRMED",orderStatus(otherOrder)); invariants(8,2,2);
    }
    @Test void fullOrMissingInventoryDoesNotCommitCancellation() throws Exception {
        jdbc.update("UPDATE inventories SET available=total WHERE ticket_type_id=?",ticket);
        cancelHttp(order,owner,500); assertEquals("CONFIRMED",orderStatus(order)); invariants(10,1,1);
        jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);
        cancelHttp(order,owner,500); assertEquals("CONFIRMED",orderStatus(order)); assertEquals(1,confirmed());
        jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,10,9)",ticket);
        invariants(9,1,1);
    }

    @Test void simultaneousCancellationAndPurchaseRaces() throws Exception {
        for(int run=1;run<=3;run++) {
            if(run>1) order=purchase.purchase(new PurchaseRequest(owner,ticket)).orderId();
            var gate=new CountDownLatch(2);
            var events=Collections.synchronizedList(new ArrayList<String>());
            doAnswer(i->{gate.countDown(); if(!gate.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("cancel overlap timeout"); var result=i.callRealMethod(); events.add("inventory-locked:"+Thread.currentThread().getName()); return result;}).when(cancelRepo).lockInventory(ticket);
            var results=runPair(()->cancelAttempt(order,owner),()->cancelAttempt(order,owner));
            assertTrue(results.contains("cancel:ok")); assertTrue(results.contains("cancel:ORDER_ALREADY_CANCELLED"));
            assertEquals("CANCELLED",orderStatus(order)); invariants(10,0,run);
            System.out.println("CANCEL-RACE run="+run+" success=1 conflict=1 unexpected=0 available=10 confirmed=0 events="+events);
            reset(cancelRepo);
        }
        long other=user();
        for(int run=1;run<=3;run++) {
            order=purchase.purchase(new PurchaseRequest(owner,ticket)).orderId();
            var gate=new CountDownLatch(2);
            var events=Collections.synchronizedList(new ArrayList<String>());
            doAnswer(i->{gate.countDown(); if(!gate.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("cancel-buy timeout"); var result=i.callRealMethod(); events.add("cancel-locked-inventory"); return result;}).when(cancelRepo).lockInventory(ticket);
            doAnswer(i->{gate.countDown(); if(!gate.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("buy-cancel timeout"); var result=i.callRealMethod(); events.add("purchase-updated-inventory"); return result;}).when(purchaseRepo).decrement(ticket);
            var results=runPair(()->cancelAttempt(order,owner),()->buyAttempt(other));
            assertTrue(results.contains("cancel:ok"),results.toString()); assertTrue(results.contains("buy:ok"),results.toString());
            assertEquals("CANCELLED",orderStatus(order)); invariants(9,1,3+2*run);
            System.out.println("OTHER-USER-RACE run="+run+" cancel=1 buy=1 conflict=0 unexpected=0 available=9 confirmed=1 events="+events);
            reset(cancelRepo,purchaseRepo);
            long otherOrder=jdbc.queryForObject("SELECT id FROM orders WHERE activity_id=? AND user_id=? AND status='CONFIRMED'",Long.class,activity,other);
            cancellation.cancel(otherOrder,other); assertEquals(10,stock());
        }
    }
    @Test void sameUserCancellationAndRepurchaseOverlap() throws Exception {
        for(int run=1;run<=3;run++) {
            if(run>1) order=purchase.purchase(new PurchaseRequest(owner,ticket)).orderId();
            var atCancellation=new CountDownLatch(1); var purchaseChecked=new CountDownLatch(1);
            var events=Collections.synchronizedList(new ArrayList<String>());
            doAnswer(i->{atCancellation.countDown(); if(!purchaseChecked.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("precheck timeout"); var result=i.callRealMethod(); events.add("cancel-locked-inventory"); return result;}).when(cancelRepo).lockInventory(ticket);
            doAnswer(i->{Object result=i.callRealMethod(); events.add("purchase-precheck:"+result); purchaseChecked.countDown(); return result;}).when(orders).hasConfirmed(owner,activity);
            var results=runPair(()->cancelAttempt(order,owner),()->{if(!atCancellation.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("cancel not started"); return buyAttempt(owner);});
            assertTrue(results.contains("cancel:ok"),results.toString()); assertTrue(results.contains("buy:Active order already exists"),results.toString());
            assertEquals("CANCELLED",orderStatus(order)); invariants(10,0,run);
            System.out.println("SAME-USER-RACE run="+run+" cancel=1 buyConflict=1 unexpected=0 available=10 confirmed=0 events="+events);
            reset(cancelRepo,orders);
        }
    }
    List<String> runPair(Callable<String> a,Callable<String> b) throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try {var x=pool.submit(a); var y=pool.submit(b); return List.of(x.get(20,TimeUnit.SECONDS),y.get(20,TimeUnit.SECONDS));}
        finally {pool.shutdownNow(); assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS));}
    }
    String cancelAttempt(long id,long user) { try {cancellation.cancel(id,user); return "cancel:ok";} catch(ApiException e){return "cancel:"+e.getMessage();} catch(Exception e){return "cancel:unexpected:"+e.getClass().getName()+":"+e.getMessage();} }
    String buyAttempt(long user) { try {purchase.purchase(new PurchaseRequest(user,ticket)); return "buy:ok";} catch(ApiException e){return "buy:"+e.getMessage();} catch(Exception e){return "buy:unexpected:"+e.getClass().getName()+":"+e.getMessage();} }
}
