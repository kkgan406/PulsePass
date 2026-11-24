package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.order.OrderRepository;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc(addFilters=false)
@Import(TestIdentity.class)
class PurchaseIdempotencyHttpIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) throws Exception {PurchaseIT.database(registry);}
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired io.micrometer.core.instrument.MeterRegistry meters;
    @Autowired com.pulsepass.agent.OperationalDiagnosticService agentMetrics;
    @SpyBean OrderRepository orders;
    @SpyBean org.springframework.transaction.PlatformTransactionManager transactions;
    @SpyBean javax.sql.DataSource dataSource;
    long activity,ticket,owner;
    boolean retainForAudit;
    final List<Long> users=new ArrayList<>();
    long insert(String sql,Object... args) {var key=new GeneratedKeyHolder();jdbc.update(c->{var p=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);return p;},key);return key.getKey().longValue();}
    long user(){long id=insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))");users.add(id);return id;}
    long ticket(int n){long id=insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,123.45,'ON_SALE')",activity,UUID.randomUUID().toString());jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)",id,n,n);return id;}
    @BeforeEach void setup(){activity=insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 DAY),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')",UUID.randomUUID().toString());ticket=ticket(10);owner=user();}
    @AfterEach void cleanup(){org.mockito.Mockito.reset(orders,transactions,dataSource);TestIdentity.clear();if(retainForAudit)return;for(long u:users)jdbc.update("DELETE FROM purchase_requests WHERE user_id=?",u);jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON i.ticket_type_id=t.id WHERE t.activity_id=?",activity);jdbc.update("DELETE FROM ticket_types WHERE activity_id=?",activity);jdbc.update("DELETE FROM activities WHERE id=?",activity);for(long u:users)jdbc.update("DELETE FROM users WHERE id=?",u);}
    MvcResult buy(long u,long t,String key,int expected) throws Exception {
        TestIdentity.set(u);var request=post("/api/v1/purchases").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":"+u+",\"ticketTypeId\":"+t+"}");
        if(key!=null)request.header("Idempotency-Key",key);
        return mvc.perform(request).andExpect(status().is(expected)).andReturn();
    }
    long count(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    void audit(long t,int available,int active){long total=count("SELECT total FROM inventories WHERE ticket_type_id=?",t);long left=count("SELECT available FROM inventories WHERE ticket_type_id=?",t);long confirmed=count("SELECT COUNT(*) FROM orders WHERE ticket_type_id=? AND status='CONFIRMED'",t);assertEquals(available,left);assertEquals(active,confirmed);assertEquals(total,left+confirmed);System.out.printf("PHASE41 AUDIT ticket=%d total=%d available=%d active=%d%n",t,total,left,confirmed);}
    @Test void replayConflictsCancellationAndPrice() throws Exception {
        String key=UUID.randomUUID().toString();var first=buy(owner,ticket,key,201);var repeat=buy(owner,ticket,key,201);assertEquals(first.getResponse().getContentAsString(),repeat.getResponse().getContentAsString());
        long id=json.readTree(first.getResponse().getContentAsString()).get("orderId").asLong();
        long vip=ticket(5);buy(owner,vip,key,409);buy(owner,ticket,UUID.randomUUID().toString(),409);
        jdbc.update("UPDATE ticket_types SET price=999 WHERE id=?",ticket);assertEquals(first.getResponse().getContentAsString(),buy(owner,ticket,key,201).getResponse().getContentAsString());
        TestIdentity.set(owner);mvc.perform(post("/api/v1/orders/{id}/cancel",id).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":"+owner+"}")).andExpect(status().isOk());
        assertEquals(first.getResponse().getContentAsString(),buy(owner,ticket,key,201).getResponse().getContentAsString());
        var next=buy(owner,ticket,UUID.randomUUID().toString(),201);assertNotEquals(id,json.readTree(next.getResponse().getContentAsString()).get("orderId").asLong());
        assertEquals(1,count("SELECT COUNT(*) FROM orders WHERE id=? AND status='CANCELLED'",id));assertEquals(2,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_status='SUCCEEDED'",owner));audit(ticket,9,1);
    }
    @Test void concurrentSameKeyThreeRounds() throws Exception {
        for(int round=1;round<=3;round++){
            long u=user(),t=ticket(1);String key=UUID.randomUUID().toString();int n=20;var pool=Executors.newFixedThreadPool(n);var ready=new CountDownLatch(n);var go=new CountDownLatch(1);List<Future<String>> futures=new ArrayList<>();
            try{for(int i=0;i<n;i++)futures.add(pool.submit(()->{ready.countDown();if(!go.await(15,TimeUnit.SECONDS))throw new TimeoutException();try{return buy(u,t,key,201).getResponse().getContentAsString();}finally{TestIdentity.clear();}}));
                assertTrue(ready.await(15,TimeUnit.SECONDS));go.countDown();Set<String> results=new HashSet<>();for(var future:futures)results.add(future.get(45,TimeUnit.SECONDS));assertEquals(1,results.size());
                assertEquals(1,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=? AND request_status='SUCCEEDED'",u,key));audit(t,0,1);System.out.printf("PHASE41 H03 round=%d requests=20 success=20 distinct_snapshots=%d%n",round,results.size());
            }finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
        }
    }
    @Test void soldOutKeyValidationAndUserNamespaces() throws Exception {
        buy(owner,ticket,null,400);buy(owner,ticket,"invalid key",400);
        jdbc.update("UPDATE inventories SET available=0,total=0 WHERE ticket_type_id=?",ticket);String sold=UUID.randomUUID().toString();buy(owner,ticket,sold,409);buy(owner,ticket,sold,409);audit(ticket,0,0);
        long t=ticket(2),a=user(),b=user();String shared=UUID.randomUUID().toString();var one=buy(a,t,shared,201);var two=buy(b,t,shared,201);assertNotEquals(one.getResponse().getContentAsString(),two.getResponse().getContentAsString());audit(t,0,2);
    }
    @Test void failedOrderRollsBackAll() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException("injected insert failure")).when(orders).insert(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any());
        String key=UUID.randomUUID().toString();buy(owner,ticket,key,500);assertEquals(0,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=?",owner,key));audit(ticket,10,0);
    }
    @Test void committedTransactionExceptionRecoversOriginalHttpResult() throws Exception {
        var once=new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(inv->{Object result=inv.callRealMethod();if(once.compareAndSet(false,true))throw new org.springframework.transaction.TransactionSystemException("injected after real commit");return result;}).when(transactions).commit(org.mockito.ArgumentMatchers.any());
        String key=UUID.randomUUID().toString();var first=buy(owner,ticket,key,201);assertTrue(once.get());
        org.mockito.Mockito.reset(transactions);assertEquals(first.getResponse().getContentAsString(),buy(owner,ticket,key,201).getResponse().getContentAsString());
        assertEquals(1,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=? AND request_status='SUCCEEDED'",owner,key));audit(ticket,9,1);
        System.out.println("PHASE41 H11 real_commit_then_simulated_transaction_exception recovered=201");
    }
    @Test void unknownWithoutCommittedRecordReturns503WithoutReexecution() throws Exception {
        var commits=new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv->{commits.incrementAndGet();transactions.rollback(inv.getArgument(0));throw new org.springframework.transaction.TransactionSystemException("simulated unknown after rollback");}).when(transactions).commit(org.mockito.ArgumentMatchers.any());
        String key=UUID.randomUUID().toString();buy(owner,ticket,key,503);assertEquals(1,commits.get());org.mockito.Mockito.reset(transactions);
        assertEquals(0,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=?",owner,key));audit(ticket,10,0);
        System.out.println("PHASE41 H13 simulated_unknown response=503 purchase_attempts=1");
    }
    @Test void rolledBackRetryUsesNewTransaction() throws Exception {
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(inv->{if(calls.incrementAndGet()==1)throw new org.springframework.dao.DataIntegrityViolationException("injected deadlock",new java.sql.SQLException("simulated", "40001",1213));return inv.callRealMethod();}).when(orders).insert(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any());
        String key=UUID.randomUUID().toString();buy(owner,ticket,key,201);assertEquals(2,calls.get());assertEquals(1,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=?",owner,key));audit(ticket,9,1);
        System.out.println("PHASE41 H12 simulated_1213 first_tx_rollback attempts=2");
    }
    @Test void realMysqlLockTimeoutRollsBackAndRetriesOverHttp() throws Exception {
        double timeoutBefore=meters.get("pulsepass.database.events").tag("kind","lock_timeout_observed").counter().count();double retryBefore=meters.get("pulsepass.database.events").tag("kind","rollback_retry").counter().count();
        long heldTicket=ticket(1);String key=UUID.randomUUID().toString();var calls=new java.util.concurrent.atomic.AtomicInteger();var code=new java.util.concurrent.atomic.AtomicInteger();
        String url=System.getenv("TEST_DB_URL"),name=System.getenv("TEST_DB_USERNAME"),password=System.getenv("TEST_DB_PASSWORD");
        try(var holder=java.sql.DriverManager.getConnection(url,name,password)) {
            holder.setAutoCommit(false);try(var p=holder.prepareStatement("SELECT available FROM inventories WHERE ticket_type_id=? FOR UPDATE")){p.setLong(1,heldTicket);try(var r=p.executeQuery()){assertTrue(r.next());}}
            var route=new java.util.concurrent.atomic.AtomicBoolean(true);String timeoutUrl=url+(url.contains("?")?"&":"?")+"sessionVariables=innodb_lock_wait_timeout=1";
            org.mockito.Mockito.doAnswer(inv->{if(route.compareAndSet(true,false))return java.sql.DriverManager.getConnection(timeoutUrl,name,password);return inv.callRealMethod();}).when(dataSource).getConnection();
            org.mockito.Mockito.doAnswer(inv->{
                if(calls.incrementAndGet()==1){
                    try{jdbc.update("UPDATE inventories SET available=available WHERE ticket_type_id=?",heldTicket);throw new AssertionError("expected real lock wait timeout");}
                    catch(org.springframework.dao.DataAccessException e){code.set(((java.sql.SQLException)e.getMostSpecificCause()).getErrorCode());holder.rollback();throw e;}
                }
                return inv.callRealMethod();
            }).when(orders).insert(org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any());
            buy(owner,ticket,key,201);assertEquals(1205,code.get());assertEquals(2,calls.get());assertEquals(timeoutBefore+1,meters.get("pulsepass.database.events").tag("kind","lock_timeout_observed").counter().count());assertEquals(retryBefore+1,meters.get("pulsepass.database.events").tag("kind","rollback_retry").counter().count());assertEquals(1,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=?",owner,key));audit(ticket,9,1);audit(heldTicket,1,0);
            System.out.printf("PHASE41 H12 real_mysql_errno=%d attempts=%d ticket=%d user=%d key=%s%n",code.get(),calls.get(),ticket,owner,key);
        } finally {org.mockito.Mockito.reset(dataSource,orders);}
    }
    @Test void actualHttpCommitResponseLossAndPreCommitDisconnect() throws Exception {
        for(boolean before:List.of(false,true)) {
            double createdBefore=meters.get("pulsepass.purchase.results").tag("result","created").counter().count();
            double unknownBefore=meters.get("pulsepass.purchase.results").tag("result","unknown").counter().count();
            double recoveredBefore=meters.get("pulsepass.purchase.results").tag("result","recovered").counter().count();
            long u=user(),t=ticket(1);String key=UUID.randomUUID().toString();
            try(var proxy=new com.pulsepass.idempotency.CommitDropProxy(3308,before)) {
                var route=new java.util.concurrent.atomic.AtomicBoolean(true);
                String target="jdbc:mysql://127.0.0.1:"+proxy.port()+"/pulsepass_test?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=10000";
                org.mockito.Mockito.doAnswer(inv->{if(route.compareAndSet(true,false))return java.sql.DriverManager.getConnection(target,System.getenv("TEST_DB_USERNAME"),System.getenv("TEST_DB_PASSWORD"));return inv.callRealMethod();}).when(dataSource).getConnection();
                var result=buy(u,t,key,before?503:201);assertTrue(proxy.awaitDrop());assertEquals(!before,proxy.forwarded());org.mockito.Mockito.reset(dataSource);
                assertEquals(createdBefore,meters.get("pulsepass.purchase.results").tag("result","created").counter().count());
                if(before)assertEquals(unknownBefore+1,meters.get("pulsepass.purchase.results").tag("result","unknown").counter().count());
                else assertEquals(recoveredBefore+1,meters.get("pulsepass.purchase.results").tag("result","recovered").counter().count());
                var agentResult=agentMetrics.purchases(new com.pulsepass.agent.ToolContext(UUID.randomUUID(),null,System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2)));
                var agentValues=(java.util.Map<?,?>)agentResult.data();
                for(String metric:List.of("unknown","recovered"))assertEquals(meters.get("pulsepass.purchase.results").tag("result",metric).counter().count(),agentValues.get(metric));
                System.out.printf("PHASE50R1 PROXY_TOOL before_commit=%s unknown=%.0f recovered=%.0f%n",before,agentValues.get("unknown"),agentValues.get("recovered"));
                System.out.printf("PHASE44 PROXY_METRIC before_commit=%s created_delta=0 outcome=%s%n",before,before?"unknown":"recovered");
                if(before) {
                    try(var c=java.sql.DriverManager.getConnection(System.getenv("TEST_DB_URL"),System.getenv("TEST_DB_USERNAME"),System.getenv("TEST_DB_PASSWORD"))) {
                        c.setAutoCommit(false);try(var p=c.prepareStatement("SELECT user_id FROM purchase_requests WHERE user_id=? AND request_id=? FOR UPDATE")){p.setLong(1,u);p.setString(2,key);try(var rows=p.executeQuery()){assertFalse(rows.next());}}c.rollback();
                    }
                    audit(t,1,0);buy(u,t,key,201);
                } else { assertEquals(result.getResponse().getContentAsString(),buy(u,t,key,201).getResponse().getContentAsString()); }
                audit(t,0,1);assertEquals(1,count("SELECT COUNT(*) FROM purchase_requests WHERE user_id=? AND request_id=?",u,key));
                System.out.printf("PHASE41 PROXY before_commit=%s proxy_port=%d commit_forwarded=%s http=%d ticket=%d user=%d key=%s%n",before,proxy.port(),proxy.forwarded(),result.getResponse().getStatus(),t,u,key);
            } finally {org.mockito.Mockito.reset(dataSource);}
        }
    }
    @Test void retainedDatabaseAuditFixture() throws Exception {
        String key=UUID.randomUUID().toString();var original=buy(owner,ticket,key,201);long id=json.readTree(original.getResponse().getContentAsString()).get("orderId").asLong();
        TestIdentity.set(owner);mvc.perform(post("/api/v1/orders/{id}/cancel",id).contentType(MediaType.APPLICATION_JSON).content("{\"userId\":"+owner+"}")).andExpect(status().isOk());
        String next=UUID.randomUUID().toString();buy(owner,ticket,next,201);assertEquals(original.getResponse().getContentAsString(),buy(owner,ticket,key,201).getResponse().getContentAsString());audit(ticket,9,1);
        System.out.printf("PHASE41 RETAIN activity=%d ticket=%d user=%d old_order=%d key=%s next=%s%n",activity,ticket,owner,id,key,next);
        retainForAudit=true;
    }
    @Test void migrationExistsWithConstraints(){assertEquals(1,count("SELECT COUNT(*) FROM flyway_schema_history WHERE version='3' AND success=1"));assertEquals(1,count("SELECT COUNT(*) FROM flyway_schema_history WHERE version='4' AND success=1"));assertEquals(1,count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='purchase_requests' AND engine='InnoDB'"));assertEquals(2,count("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND table_name='purchase_requests' AND constraint_type='FOREIGN KEY'"));var error=assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("INSERT INTO purchase_requests(user_id,request_id,request_fingerprint,request_status,response_snapshot,error_status) VALUES (?,?,?,'FAILED_FINAL','error',NULL)",owner,UUID.randomUUID().toString(),"0".repeat(64)));assertEquals(3819,((java.sql.SQLException)error.getMostSpecificCause()).getErrorCode());}
}
