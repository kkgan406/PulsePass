package com.pulsepass.shadowlab;

import static org.junit.jupiter.api.Assertions.*;
import io.lettuce.core.*;
import io.lettuce.core.api.StatefulRedisConnection;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/** Isolated test fixture, not production integration. Epoch-specific keys are never trading authority. */
class ShadowInventoryLabIT {
    static String url,user,password,lua; static RedisClient redis;
    static Connection db() throws SQLException {return DriverManager.getConnection(url,user,password);}
    static void exec(Connection c,String sql,Object... a) throws SQLException {try(var p=c.prepareStatement(sql)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);p.executeUpdate();}}
    static long scalar(Connection c,String sql,Object... a) throws SQLException {try(var p=c.prepareStatement(sql)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("missing row");return r.getLong(1);}}}
    @BeforeAll static void setup() throws Exception {
        url=System.getenv("BENCH_DB_URL");user=System.getenv("BENCH_DB_USERNAME");password=System.getenv("BENCH_DB_PASSWORD");
        if(url==null||!url.matches("jdbc:mysql://(localhost|127\\.0\\.0\\.1):[0-9]+/pulsepass_bench(?:\\?.*)?")||user==null||password==null)throw new IllegalStateException("local pulsepass_bench required");
        try(var c=db();var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(), VERSION()")){assertTrue(r.next());assertEquals("pulsepass_bench",r.getString(1));assertTrue(r.getString(2).startsWith("8.4.7"));}
        try(var c=db();var s=c.createStatement()){
            s.executeUpdate("CREATE TABLE IF NOT EXISTS phase32_inventory (run_id CHAR(36) PRIMARY KEY, initial_stock INT NOT NULL, available INT NOT NULL, version BIGINT NOT NULL, epoch BIGINT NOT NULL, dirty BOOLEAN NOT NULL, CHECK(initial_stock>=0 AND available>=0 AND available<=initial_stock), CHECK(version>=0 AND epoch>0)) ENGINE=InnoDB");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS phase32_orders (run_id CHAR(36) NOT NULL, request_id VARCHAR(64) NOT NULL, status VARCHAR(16) NOT NULL, PRIMARY KEY(run_id,request_id), FOREIGN KEY(run_id) REFERENCES phase32_inventory(run_id), CHECK(status IN ('CONFIRMED','CANCELLED'))) ENGINE=InnoDB");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS phase32_events (run_id CHAR(36) NOT NULL, version BIGINT NOT NULL, available INT NOT NULL, PRIMARY KEY(run_id,version), FOREIGN KEY(run_id) REFERENCES phase32_inventory(run_id)) ENGINE=InnoDB");
        }
        try(var in=ShadowInventoryLabIT.class.getResourceAsStream("/shadow-lab/cas.lua")){lua=new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);}
        redis=RedisClient.create("redis://127.0.0.1:6383/0");redis.setDefaultTimeout(Duration.ofSeconds(3));try(var c=redis.connect()){assertEquals("PONG",c.sync().ping());}
    }
    @AfterAll static void shutdown(){if(redis!=null)redis.shutdown();}
    record Snap(long epoch,long version,long available,boolean dirty) {}
    static class Lab implements AutoCloseable {
        final String id=UUID.randomUUID().toString(); final List<String> keys=new ArrayList<>(); final int initial=10;
        Lab() throws Exception {try(var c=db()){exec(c,"INSERT INTO phase32_inventory VALUES (?,10,10,0,1,1)",id);}keys.add(key(1));}
        String key(long epoch){return "pulsepass:shadow:lab:{"+id+"}:epoch:"+epoch;}
        Snap snapshot() throws Exception {try(var c=db();var p=c.prepareStatement("SELECT epoch,version,available,dirty FROM phase32_inventory WHERE run_id=?")){p.setString(1,id);try(var r=p.executeQuery()){assertTrue(r.next());return new Snap(r.getLong(1),r.getLong(2),r.getLong(3),r.getBoolean(4));}}}
        void buy(String request,boolean rollback) throws Exception {try(var c=db()){c.setAutoCommit(false);try{
            try(var p=c.prepareStatement("UPDATE phase32_inventory SET available=available-1,version=version+1,dirty=1 WHERE run_id=? AND available>0")){p.setString(1,id);if(p.executeUpdate()!=1)throw new SQLException("sold out");}
            exec(c,"INSERT INTO phase32_orders VALUES (?,?,'CONFIRMED')",id,request);
            exec(c,"INSERT INTO phase32_events SELECT run_id,version,available FROM phase32_inventory WHERE run_id=?",id);
            if(rollback)c.rollback();else c.commit();
        }catch(Exception e){c.rollback();throw e;}}}
        void cancel(String request) throws Exception {try(var c=db()){c.setAutoCommit(false);try{
            // Consistent inventory-before-order locking.
            scalar(c,"SELECT available FROM phase32_inventory WHERE run_id=? FOR UPDATE",id);
            try(var p=c.prepareStatement("UPDATE phase32_orders SET status='CANCELLED' WHERE run_id=? AND request_id=? AND status='CONFIRMED'")){p.setString(1,id);p.setString(2,request);if(p.executeUpdate()!=1)throw new SQLException("not active");}
            exec(c,"UPDATE phase32_inventory SET available=available+1,version=version+1,dirty=1 WHERE run_id=?",id);
            exec(c,"INSERT INTO phase32_events SELECT run_id,version,available FROM phase32_inventory WHERE run_id=?",id);c.commit();
        }catch(Exception e){c.rollback();throw e;}}}
        String cas(String mode,Snap x) {return cas(mode,x,Long.toString(x.available()));}
        String cas(String mode,Snap x,String available){try(var c=redis.connect()){return c.sync().eval(lua,ScriptOutputType.VALUE,new String[]{key(x.epoch())},mode,id,Long.toString(x.epoch()),Long.toString(x.version()),available);}}
        String update(Snap x) throws Exception {return new ShadowInventorySynchronizer(this).update(x);}
        String sync() throws Exception {return update(snapshot());}
        String reconcile() throws Exception {Snap before=snapshot();var h=shadow(before.epoch());Snap after=snapshot();if(!before.equals(after)||before.dirty())return "PENDING";if(!Long.toString(before.available()).equals(h.get("available")) || !Long.toString(before.version()).equals(h.get("version")) || !Long.toString(before.epoch()).equals(h.get("epoch")) || !id.equals(h.get("object")) || !"APPLIED".equals(h.get("syncStatus")))return "MISMATCH";return "MATCH";}
        Snap rebuild() throws Exception {return rebuild(()->null);}
        Snap rebuild(Callable<Void> afterEpoch) throws Exception {try(var c=db()){c.setAutoCommit(false);try{scalar(c,"SELECT epoch FROM phase32_inventory WHERE run_id=? FOR UPDATE",id);exec(c,"UPDATE phase32_inventory SET epoch=epoch+1,dirty=1 WHERE run_id=?",id);c.commit();}catch(Exception e){c.rollback();throw e;}}afterEpoch.call();Snap x=snapshot();keys.add(key(x.epoch()));assertEquals("APPLIED",cas("INIT",x));return x;}
        void init() throws Exception {assertEquals("APPLIED",cas("INIT",snapshot()));}
        Map<String,String> shadow(long epoch){try(var c=redis.connect()){return c.sync().hgetall(key(epoch));}}
        void audit(String label,boolean converged) throws Exception {Snap s=snapshot();try(var c=db()){
            long n=scalar(c,"SELECT COUNT(*) FROM phase32_orders WHERE run_id=? AND status='CONFIRMED'",id);
            long events=scalar(c,"SELECT COUNT(*) FROM phase32_events WHERE run_id=?",id);
            assertEquals(initial,s.available()+n);assertEquals(s.version(),events);assertTrue(s.available()>=0&&s.available()<=initial);
            var h=shadow(s.epoch());if(converged){assertFalse(s.dirty());assertEquals(Long.toString(s.available()),h.get("available"));assertEquals(Long.toString(s.version()),h.get("version"));assertEquals(Long.toString(s.epoch()),h.get("epoch"));assertEquals(id,h.get("object"));assertEquals("APPLIED",h.get("syncStatus"));}
            System.out.printf("AUDIT %s run=%s initial=%d available=%d active=%d version=%d epoch=%d dirty=%s events=%d redis=%s%n",label,id,initial,s.available(),n,s.version(),s.epoch(),s.dirty(),events,h);
        }}
        public void close() throws Exception {try(var c=db()){c.setAutoCommit(false);exec(c,"DELETE FROM phase32_events WHERE run_id=?",id);exec(c,"DELETE FROM phase32_orders WHERE run_id=?",id);exec(c,"DELETE FROM phase32_inventory WHERE run_id=?",id);c.commit();}try(var c=redis.connect()){for(String k:keys)c.sync().del(k);for(String k:keys)assertEquals(0L,c.sync().exists(k));}}
    }
    static class ShadowInventorySynchronizer {
        final Lab lab;
        ShadowInventorySynchronizer(Lab lab){this.lab=lab;}
        String update(Snap x) throws Exception {
            String result=lab.cas("UPDATE",x);
            if(result.equals("APPLIED")||result.equals("ALREADY_APPLIED"))try(var c=db()){exec(c,"UPDATE phase32_inventory SET dirty=0 WHERE run_id=? AND epoch=? AND version=?",lab.id,x.epoch(),x.version());}
            return result;
        }
    }
    @Test void scenarios() throws Exception {for(int round=1;round<=3;round++){
        try(var l=new Lab()){l.init();l.buy("a",false);assertEquals("APPLIED",l.sync());l.audit("S01/"+round,true);}
        try(var l=new Lab()){l.init();l.buy("a",true);assertEquals(0,l.snapshot().version());assertEquals("ALREADY_APPLIED",l.sync());l.audit("S02/"+round,true);}
        try(var l=new Lab()){l.init();l.buy("a",false);var unavailable=RedisClient.create("redis://127.0.0.1:1/0");unavailable.setDefaultTimeout(Duration.ofMillis(300));try{assertThrows(Exception.class,unavailable::connect);}finally{unavailable.shutdown();}assertTrue(l.snapshot().dirty());l.audit("S03/"+round,false);assertEquals("APPLIED",l.sync());l.audit("S04/"+round,true);}
        try(var l=new Lab()){l.init();assertEquals("ALREADY_APPLIED",l.sync());l.audit("S05/"+round,true);}
        try(var l=new Lab()){l.init();Snap old=l.snapshot();l.buy("a",false);assertEquals("APPLIED",l.sync());assertEquals("STALE_VERSION",l.update(old));l.audit("S06/"+round,true);assertEquals("VERSION_CONFLICT",l.cas("UPDATE",l.snapshot(),"8"));l.audit("S07/"+round,true);}
        try(var l=new Lab()){l.init();l.buy("a",false);Snap old=l.snapshot();l.buy("b",false);assertEquals("APPLIED",l.sync());assertEquals("STALE_VERSION",l.update(old));l.audit("S08/"+round,true);}
        try(var l=new Lab()){l.init();var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var go=new CountDownLatch(1);try{var futures=new ArrayList<Future<?>>();for(int i=0;i<2;i++){final String req="p"+i;futures.add(pool.submit(()->{ready.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();l.buy(req,false);return null;}));}assertTrue(ready.await(10,TimeUnit.SECONDS));go.countDown();for(var f:futures)f.get(20,TimeUnit.SECONDS);}finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}assertThrows(SQLException.class,()->l.buy("p0",false));assertEquals("APPLIED",l.sync());l.audit("S09/"+round,true);l.cancel("p0");assertThrows(SQLException.class,()->l.cancel("p0"));assertEquals("APPLIED",l.sync());l.audit("S10/"+round,true);}
        try(var l=new Lab()){l.init();Snap old=l.snapshot();try(var c=redis.connect()){c.sync().del(l.key(1));}assertEquals("MISSING",l.update(old));Snap fresh=l.rebuild();assertEquals("MISSING",l.update(old));assertEquals("ALREADY_APPLIED",l.update(fresh));l.audit("S11-S12/"+round,true);}
        try(var l=new Lab()){l.init();Snap old=l.snapshot();Snap fresh=l.rebuild();assertEquals("ALREADY_APPLIED",l.update(old));assertTrue(l.snapshot().dirty());assertEquals("ALREADY_APPLIED",l.update(fresh));assertEquals("MATCH",l.reconcile());l.audit("S12-existing/"+round,true);}
        try(var l=new Lab()){l.init();var pool=Executors.newSingleThreadExecutor();var captured=new CountDownLatch(1);var go=new CountDownLatch(1);try{var task=pool.submit(()->{Snap x=l.rebuild(()->{captured.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();return null;});return l.update(x);});assertTrue(captured.await(10,TimeUnit.SECONDS));l.buy("during",false);go.countDown();assertEquals("ALREADY_APPLIED",task.get(20,TimeUnit.SECONDS));assertFalse(l.snapshot().dirty());assertEquals("ALREADY_APPLIED",l.sync());}finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}l.audit("S13/"+round,true);assertEquals("ALREADY_APPLIED",l.sync());l.audit("S14/"+round,true);}
        try(var l=new Lab()){l.init();Snap x=l.snapshot();try(var c=redis.connect()){c.sync().del(l.key(1));c.sync().set(l.key(1),"wrong-type");}assertEquals("INVALID_TYPE",l.update(x));try(var c=redis.connect()){assertEquals("wrong-type",c.sync().get(l.key(1)));c.sync().del(l.key(1));}assertEquals("INVALID_DATA",l.cas("INIT",x,"-1"));assertEquals("APPLIED",l.cas("INIT",x));assertEquals("ALREADY_APPLIED",l.sync());l.audit("S15/"+round,true);}
        try(var l=new Lab()){l.init();l.buy("a",false);Snap x=l.snapshot();assertEquals("APPLIED",l.cas("UPDATE",x));/* deterministic lost reply after execution */ assertTrue(l.snapshot().dirty());assertEquals("ALREADY_APPLIED",l.sync());l.audit("S16/"+round,true);assertEquals("ALREADY_APPLIED",l.cas("INIT",x));l.buy("b",false);assertEquals("APPLIED",l.sync());assertEquals("STALE_VERSION",l.cas("INIT",x));l.audit("S17/"+round,true);try(var c=redis.connect()){c.sync().hset(l.key(x.epoch()),"available","7");}var h=l.shadow(x.epoch());assertNotEquals(Long.toString(l.snapshot().available()),h.get("available"));assertEquals("MISMATCH",l.reconcile());assertEquals("VERSION_CONFLICT",l.sync());l.audit("S18/"+round,false);}
    }}
}
