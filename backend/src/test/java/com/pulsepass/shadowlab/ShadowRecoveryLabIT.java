package com.pulsepass.shadowlab;

import static org.junit.jupiter.api.Assertions.*;
import io.lettuce.core.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/** Test-only fail-closed protocol. Never a trading service or production worker. */
class ShadowRecoveryLabIT {
    static String url,user,password,lua; static RedisClient client;
    static Connection db() throws SQLException{return DriverManager.getConnection(url,user,password);}
    static int sql(Connection c,String text,Object... a) throws SQLException{try(var p=c.prepareStatement(text)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);return p.executeUpdate();}}
    record State(int initial,int available,long version,long epoch,boolean dirty,long verified,String health) {}
    static State read(Connection c,String id,boolean lock) throws SQLException {try(var p=c.prepareStatement("SELECT initial_stock,available,version,epoch,dirty,verified,health FROM phase33_inventory WHERE run_id=?"+(lock?" FOR UPDATE":""))){p.setString(1,id);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("missing run");return new State(r.getInt(1),r.getInt(2),r.getLong(3),r.getLong(4),r.getBoolean(5),r.getLong(6),r.getString(7));}}}
    static String key(String id,long epoch){return "pulsepass:recovery:lab:{"+id+"}:epoch:"+epoch;}
    static Map<String,String> redis(String id,long epoch){try(var c=client.connect()){return c.sync().hgetall(key(id,epoch));}}
    static String cas(String id,State s,String mode){try(var c=client.connect()){return c.sync().eval(lua,ScriptOutputType.VALUE,new String[]{key(id,s.epoch())},mode,id,""+s.epoch(),""+s.version(),""+s.available());}}
    @BeforeAll static void setup() throws Exception {
        url=System.getenv("BENCH_DB_URL");user=System.getenv("BENCH_DB_USERNAME");password=System.getenv("BENCH_DB_PASSWORD");
        if(url==null||!url.matches("jdbc:mysql://(localhost|127\\.0\\.0\\.1):[0-9]+/pulsepass_bench(?:\\?.*)?")||user==null||password==null)throw new IllegalStateException("isolated pulsepass_bench required");
        try(var c=db();var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(), VERSION()")){assertTrue(r.next());assertEquals("pulsepass_bench",r.getString(1));assertTrue(r.getString(2).startsWith("8.4.7"));}
        try(var c=db();var s=c.createStatement()){
            s.executeUpdate("CREATE TABLE IF NOT EXISTS phase33_inventory (run_id CHAR(36) PRIMARY KEY, initial_stock INT NOT NULL, available INT NOT NULL, version BIGINT NOT NULL, epoch BIGINT NOT NULL, dirty BOOLEAN NOT NULL, verified BIGINT NOT NULL, health VARCHAR(16) NOT NULL, last_error VARCHAR(64), updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3), CHECK(available>=0 AND available<=initial_stock), CHECK(health IN ('TRUSTED','LAGGING','UNTRUSTED','REBUILDING'))) ENGINE=InnoDB");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS phase33_orders (run_id CHAR(36) NOT NULL, request_id VARCHAR(64) NOT NULL, status VARCHAR(16) NOT NULL, PRIMARY KEY(run_id,request_id), FOREIGN KEY(run_id) REFERENCES phase33_inventory(run_id), CHECK(status IN ('CONFIRMED','CANCELLED'))) ENGINE=InnoDB");
        }
        try(var in=ShadowRecoveryLabIT.class.getResourceAsStream("/shadow-lab/cas.lua")){lua=new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);}
        client=RedisClient.create("redis://127.0.0.1:6384/0");client.setDefaultTimeout(Duration.ofSeconds(2));awaitRedis();
    }
    @AfterAll static void end(){if(client!=null)client.shutdown();}
    static void awaitRedis() throws Exception {long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);Exception last=null;while(System.nanoTime()<until){try(var c=client.connect()){if("PONG".equals(c.sync().ping()))return;}catch(Exception e){last=e;}Thread.sleep(150);}throw new IllegalStateException("redis not ready",last);}
    static void docker(String action) throws Exception {var p=new ProcessBuilder("docker","compose","-f","../infra/compose.redis-recovery-lab.yaml",action).redirectErrorStream(true).start();if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly();throw new TimeoutException(action);}String out=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8);System.out.println("DOCKER "+action+" exit="+p.exitValue()+" "+out.replace('\n',' '));assertEquals(0,p.exitValue());}
    // Deliberately close the receiving side after transmitting EVAL. No result is consumed.
    static void sendAndDropReply(String id,State s) throws Exception {
        var args=List.of("EVAL",lua,"1",key(id,s.epoch()),"UPDATE",id,""+s.epoch(),""+s.version(),""+s.available());
        try(var socket=new java.net.Socket("127.0.0.1",6384)) {
            socket.setSoTimeout(2000);var out=socket.getOutputStream();
            out.write(("*"+args.size()+"\r\n").getBytes(StandardCharsets.UTF_8));
            for(String arg:args){byte[] b=arg.getBytes(StandardCharsets.UTF_8);out.write(("$"+b.length+"\r\n").getBytes(StandardCharsets.UTF_8));out.write(b);out.write("\r\n".getBytes(StandardCharsets.UTF_8));}
            out.flush();socket.shutdownInput();
        }
    }
    static class Lab implements AutoCloseable {
        final String id=UUID.randomUUID().toString();
        Lab() throws Exception {try(var c=db()){sql(c,"INSERT INTO phase33_inventory(run_id,initial_stock,available,version,epoch,dirty,verified,health) VALUES (?,10,10,0,1,1,-1,'LAGGING')",id);}try(var c=db()){assertEquals("APPLIED",cas(id,read(c,id,false),"INIT"));}}
        State state() throws Exception{try(var c=db()){return read(c,id,false);}}
        void buy(String request,boolean rollback) throws Exception {try(var c=db()){c.setAutoCommit(false);try{assertEquals(1,sql(c,"UPDATE phase33_inventory SET available=available-1,version=version+1,dirty=1,health=IF(health='TRUSTED','LAGGING',health) WHERE run_id=? AND available>0",id));sql(c,"INSERT INTO phase33_orders VALUES (?,?,'CONFIRMED')",id,request);if(rollback)c.rollback();else c.commit();}catch(Exception e){c.rollback();throw e;}}}
        void cancel(String request) throws Exception {try(var c=db()){c.setAutoCommit(false);try{read(c,id,true);assertEquals(1,sql(c,"UPDATE phase33_orders SET status='CANCELLED' WHERE run_id=? AND request_id=? AND status='CONFIRMED'",id,request));sql(c,"UPDATE phase33_inventory SET available=available+1,version=version+1,dirty=1,health=IF(health='TRUSTED','LAGGING',health) WHERE run_id=?",id);c.commit();}catch(Exception e){c.rollback();throw e;}}}
        void audit(String tag,boolean redisAvailable) throws Exception {try(var c=db()){State s=read(c,id,false);long orders;try(var p=c.prepareStatement("SELECT COUNT(*) FROM phase33_orders WHERE run_id=? AND status='CONFIRMED'")){p.setString(1,id);try(var r=p.executeQuery()){assertTrue(r.next());orders=r.getLong(1);}}assertEquals(s.initial(),s.available()+orders);Map<String,String> h=redisAvailable?redis(id,s.epoch()):Map.of();System.out.printf("AUDIT %s run=%s initial=%d available=%d active=%d version=%d epoch=%d dirty=%s verified=%d health=%s redis=%s%n",tag,id,s.initial(),s.available(),orders,s.version(),s.epoch(),s.dirty(),s.verified(),s.health(),h);}}
        public void close() throws Exception {try(var c=db()){c.setAutoCommit(false);sql(c,"DELETE FROM phase33_orders WHERE run_id=?",id);sql(c,"DELETE FROM phase33_inventory WHERE run_id=?",id);c.commit();}try(var c=client.connect()){c.sync().del(key(id,1));assertEquals(0L,c.sync().exists(key(id,1)));}}
    }
    /** One MySQL row lock serializes experimental workers and status changes; bounded Redis timeout. */
    static class ShadowRecoveryWorker {
        List<String> scan() throws Exception {try(var c=db();var p=c.prepareStatement("SELECT run_id FROM phase33_inventory WHERE dirty=1 AND health='LAGGING' ORDER BY run_id LIMIT 100");var r=p.executeQuery()){var ids=new ArrayList<String>();while(r.next())ids.add(r.getString(1));return ids;}}
        String run(String id) throws Exception {try(var c=db()){c.setAutoCommit(false);try{
            State s=read(c,id,true);if(s.health().equals("UNTRUSTED")||s.health().equals("REBUILDING")){c.commit();return "BLOCKED";}
            String outcome;Map<String,String> h;
            try {
                Map<String,String> before=redis(id,s.epoch());
                long observed;
                try {observed=Long.parseLong(before.get("version"));}catch(Exception bad){observed=-1;}
                if(!id.equals(before.get("object")) || !Long.toString(s.epoch()).equals(before.get("epoch")) || observed < s.verified() || observed > s.version() || !"APPLIED".equals(before.get("syncStatus"))) {sql(c,"UPDATE phase33_inventory SET dirty=1,health='UNTRUSTED',last_error='PREFLIGHT' WHERE run_id=?",id);c.commit();return "UNTRUSTED";}
                outcome=cas(id,s,"UPDATE");
                h=(outcome.equals("APPLIED")||outcome.equals("ALREADY_APPLIED"))?redis(id,s.epoch()):Map.of();
            }catch(Exception e){sql(c,"UPDATE phase33_inventory SET dirty=1,health='LAGGING',last_error='UNKNOWN_REDIS' WHERE run_id=?",id);c.commit();return "UNKNOWN";}
            if(outcome.equals("APPLIED")||outcome.equals("ALREADY_APPLIED")){if(!valid(h,id,s)){sql(c,"UPDATE phase33_inventory SET dirty=1,health='UNTRUSTED',last_error='VERIFY' WHERE run_id=?",id);c.commit();return "UNTRUSTED";}
                assertEquals(1,sql(c,"UPDATE phase33_inventory SET dirty=0,verified=?,health='TRUSTED',last_error=NULL WHERE run_id=? AND version=? AND epoch=?",s.version(),id,s.version(),s.epoch()));c.commit();return outcome;}
            sql(c,"UPDATE phase33_inventory SET dirty=1,health='UNTRUSTED',last_error=? WHERE run_id=?",outcome,id);c.commit();return outcome;
        }catch(Exception e){c.rollback();throw e;}}}
    }
    static boolean valid(Map<String,String> h,String id,State s){return id.equals(h.get("object"))&&Long.toString(s.epoch()).equals(h.get("epoch"))&&Long.toString(s.version()).equals(h.get("version"))&&Integer.toString(s.available()).equals(h.get("available"))&&"APPLIED".equals(h.get("syncStatus"));}
    /** Read-only from Redis; health transition is persisted only while locking the authoritative row. */
    static class ShadowReconciler {
        String inspect(String id) throws Exception {try(var c=db()){c.setAutoCommit(false);try{State s=read(c,id,true);if(s.dirty()){c.commit();return "PENDING";}Map<String,String> h;try{h=redis(id,s.epoch());}catch(Exception e){sql(c,"UPDATE phase33_inventory SET health='UNTRUSTED',last_error='REDIS_UNAVAILABLE' WHERE run_id=?",id);c.commit();return "UNKNOWN";}if(!valid(h,id,s)||s.verified()!=s.version()){sql(c,"UPDATE phase33_inventory SET dirty=1,health='UNTRUSTED',last_error='RECONCILE' WHERE run_id=?",id);c.commit();return "MISMATCH";}String result=s.health().equals("TRUSTED")?"MATCH":"BLOCKED";c.commit();return result;}catch(Exception e){c.rollback();throw e;}}}
    }
    @Test void faultMatrix() throws Exception {for(int round=1;round<=3;round++){
        try(var l=new Lab()){
            var worker=new ShadowRecoveryWorker();var recon=new ShadowReconciler();assertTrue(worker.scan().contains(l.id));assertEquals("ALREADY_APPLIED",worker.run(l.id));assertEquals("MATCH",recon.inspect(l.id));l.audit("F01/"+round,true);
            l.buy("first",false);State old=l.state();l.buy("second",false);try(var c=db()){assertEquals(0,sql(c,"UPDATE phase33_inventory SET dirty=0 WHERE run_id=? AND version=? AND epoch=?",l.id,old.version(),old.epoch()));}l.audit("F06/"+round,true);
            assertEquals("APPLIED",worker.run(l.id));assertEquals("ALREADY_APPLIED",worker.run(l.id));l.audit("F05/"+round,true);assertEquals("STALE_VERSION",cas(l.id,old,"UPDATE"));l.audit("F08/"+round,true);
            l.buy("rolledback",true);assertEquals(2,l.state().version());l.audit("F18/"+round,true);
            var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var go=new CountDownLatch(1);try{var a=pool.submit(()->{ready.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();l.buy("third",false);return null;});var b=pool.submit(()->{ready.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();l.cancel("first");return null;});assertTrue(ready.await(10,TimeUnit.SECONDS));go.countDown();a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);}finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}assertEquals("APPLIED",worker.run(l.id));l.audit("F19/"+round,true);
            try {docker("stop");l.buy("offline",false);assertTrue(worker.scan().contains(l.id));assertEquals("UNKNOWN",worker.run(l.id));assertTrue(l.state().dirty());l.audit("F02/"+round,false);} finally {docker("start");awaitRedis();}
            assertTrue(new ShadowRecoveryWorker().scan().contains(l.id));assertEquals("APPLIED",new ShadowRecoveryWorker().run(l.id));assertEquals("MATCH",recon.inspect(l.id));l.audit("F03/"+round,true);
            try(var r=client.connect()){r.sync().hset(key(l.id,1),"available","0");}assertEquals("MISMATCH",recon.inspect(l.id));assertEquals("UNTRUSTED",l.state().health());assertEquals("BLOCKED",worker.run(l.id));l.audit("F14/"+round,true);
        }
        try(var l=new Lab()) {var w=new ShadowRecoveryWorker();var r=new ShadowReconciler();assertEquals("ALREADY_APPLIED",w.run(l.id));l.buy("race",false);var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var go=new CountDownLatch(1);try {
            var a=pool.submit(()->{ready.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();return w.run(l.id);});
            var b=pool.submit(()->{ready.countDown();if(!go.await(10,TimeUnit.SECONDS))throw new TimeoutException();return r.inspect(l.id);});
            assertTrue(ready.await(10,TimeUnit.SECONDS));go.countDown();assertEquals("APPLIED",a.get(20,TimeUnit.SECONDS));assertTrue(List.of("PENDING","MATCH").contains(b.get(20,TimeUnit.SECONDS)));assertEquals("MATCH",r.inspect(l.id));l.audit("F17/"+round,true);
        }finally{go.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}}
        try(var l=new Lab()){var w=new ShadowRecoveryWorker();assertEquals("ALREADY_APPLIED",w.run(l.id));l.buy("unknown",false);State pending=l.state();sendAndDropReply(l.id,pending);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!valid(redis(l.id,1),l.id,pending)&&System.nanoTime()<deadline)Thread.yield();assertTrue(valid(redis(l.id,1),l.id,pending));assertTrue(l.state().dirty());assertEquals("ALREADY_APPLIED",w.run(l.id));l.audit("F04/"+round,true);}
        try(var l=new Lab()){var w=new ShadowRecoveryWorker();var r=new ShadowReconciler();assertEquals("ALREADY_APPLIED",w.run(l.id));try(var c=client.connect()){c.sync().del(key(l.id,1));}assertEquals("MISMATCH",r.inspect(l.id));assertEquals("UNTRUSTED",l.state().health());assertEquals("BLOCKED",w.run(l.id));l.audit("F13/"+round,true);}
        try(var l=new Lab()){var w=new ShadowRecoveryWorker();var r=new ShadowReconciler();assertEquals("ALREADY_APPLIED",w.run(l.id));l.buy("a",false);assertEquals("APPLIED",w.run(l.id));try(var c=client.connect()){c.sync().hset(key(l.id,1),"version","0");c.sync().hset(key(l.id,1),"available","10");}assertEquals("UNTRUSTED",w.run(l.id));assertEquals("PENDING",r.inspect(l.id));assertEquals("UNTRUSTED",l.state().health());l.audit("F15/"+round,true);}
    }}
}
