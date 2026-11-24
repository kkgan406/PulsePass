package com.pulsepass.idempotency;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;

class PurchaseRecoveryLabIT {
    static PurchaseLab direct;
    static String url,user,password;
    static final SecureRandomIds IDS=new SecureRandomIds();
    static class SecureRandomIds { final java.security.SecureRandom r=new java.security.SecureRandom(); long next(){return 1_000_000_000_000L+r.nextLong(8_000_000_000_000_000L);} }
    record Fixture(String run,long a,long t,long u,PurchaseLab.Request request) {}
    @BeforeAll static void init() throws Exception {
        PurchaseIdempotencyLabIT.init();url=System.getenv("BENCH_DB_URL");user=System.getenv("BENCH_DB_USERNAME");password=System.getenv("BENCH_DB_PASSWORD");direct=new PurchaseLab(url,user,password);
        try(var c=direct.open();var s=c.createStatement()){s.execute("CREATE TABLE IF NOT EXISTS phase40r_locks (run_id CHAR(36) NOT NULL,n INT NOT NULL,value INT NOT NULL,PRIMARY KEY(run_id,n)) ENGINE=InnoDB");try(var r=s.executeQuery("SELECT @@innodb_rollback_on_timeout,@@innodb_lock_wait_timeout")){r.next();System.out.printf("PHASE40R CONFIG rollback_on_timeout=%d lock_wait_timeout=%d%n",r.getInt(1),r.getInt(2));}}
    }
    static Fixture fixture() throws Exception {
        String run=UUID.randomUUID().toString();long a=IDS.next(),t=IDS.next(),u=IDS.next();
        PurchaseIdempotencyLabIT.fixture(a,t,1);var request=new PurchaseLab.Request(u,run,a,t,1);
        System.out.printf("PHASE40R FIXTURE run=%s activity=%d ticket=%d user=%d%n",run,a,t,u);return new Fixture(run,a,t,u,request);
    }
    static void audit(Fixture f,int available,int orders,int requests) throws Exception {
        try(var c=direct.open()) {
            long left=PurchaseIdempotencyLabIT.scalar(c,"SELECT available FROM phase40_inventory WHERE ticket_id=?",f.t());
            long initial=PurchaseIdempotencyLabIT.scalar(c,"SELECT initial_stock FROM phase40_inventory WHERE ticket_id=?",f.t());
            long active=PurchaseIdempotencyLabIT.scalar(c,"SELECT COUNT(*) FROM phase40_orders WHERE ticket_id=? AND status='CONFIRMED'",f.t());
            long records=PurchaseIdempotencyLabIT.scalar(c,"SELECT COUNT(*) FROM phase40_purchase_requests WHERE user_id=? AND request_id=?",f.u(),f.run());
            System.out.printf("PHASE40R AUDIT run=%s initial=%d available=%d active=%d requests=%d%n",f.run(),initial,left,active,records);
            assertEquals(available,left);assertEquals(orders,active);assertEquals(requests,records);assertEquals(initial,left+active);
        }
    }
    @Test void commitResponseReallyLost() throws Exception {
        var f=fixture();
        try(var proxy=new CommitDropProxy(3309)) {
            String proxyUrl="jdbc:mysql://127.0.0.1:"+proxy.port()+"/pulsepass_bench?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=10000";
            var throughProxy=new PurchaseLab(proxyUrl,user,password);
            assertThrows(PurchaseLab.Unknown.class,()->throughProxy.purchase(f.request(),PurchaseLab.Fault.NONE));
            assertTrue(proxy.dropped.await(5,TimeUnit.SECONDS));assertTrue(proxy.commitForwarded.get());assertNull(proxy.failure);
            var recovered=direct.recover(f.request(),PurchaseLab.fingerprint(f.request()));
            assertEquals("SUCCEEDED",recovered.status());assertEquals(recovered,direct.purchase(f.request(),PurchaseLab.Fault.NONE));
            assertThrows(PurchaseLab.Conflict.class,()->direct.purchase(new PurchaseLab.Request(f.u(),f.run(),f.a(),f.t(),2),PurchaseLab.Fault.NONE));
            System.out.printf("PHASE40R COMMIT run=%s proxy_port=%d upstream_commit=true server_OK_received=true client_response=reset result=UNKNOWN recovered=%s%n",f.run(),proxy.port(),recovered);
            audit(f,0,1,1);
        }
    }
    static void lockRow(Connection c,String run,int n) throws SQLException {try(var p=c.prepareStatement("SELECT value FROM phase40r_locks WHERE run_id=? AND n=? FOR UPDATE")){p.setString(1,run);p.setInt(2,n);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("lock missing");}}}
    static void updateRow(Connection c,String run,int n) throws SQLException {PurchaseLab.execute(c,"UPDATE phase40r_locks SET value=value+1 WHERE run_id=? AND n=?",run,n);}
    static void seedLocks(String run,int count) throws Exception {try(var c=direct.open()){for(int i=1;i<=count;i++)PurchaseLab.execute(c,"INSERT INTO phase40r_locks VALUES (?,?,0)",run,i);}}
    @Test void mysqlDeadlockTriggersBoundedEntryRetry() throws Exception {
        var f=fixture();seedLocks(f.run(),30);var retries=new AtomicInteger();var pool=Executors.newSingleThreadExecutor();var trying=new CountDownLatch(1);var competing=new AtomicReference<Future<Boolean>>();
        try(var rival=direct.open()) {
            rival.setAutoCommit(false);for(int i=2;i<=30;i++)updateRow(rival,f.run(),i);
            var hook=new PurchaseLab.Hook(){
                @Override public void afterClaim(Connection c,int attempt) throws Exception {
                    if(attempt!=0)return;updateRow(c,f.run(),1);
                    competing.set(pool.submit(()->{trying.countDown();lockRow(rival,f.run(),1);rival.commit();return true;}));
                    if(!trying.await(5,TimeUnit.SECONDS))throw new TimeoutException();
                    try {lockRow(c,f.run(),2);throw new AssertionError("expected deadlock victim");}
                    catch(SQLException e){System.out.printf("PHASE40R DEADLOCK run=%s errno=%d state=%s%n",f.run(),e.getErrorCode(),e.getSQLState());throw e;}
                }
                @Override public void onRetry(SQLException e,int attempt) throws Exception {
                    assertEquals(1213,e.getErrorCode());assertEquals("40001",e.getSQLState());retries.incrementAndGet();
                    try(var check=direct.open()){assertEquals(0,PurchaseIdempotencyLabIT.scalar(check,"SELECT COUNT(*) FROM phase40_purchase_requests WHERE user_id=? AND request_id=?",f.u(),f.run()));}
                }
            };
            var lab=new PurchaseLab(url,user,password,hook);var result=lab.purchase(f.request(),PurchaseLab.Fault.NONE);
            assertEquals("SUCCEEDED",result.status());assertEquals(1,retries.get());assertTrue(competing.get().get(10,TimeUnit.SECONDS));
            try(var c=direct.open()){assertEquals(0,PurchaseIdempotencyLabIT.scalar(c,"SELECT value FROM phase40r_locks WHERE run_id=? AND n=1",f.run()));}
            audit(f,0,1,1);
        } finally {pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
    }
    @Test void mysqlLockTimeoutRollsBackWholeTransactionAndRetries() throws Exception {
        var f=fixture();seedLocks(f.run(),1);var retries=new AtomicInteger();
        try(var holder=direct.open()) {
            holder.setAutoCommit(false);lockRow(holder,f.run(),1);
            var hook=new PurchaseLab.Hook(){
                @Override public void afterClaim(Connection c,int attempt) throws Exception {
                    if(attempt==2){holder.commit();return;}
                    PurchaseLab.execute(c,"SET SESSION innodb_lock_wait_timeout=1");
                    try {updateRow(c,f.run(),1);throw new AssertionError("expected timeout");}
                    catch(SQLException e){System.out.printf("PHASE40R TIMEOUT run=%s attempt=%d errno=%d state=%s%n",f.run(),attempt+1,e.getErrorCode(),e.getSQLState());throw e;}
                }
                @Override public void onRetry(SQLException e,int attempt) throws Exception {
                    assertEquals(1205,e.getErrorCode());retries.incrementAndGet();
                    try(var c=direct.open()){assertEquals(0,PurchaseIdempotencyLabIT.scalar(c,"SELECT COUNT(*) FROM phase40_purchase_requests WHERE user_id=? AND request_id=?",f.u(),f.run()));}
                }
            };
            assertEquals("SUCCEEDED",new PurchaseLab(url,user,password,hook).purchase(f.request(),PurchaseLab.Fault.NONE).status());
            assertEquals(2,retries.get());audit(f,0,1,1);
        }
    }
    @Test void retryLimitAndUnavailableAuthority() throws Exception {
        var f=fixture();seedLocks(f.run(),1);var retries=new AtomicInteger();var attempts=new AtomicInteger();
        try(var holder=direct.open()) {
            holder.setAutoCommit(false);lockRow(holder,f.run(),1);
            var hook=new PurchaseLab.Hook(){
                @Override public void afterClaim(Connection c,int attempt) throws Exception {
                    attempts.incrementAndGet();PurchaseLab.execute(c,"SET SESSION innodb_lock_wait_timeout=1");updateRow(c,f.run(),1);
                }
                @Override public void onRetry(SQLException e,int attempt) { assertEquals(1205,e.getErrorCode());retries.incrementAndGet(); }
            };
            SQLException error=assertThrows(SQLException.class,()->new PurchaseLab(url,user,password,hook).purchase(f.request(),PurchaseLab.Fault.NONE));
            assertEquals(1205,error.getErrorCode());assertEquals(3,attempts.get());assertEquals(2,retries.get());holder.rollback();
            System.out.printf("PHASE40R BOUND run=%s attempts=%d retries=%d errno=%d%n",f.run(),attempts.get(),retries.get(),error.getErrorCode());audit(f,1,0,0);
        }
        try(var closed=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress())) {
            int port=closed.getLocalPort();closed.close();
            var unavailable=new PurchaseLab("jdbc:mysql://127.0.0.1:"+port+"/pulsepass_bench?connectTimeout=1000",user,password);
            assertThrows(PurchaseLab.Unknown.class,()->unavailable.recover(f.request(),PurchaseLab.fingerprint(f.request())));
            System.out.printf("PHASE40R AUTHORITY run=%s connection_refused=UNKNOWN%n",f.run());
        }
    }
    static Process child(Fixture f,String mode) throws IOException {
        String java=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
        String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
        return new ProcessBuilder(java,"-cp",cp,PurchaseRecoveryChild.class.getName(),Long.toString(f.u()),f.run(),Long.toString(f.a()),Long.toString(f.t()),mode).redirectErrorStream(true).start();
    }
    static String output(Process p) throws Exception {
        try {
            assertTrue(p.waitFor(30,TimeUnit.SECONDS));String s=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();
            System.out.printf("PHASE40R CHILD pid=%d exit=%d output=%s%n",p.pid(),p.exitValue(),s);assertEquals(0,p.exitValue());return s;
        } finally {if(p.isAlive()){p.destroyForcibly();p.waitFor(10,TimeUnit.SECONDS);}}
    }
    @Test void distinctProcessesReplayAndKilledTransactionRollsBack() throws Exception {
        var f=fixture();var a=child(f,"run");String resultA=output(a);var b=child(f,"run");String resultB=output(b);assertNotEquals(a.pid(),b.pid());assertEquals(resultA,resultB);assertTrue(resultA.startsWith("RESULT SUCCEEDED"));audit(f,0,1,1);
        var pending=fixture();var p=child(pending,"pause");var reader=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8));var pool=Executors.newSingleThreadExecutor();
        try {
            String ready=pool.submit(reader::readLine).get(20,TimeUnit.SECONDS);assertNotNull(ready);assertTrue(ready.startsWith("READY connection="));
            long connectionId=Long.parseLong(ready.substring(17));System.out.printf("PHASE40R KILL run=%s pid=%d mysql_connection=%d ready=%s%n",pending.run(),p.pid(),connectionId,ready);
            assertThrows(PurchaseLab.Unknown.class,()->direct.recover(pending.request(),PurchaseLab.fingerprint(pending.request())));
            System.out.printf("PHASE40R PENDING run=%s uncommitted_snapshot_absent=UNKNOWN%n",pending.run());
            p.destroyForcibly();assertTrue(p.waitFor(15,TimeUnit.SECONDS));System.out.printf("PHASE40R KILLED pid=%d exit=%d%n",p.pid(),p.exitValue());
            // A current locking read waits for any surviving transaction; absence after it returns is stronger than a snapshot miss.
            try(var c=direct.open()) {c.setAutoCommit(false);PurchaseLab.execute(c,"SET SESSION innodb_lock_wait_timeout=5");
                assertEquals(0,PurchaseIdempotencyLabIT.scalar(c,"SELECT COUNT(*) FROM phase40_purchase_requests WHERE user_id=? AND request_id=? FOR UPDATE",pending.u(),pending.run()));c.rollback();
                assertEquals(0,PurchaseIdempotencyLabIT.scalar(c,"SELECT COUNT(*) FROM information_schema.processlist WHERE ID=?",connectionId));
                System.out.printf("PHASE40R CONNECTION run=%s mysql_connection=%d present=0 locking_read=completed%n",pending.run(),connectionId);}
            audit(pending,1,0,0);var recovery=child(pending,"run");assertTrue(output(recovery).startsWith("RESULT SUCCEEDED"));audit(pending,0,1,1);
        } finally {if(p.isAlive())p.destroyForcibly();pool.shutdownNow();pool.awaitTermination(5,TimeUnit.SECONDS);}
    }
}
