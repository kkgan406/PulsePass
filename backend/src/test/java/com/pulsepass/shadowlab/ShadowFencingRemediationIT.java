package com.pulsepass.shadowlab;

import static org.junit.jupiter.api.Assertions.*;
import io.lettuce.core.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/** Test-only fencing/rebuild protocol; authoritative publication pointer is always MySQL. */
public class ShadowFencingRemediationIT {
    static String url,user,password,lua; static RedisClient redis;
    record State(int available,long version,long epoch,String token,String health,long verified) {}
    static Connection db() throws SQLException{return DriverManager.getConnection(url,user,password);}
    static int sql(Connection c,String text,Object... args) throws SQLException{try(var p=c.prepareStatement(text)){for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);return p.executeUpdate();}}
    static State get(Connection c,String id,boolean lock) throws SQLException{try(var p=c.prepareStatement("SELECT available,version,epoch,token,health,verified FROM phase33r_control WHERE run_id=?"+(lock?" FOR UPDATE":""))){p.setString(1,id);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("missing control");return new State(r.getInt(1),r.getLong(2),r.getLong(3),r.getString(4),r.getString(5),r.getLong(6));}}}
    static String key(String id,State s){return "pulsepass:fencing:lab:{"+id+"}:"+s.epoch()+":"+s.token();}
    static String cas(String id,State s,String mode){try(var c=redis.connect()){return c.sync().eval(lua,ScriptOutputType.VALUE,new String[]{key(id,s)},mode,id,""+s.epoch(),""+s.version(),""+s.available());}}
    static Map<String,String> hash(String id,State s){try(var c=redis.connect()){return c.sync().hgetall(key(id,s));}}
    static boolean matches(String id,State s,Map<String,String> h){return id.equals(h.get("object"))&&Long.toString(s.epoch()).equals(h.get("epoch"))&&Long.toString(s.version()).equals(h.get("version"))&&Integer.toString(s.available()).equals(h.get("available"))&&"APPLIED".equals(h.get("syncStatus"));}
    static void configure() throws Exception{
        url=System.getenv("BENCH_DB_URL");user=System.getenv("BENCH_DB_USERNAME");password=System.getenv("BENCH_DB_PASSWORD");
        if(url==null||!url.matches("jdbc:mysql://(localhost|127\\.0\\.0\\.1):[0-9]+/pulsepass_bench(?:\\?.*)?")||user==null||password==null)throw new IllegalStateException("isolated local pulsepass_bench required");
        try(var c=db();var p=c.prepareStatement("SELECT DATABASE(),VERSION()");var r=p.executeQuery()){assertTrue(r.next());assertEquals("pulsepass_bench",r.getString(1));assertTrue(r.getString(2).startsWith("8.4.7"));}
        try(var c=db();var p=c.createStatement()){p.executeUpdate("CREATE TABLE IF NOT EXISTS phase33r_control (run_id CHAR(36) PRIMARY KEY, initial_stock INT NOT NULL, available INT NOT NULL, version BIGINT NOT NULL, epoch BIGINT NOT NULL, token CHAR(36) NOT NULL, health VARCHAR(16) NOT NULL, verified BIGINT NOT NULL, CHECK(available>=0 AND available<=initial_stock), CHECK(health IN ('UNTRUSTED','REBUILDING','TRUSTED'))) ENGINE=InnoDB");}
        try(var in=ShadowFencingRemediationIT.class.getResourceAsStream("/shadow-lab/cas.lua")){lua=new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8);}
        redis=RedisClient.create("redis://127.0.0.1:6384/0");redis.setDefaultTimeout(Duration.ofSeconds(3));try(var c=redis.connect()){assertEquals("PONG",c.sync().ping());}
    }
    @BeforeAll static void setup() throws Exception{configure();}
    @AfterAll static void end(){if(redis!=null)redis.shutdown();}
    static State claim(String id) throws Exception {try(var c=db()){c.setAutoCommit(false);try{State old=get(c,id,true);String token=UUID.randomUUID().toString();sql(c,"UPDATE phase33r_control SET epoch=epoch+1,token=?,health='REBUILDING',verified=-1 WHERE run_id=?",token,id);State next=get(c,id,false);c.commit();return next;}catch(Exception e){c.rollback();throw e;}}}
    static String build(String id,State candidate){return cas(id,candidate,"INIT");}
    static String publish(String id,State claim) throws Exception {return publish(id,claim,()->null);}
    static String publish(String id,State claim,Callable<Void> beforeCommit) throws Exception {try(var c=db()){c.setAutoCommit(false);try{State now=get(c,id,true);if(now.epoch()==claim.epoch()&&now.token().equals(claim.token())&&now.health().equals("TRUSTED")&&now.verified()==now.version()&&matches(id,now,hash(id,now))){c.commit();return "ALREADY_PUBLISHED";}if(now.epoch()!=claim.epoch()||!now.token().equals(claim.token())||!now.health().equals("REBUILDING")){c.commit();return "FENCED";}
        String result=cas(id,now,"UPDATE");if(!result.equals("APPLIED")&&!result.equals("ALREADY_APPLIED")){c.commit();return result;}
        if(!matches(id,now,hash(id,now))){c.commit();return "INVALID";}
        beforeCommit.call();
        assertEquals(1,sql(c,"UPDATE phase33r_control SET health='TRUSTED',verified=? WHERE run_id=? AND epoch=? AND token=? AND version=? AND health='REBUILDING'",now.version(),id,now.epoch(),now.token(),now.version()));c.commit();return "PUBLISHED";
    }catch(Exception e){c.rollback();throw e;}}}
    static String checkedRead(String id) throws Exception{try(var c=db()){c.setAutoCommit(false);try{State s=get(c,id,true);if(!s.health().equals("TRUSTED")||s.verified()!=s.version()){c.commit();return "BLOCKED";}try{if(!matches(id,s,hash(id,s))){sql(c,"UPDATE phase33r_control SET health='UNTRUSTED' WHERE run_id=?",id);c.commit();return "BLOCKED";}}catch(Exception e){sql(c,"UPDATE phase33r_control SET health='UNTRUSTED' WHERE run_id=?",id);c.commit();return "BLOCKED";}c.commit();return "MATCH";}catch(Exception e){c.rollback();throw e;}}}
    static void buy(String id) throws Exception{try(var c=db()){assertEquals(1,sql(c,"UPDATE phase33r_control SET available=available-1,version=version+1,health=IF(health='TRUSTED','UNTRUSTED',health) WHERE run_id=? AND available>0",id));}}
    static class Run implements AutoCloseable{final String id=UUID.randomUUID().toString(); final List<State> states=new ArrayList<>();Run() throws Exception{try(var c=db()){sql(c,"INSERT INTO phase33r_control VALUES (?,10,10,0,0,?,'UNTRUSTED',-1)",id,UUID.randomUUID().toString());}}State claim() throws Exception{State s=ShadowFencingRemediationIT.claim(id);states.add(s);return s;}State get() throws Exception{try(var c=db()){return ShadowFencingRemediationIT.get(c,id,false);}}void audit(String label) throws Exception{State s=get();System.out.printf("AUDIT %s run=%s available=%d version=%d epoch=%d token=%s health=%s verified=%d redis=%s%n",label,id,s.available(),s.version(),s.epoch(),s.token(),s.health(),s.verified(),hash(id,s));}
        public void close() throws Exception{try(var c=db()){sql(c,"DELETE FROM phase33r_control WHERE run_id=?",id);}try(var c=redis.connect()){for(State s:states)c.sync().del(key(id,s));}}
    }
    // Worker subprocess pauses at explicit checkpoints; replacement claims a new epoch.
    public static void main(String[] args) throws Exception {configure();try{String mode=args[0],id=args[1];State s=claim(id);if(mode.equals("candidate")||mode.equals("publication")){System.out.println("CANDIDATE_KEY "+s.epoch()+" "+s.token());System.out.flush();if(!build(id,s).equals("APPLIED"))throw new IllegalStateException("build");}if(mode.equals("publication")){publish(id,s,()->{System.out.println("CHECKPOINT publication pid="+ProcessHandle.current().pid()+" epoch="+s.epoch()+" token="+s.token());System.out.flush();new CountDownLatch(1).await();return null;});throw new IllegalStateException("checkpoint unexpectedly resumed");}if(mode.equals("resume")){if(!build(id,s).equals("APPLIED")||!publish(id,s).equals("PUBLISHED"))throw new IllegalStateException("resume");System.out.println("RESUMED pid="+ProcessHandle.current().pid()+" epoch="+s.epoch()+" token="+s.token());return;}System.out.println("CHECKPOINT "+mode+" pid="+ProcessHandle.current().pid()+" epoch="+s.epoch()+" token="+s.token());System.out.flush();new CountDownLatch(1).await();}finally{redis.shutdown();}}
    static Process child(String mode,String id) throws Exception {String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));return new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-cp",cp,ShadowFencingRemediationIT.class.getName(),mode,id).redirectErrorStream(true).start();}
    static String line(Process p,String prefix) throws Exception {var pool=Executors.newSingleThreadExecutor();try{var f=pool.submit(()->{var r=p.inputReader();String x;while((x=r.readLine())!=null){if(x.startsWith(prefix))return x;}throw new IllegalStateException("missing "+prefix);});return f.get(30,TimeUnit.SECONDS);}finally{pool.shutdownNow();}}
    @Test void fencingAndConcurrentRebuild() throws Exception {for(int round=1;round<=3;round++)try(var r=new Run()){
        State old=r.claim();assertEquals("APPLIED",build(r.id,old));
        var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var gate=new CountDownLatch(1);State a,b;try{var x=pool.submit(()->{ready.countDown();assertTrue(gate.await(10,TimeUnit.SECONDS));return claim(r.id);});var y=pool.submit(()->{ready.countDown();assertTrue(gate.await(10,TimeUnit.SECONDS));return claim(r.id);});assertTrue(ready.await(10,TimeUnit.SECONDS));gate.countDown();a=x.get(20,TimeUnit.SECONDS);b=y.get(20,TimeUnit.SECONDS);r.states.add(a);r.states.add(b);}finally{gate.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
        State winner=a.epoch()>b.epoch()?a:b,loser=a.epoch()>b.epoch()?b:a;assertEquals("APPLIED",build(r.id,winner));buy(r.id);assertEquals("PUBLISHED",publish(r.id,winner));assertEquals("ALREADY_PUBLISHED",publish(r.id,winner));assertEquals("FENCED",publish(r.id,loser));assertEquals("FENCED",publish(r.id,old));
        try(var c=redis.connect()){c.sync().del(key(r.id,old));}assertEquals("APPLIED",build(r.id,old));State delayedUpdate=new State(9,1,old.epoch(),old.token(),old.health(),old.verified());assertEquals("APPLIED",cas(r.id,delayedUpdate,"UPDATE"));assertEquals("MATCH",checkedRead(r.id));assertEquals(9,r.get().available());r.audit("F09-F12-F16/"+round);
        try(var c=redis.connect()){c.sync().del(key(r.id,old),key(r.id,winner));}assertEquals("APPLIED",build(r.id,old));assertEquals("BLOCKED",checkedRead(r.id));assertEquals("UNTRUSTED",r.get().health());State replacement=r.claim();assertEquals("APPLIED",build(r.id,replacement));assertEquals("PUBLISHED",publish(r.id,replacement));assertEquals("MATCH",checkedRead(r.id));r.audit("F10-all-keys-lost/"+round);
    }}
    @Test void redisFailsDuringRebuild() throws Exception {for(int round=1;round<=3;round++)try(var r=new Run()){
        State candidate=r.claim();assertEquals("APPLIED",build(r.id,candidate));
        try {ShadowRecoveryLabIT.docker("stop");assertThrows(Exception.class,()->publish(r.id,candidate));assertEquals("REBUILDING",r.get().health());}
        finally {ShadowRecoveryLabIT.docker("start");long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);boolean ok=false;while(System.nanoTime()<deadline){try(var c=redis.connect()){if("PONG".equals(c.sync().ping())){ok=true;break;}}catch(Exception e){Thread.sleep(100);}}assertTrue(ok);}
        State replacement=r.claim();assertEquals("APPLIED",build(r.id,replacement));assertEquals("PUBLISHED",publish(r.id,replacement));assertEquals("FENCED",publish(r.id,candidate));assertEquals("MATCH",checkedRead(r.id));r.audit("F20/"+round);
    }}
    @Test void processCrashRecovery() throws Exception{for(int round=1;round<=3;round++)for(String point:List.of("claim","candidate","publication"))try(var r=new Run()){
        Process p=child(point,r.id);try{String checkpoint=line(p,"CHECKPOINT ");State before=r.get();r.states.add(before);System.out.println("CHILD "+checkpoint);p.destroyForcibly();assertTrue(p.waitFor(20,TimeUnit.SECONDS));System.out.println("KILLED pid="+p.pid()+" exit="+p.exitValue()+" point="+point);assertEquals("REBUILDING",r.get().health());assertEquals("BLOCKED",checkedRead(r.id));}finally{if(p.isAlive())p.destroyForcibly();}
        Process resumed=child("resume",r.id);String result=line(resumed,"RESUMED ");assertTrue(resumed.waitFor(30,TimeUnit.SECONDS));assertEquals(0,resumed.exitValue());State now=r.get();r.states.add(now);System.out.println("CHILD "+result+" exit="+resumed.exitValue());assertEquals("MATCH",checkedRead(r.id));r.audit("F07-"+point+"/"+round);
    }}
}
