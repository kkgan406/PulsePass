package com.pulsepass.outboxlab;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class ReliableOrderEventsIT {
    static final OutboxLab.Hook NONE=new OutboxLab.Hook(){};
    @BeforeAll static void setup() throws Exception {OutboxLab.init();try(var b=OutboxLab.broker(5673)){System.out.println("PHASE43 BROKER version="+b.getServerProperties().get("version"));assertEquals("3.13.7",b.getServerProperties().get("version").toString());}}
    static long count(String sql,Object... args)throws Exception{try(var c=OutboxLab.db()){return OutboxLab.count(c,sql,args);}}
    static void audit(OutboxLab lab,int initial,int available,int active,int events,int consumed)throws Exception{
        long total=count("SELECT initial_stock FROM phase43_inventory WHERE run_id=?",lab.run),left=count("SELECT available FROM phase43_inventory WHERE run_id=?",lab.run),orders=count("SELECT COUNT(*) FROM phase43_orders WHERE run_id=? AND status='CONFIRMED'",lab.run),out=count("SELECT COUNT(*) FROM phase43_outbox WHERE run_id=?",lab.run),dedup=count("SELECT COUNT(*) FROM phase43_consumed_events WHERE run_id=? AND consumer_name='audit-v1'",lab.run),effects=count("SELECT COUNT(*) FROM phase43_audit_events WHERE run_id=? AND consumer_name='audit-v1'",lab.run);
        assertEquals(initial,total);assertEquals(available,left);assertEquals(active,orders);assertEquals(events,out);assertEquals(consumed,dedup);assertEquals(dedup,effects);assertEquals(total,left+orders);
        System.out.printf("PHASE43 AUDIT run=%s initial=%d available=%d active=%d outbox=%d consumed=%d effects=%d queue=%d dlq=%d%n",lab.run,total,left,orders,out,dedup,effects,lab.queueCount(false),lab.queueCount(true));
    }
    @Test void atomicReplayCancellationAndOutOfOrder() throws Exception {
        var lab=OutboxLab.create(2);String request=UUID.randomUUID().toString();var first=lab.buy(request,false);assertEquals(first,lab.buy(request,false));lab.buy(UUID.randomUUID().toString(),true);audit(lab,2,1,1,1,0);
        lab.cancel(first.id());var second=lab.buy(UUID.randomUUID().toString(),false);assertNotEquals(first.id(),second.id());audit(lab,2,1,1,3,0);
        List<String[]> rows=new ArrayList<>();try(var c=OutboxLab.db();var p=c.prepareStatement("SELECT event_id,payload FROM phase43_outbox WHERE run_id=? ORDER BY event_type ASC,event_id DESC")){p.setString(1,lab.run);try(var r=p.executeQuery()){while(r.next())rows.add(new String[]{r.getString(1),r.getString(2)});}}
        assertEquals("ORDER_CANCELLED",OutboxLab.JSON.readTree(rows.getFirst()[1]).get("eventType").asText());
        for(var row:rows)lab.raw(row[1].getBytes(StandardCharsets.UTF_8),row[0]);
        for(int i=0;i<3;i++)assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,2,1,1,3,3);
        assertEquals(1,count("SELECT COUNT(*) FROM phase43_orders WHERE run_id=? AND status='CANCELLED'",lab.run));assertEquals(0,count("SELECT COUNT(*) FROM phase43_outbox o LEFT JOIN phase43_audit_events a ON o.event_id=a.event_id AND a.consumer_name='audit-v1' WHERE o.run_id=? AND a.event_id IS NULL",lab.run));
    }
    @Test void unroutableConfirmDoesNotMarkPublished() throws Exception {
        var lab=OutboxLab.create(1);var order=lab.buy(UUID.randomUUID().toString(),false);
        try(var b=OutboxLab.broker(5673);var ch=b.createChannel()){ch.queueUnbind(lab.queue,lab.exchange,"event");}
        assertThrows(Exception.class,()->lab.publish(5673,false));assertEquals(1,count("SELECT COUNT(*) FROM phase43_outbox WHERE event_id=? AND state='PENDING'",order.eventId()));assertEquals(0,lab.queueCount(false));
        try(var b=OutboxLab.broker(5673);var ch=b.createChannel()){ch.queueBind(lab.queue,lab.exchange,"event");}
        assertTrue(lab.publish(5673,false));assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,1,0,1,1,1);
        System.out.printf("PHASE43 UNROUTABLE run=%s returned=true published_before_rebind=false%n",lab.run);
    }
    @Test void confirmLostAndDuplicateConsumption() throws Exception {
        var lab=OutboxLab.create(1);var order=lab.buy(UUID.randomUUID().toString(),false);
        try(var proxy=new ConfirmDropProxy()) {
            assertThrows(Exception.class,()->lab.publish(proxy.port(),false));assertTrue(proxy.dropped.await(10,TimeUnit.SECONDS));assertNull(proxy.failure);
            assertEquals(1,lab.queueCount(false));assertEquals(1,count("SELECT COUNT(*) FROM phase43_outbox WHERE event_id=? AND state='PENDING'",order.eventId()));
            assertTrue(lab.publish(5673,false));assertEquals(2,lab.queueCount(false));System.out.printf("PHASE43 CONFIRM_LOSS run=%s event=%s broker_ack_dropped=true retry_queue=2%n",lab.run,order.eventId());
        }
        assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));assertEquals("DUPLICATE",lab.consume("audit-v1",NONE,false,false));audit(lab,1,0,1,1,1);
    }
    static void docker(String... args)throws Exception{var cmd=new ArrayList<String>();cmd.add("docker");cmd.addAll(List.of(args));var p=new ProcessBuilder(cmd).redirectErrorStream(true).start();assertTrue(p.waitFor(30,TimeUnit.SECONDS));String out=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();System.out.printf("PHASE43 DOCKER command=%s exit=%d output=%s%n",String.join(" ",args),p.exitValue(),out);assertEquals(0,p.exitValue());}
    static void waitBroker()throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);Exception last=null;while(System.nanoTime()<end){try(var c=OutboxLab.broker(5673)){return;}catch(Exception e){last=e;new CountDownLatch(1).await(250,TimeUnit.MILLISECONDS);}}throw new IllegalStateException("broker did not start",last);}
    @Test void actualBrokerUnavailableAndDurableRestart() throws Exception {
        var lab=OutboxLab.create(1);var order=lab.buy(UUID.randomUUID().toString(),false);String name="pulsepass-phase43-mq-rabbitmq-1";
        try {docker("stop","-t","10",name);assertThrows(Exception.class,()->lab.publish(5673,false));assertEquals(1,count("SELECT COUNT(*) FROM phase43_outbox WHERE event_id=? AND state='PENDING'",order.eventId()));}
        finally {docker("start",name);waitBroker();}
        assertTrue(lab.publish(5673,false));assertEquals(1,lab.queueCount(false));
        try {docker("stop","-t","10",name);}finally{docker("start",name);waitBroker();}
        assertEquals(1,lab.queueCount(false));assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,1,0,1,1,1);
    }
    static Process child(String run,String mode)throws Exception{String java=Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));return new ProcessBuilder(java,"-cp",cp,OutboxLabChild.class.getName(),run,mode).redirectErrorStream(true).start();}
    static String line(Process p)throws Exception{var pool=Executors.newSingleThreadExecutor();try{return pool.submit(()->new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8)).readLine()).get(20,TimeUnit.SECONDS);}finally{pool.shutdownNow();}}
    static String completed(Process p)throws Exception{try{assertTrue(p.waitFor(30,TimeUnit.SECONDS));String output=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();System.out.printf("PHASE43 CHILD pid=%d exit=%d result=%s%n",p.pid(),p.exitValue(),output);assertEquals(0,p.exitValue());return output;}finally{if(p.isAlive()){p.destroyForcibly();p.waitFor(10,TimeUnit.SECONDS);}}}
    static void waitCondition(Callable<Boolean> check)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<end){if(check.call())return;new CountDownLatch(1).await(100,TimeUnit.MILLISECONDS);}throw new TimeoutException("condition");}
    static void killAt(Process p,String expected)throws Exception{try{String s=line(p);assertEquals(expected,s);long pid=p.pid();p.destroyForcibly();assertTrue(p.waitFor(10,TimeUnit.SECONDS));System.out.printf("PHASE43 KILLED pid=%d exit=%d checkpoint=%s%n",pid,p.exitValue(),expected);}finally{if(p.isAlive())p.destroyForcibly();}}
    @Test void publisherProcessCrashAndLeaseRecovery() throws Exception {
        var lab=OutboxLab.create(1);var order=lab.buy(UUID.randomUUID().toString(),false);var p=child(lab.run,"claim");killAt(p,"READY CLAIM event="+order.eventId());
        waitCondition(()->count("SELECT COUNT(*) FROM phase43_outbox WHERE event_id=? AND state='PUBLISHING' AND lease_until<UTC_TIMESTAMP(3)",order.eventId())==1);
        assertTrue(completed(child(lab.run,"publish")).contains("RESULT PUBLISH true"));assertEquals(1,lab.queueCount(false));assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,1,0,1,1,1);
    }
    @Test void consumerProcessesCrashBeforeCommitAndBeforeAck() throws Exception {
        for(String point:List.of("before","after")) {
            var lab=OutboxLab.create(1);lab.buy(UUID.randomUUID().toString(),false);assertTrue(lab.publish(5673,false));var p=child(lab.run,point);killAt(p,point.equals("before")?"READY BEFORE_COMMIT":"READY AFTER_COMMIT");
            waitCondition(()->lab.queueCount(false)==1);assertEquals(point.equals("before")?0:1,count("SELECT COUNT(*) FROM phase43_audit_events WHERE run_id=?",lab.run));
            String result=completed(child(lab.run,"consume"));assertTrue(result.contains(point.equals("before")?"RESULT CONSUME APPLIED":"RESULT CONSUME DUPLICATE"));audit(lab,1,0,1,1,1);
        }
    }
    @Test void parallelPublishersThreeRounds() throws Exception {
        for(int round=1;round<=3;round++){
            var lab=OutboxLab.create(6);for(int i=0;i<6;i++)lab.buy(UUID.randomUUID().toString(),false);var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var start=new CountDownLatch(1);
            try{List<Future<Integer>> fs=new ArrayList<>();for(int i=0;i<2;i++)fs.add(pool.submit(()->{ready.countDown();if(!start.await(10,TimeUnit.SECONDS))throw new TimeoutException();int n=0;while(lab.publish(5673,false))n++;return n;}));assertTrue(ready.await(10,TimeUnit.SECONDS));start.countDown();int sent=0;for(var f:fs)sent+=f.get(40,TimeUnit.SECONDS);assertEquals(6,sent);assertEquals(6,lab.queueCount(false));for(int i=0;i<6;i++)assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,6,0,6,6,6);System.out.printf("PHASE43 PARALLEL round=%d run=%s sent=%d%n",round,lab.run,sent);
            }finally{start.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
        }
    }
    @Test void expiredClaimsAreFencedAndRetriesBounded() throws Exception {
        var lab=OutboxLab.create(1);var order=lab.buy(UUID.randomUUID().toString(),false);var first=lab.claim();assertNotNull(first);
        try(var c=OutboxLab.db()){OutboxLab.exec(c,"UPDATE phase43_outbox SET lease_until=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 SECOND) WHERE event_id=?",order.eventId());}
        var second=lab.claim();assertNotNull(second);assertNotEquals(first.token(),second.token());assertThrows(IllegalStateException.class,()->lab.markPublished(first));lab.release(second);
        var third=lab.claim();assertNotNull(third);assertEquals(3,third.attempt());
        try(var c=OutboxLab.db()){OutboxLab.exec(c,"UPDATE phase43_outbox SET lease_until=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 1 SECOND) WHERE event_id=?",order.eventId());}
        assertNull(lab.claim());assertEquals(1,count("SELECT COUNT(*) FROM phase43_outbox WHERE event_id=? AND state='FAILED' AND attempts=3",order.eventId()));
        audit(lab,1,0,1,1,0);System.out.printf("PHASE43 FENCE run=%s stale_owner_rejected=true attempts=3 expired=FAILED%n",lab.run);
    }
    @Test void invalidBoundedFailureAndDatabaseUnavailable() throws Exception {
        var lab=OutboxLab.create(2);lab.raw("not-json".getBytes(StandardCharsets.UTF_8),UUID.randomUUID().toString());assertEquals("INVALID_DLQ",lab.consume("audit-v1",NONE,false,false));
        lab.buy(UUID.randomUUID().toString(),false);assertTrue(lab.publish(5673,false));assertEquals("RETRY",lab.consume("audit-v1",NONE,true,false));assertEquals("RETRY",lab.consume("audit-v1",NONE,true,false));assertEquals("FAILED_DLQ",lab.consume("audit-v1",NONE,true,false));assertEquals(2,lab.queueCount(true));
        lab.buy(UUID.randomUUID().toString(),false);assertTrue(lab.publish(5673,false));assertEquals("RETRY",lab.consume("audit-v1",NONE,false,true));assertEquals(0,count("SELECT COUNT(*) FROM phase43_consumed_events WHERE run_id=?",lab.run));assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));audit(lab,2,0,2,2,1);
    }
    @Test void backlogAndScopedRuns() throws Exception {
        var lab=OutboxLab.create(10);var other=OutboxLab.create(1);for(int i=0;i<10;i++){lab.buy(UUID.randomUUID().toString(),false);assertTrue(lab.publish(5673,false));}
        assertEquals(10,lab.queueCount(false));assertEquals(0,other.queueCount(false));long start=System.nanoTime();for(int i=0;i<10;i++)assertEquals("APPLIED",lab.consume("audit-v1",NONE,false,false));long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);audit(lab,10,0,10,10,10);audit(other,1,1,0,0,0);
        System.out.printf("PHASE43 BACKLOG run=%s initial=10 consumed=10 elapsed_ms=%d remaining=0%n",lab.run,elapsed);
    }
}
