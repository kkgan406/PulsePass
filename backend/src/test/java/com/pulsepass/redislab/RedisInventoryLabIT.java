package com.pulsepass.redislab;

import static org.junit.jupiter.api.Assertions.*;
import io.lettuce.core.*;
import io.lettuce.core.api.StatefulRedisConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/** Isolated correctness lab; never used by the production purchase path. */
class RedisInventoryLabIT {
    static RedisClient client; static String reserve, release;
    static String script(String name) throws Exception { try(var in=RedisInventoryLabIT.class.getResourceAsStream("/redis-lab/"+name+".lua")) { return new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8); } }
    @BeforeAll static void setup() throws Exception {
        client=RedisClient.create("redis://127.0.0.1:6383/0"); client.setDefaultTimeout(Duration.ofSeconds(5));
        reserve=script("reserve"); release=script("release");
        try(var c=client.connect()){ assertEquals("PONG",c.sync().ping()); System.out.println("REDIS "+c.sync().info("server").lines().filter(x->x.startsWith("redis_version:")).findFirst().orElse("unknown")); }
    }
    @AfterAll static void close(){ if(client!=null) client.shutdown(); }
    static class Run implements AutoCloseable {
        final String id=UUID.randomUUID().toString(), prefix="pulsepass:lab:{"+id+"}:", stock=prefix+"available", records=prefix+"reservations"; final int initial;
        final StatefulRedisConnection<String,String> c=client.connect();
        Run(int initial){this.initial=initial; c.sync().set(stock,Integer.toString(initial));}
        String call(String script,String request){ return c.sync().eval(script,ScriptOutputType.VALUE,new String[]{stock,records},request,Integer.toString(initial)); }
        String callNew(String script,String request){ try(var connection=client.connect()){return connection.sync().eval(script,ScriptOutputType.VALUE,new String[]{stock,records},request,Integer.toString(initial));} }
        void audit(String label) {
            String s=c.sync().get(stock); Map<String,String> states=c.sync().hgetall(records); long active=states.values().stream().filter("RESERVED"::equals).count();
            int n=Integer.parseInt(s); assertTrue(n>=0 && n<=initial); assertEquals(initial,n+active); assertTrue(states.values().stream().allMatch(v->v.equals("RESERVED")||v.equals("RELEASED")));
            System.out.printf("LAB %s run=%s initial=%d available=%d active=%d states=%s conserved=true%n",label,id,initial,n,active,states.size());
        }
        public void close(){ c.sync().del(stock,records); assertEquals(0L,c.sync().exists(stock,records)); c.close(); }
    }
    static List<String> concurrent(Run r, int count, java.util.function.IntFunction<String> request, String script) throws Exception {
        int threads=Math.min(count,20); var pool=Executors.newFixedThreadPool(threads); var ready=new CountDownLatch(threads); var start=new CountDownLatch(1); var futures=new ArrayList<Future<String>>();
        try { for(int i=0;i<count;i++){final int n=i; futures.add(pool.submit(()->{ready.countDown(); if(!start.await(15,TimeUnit.SECONDS)) throw new TimeoutException("start"); return r.callNew(script,request.apply(n));}));}
            assertTrue(ready.await(15,TimeUnit.SECONDS)); start.countDown(); var result=new ArrayList<String>(); for(var f:futures) result.add(f.get(30,TimeUnit.SECONDS)); return result;
        } finally {start.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(15,TimeUnit.SECONDS));}
    }
    static long count(List<String> values,String expected){return values.stream().filter(expected::equals).count();}
    @Test void matrix() throws Exception { for(int round=1;round<=3;round++) {
        try(var r=new Run(10)){assertEquals("RESERVED",r.call(reserve,"a"));r.audit("A/"+round);}
        try(var r=new Run(0)){assertEquals("SOLD_OUT",r.call(reserve,"b"));r.audit("B/"+round);}
        try(var r=new Run(10)){assertEquals("RESERVED",r.call(reserve,"c"));assertEquals("ALREADY_RESERVED",r.call(reserve,"c"));r.audit("C/"+round);}
        try(var r=new Run(10)){assertEquals("RESERVED",r.call(reserve,"d"));assertEquals("RELEASED",r.call(release,"d"));assertEquals("RELEASED",r.c.sync().hget(r.records,"d"));r.audit("D/"+round);assertEquals("ALREADY_RELEASED",r.call(release,"d"));r.audit("E/"+round);}
        try(var r=new Run(1)){var x=concurrent(r,2,i->"f"+i,reserve);assertEquals(1,count(x,"RESERVED"));assertEquals(1,count(x,"SOLD_OUT"));r.audit("F/"+round);System.out.println("RESULT F "+x);}
        try(var r=new Run(10)){var x=concurrent(r,100,i->"g"+i,reserve);assertEquals(10,count(x,"RESERVED"));assertEquals(90,count(x,"SOLD_OUT"));assertEquals(10,r.c.sync().hlen(r.records));r.audit("G/"+round);System.out.printf("RESULT G RESERVED=%d SOLD_OUT=%d type=%s%n",count(x,"RESERVED"),count(x,"SOLD_OUT"),x.getFirst().getClass().getName());}
        try(var r=new Run(10)){var x=concurrent(r,20,i->"same",reserve);assertEquals(1,count(x,"RESERVED"));assertEquals(19,count(x,"ALREADY_RESERVED"));r.audit("H/"+round);}
        try(var r=new Run(10)){assertEquals("RESERVED",r.call(reserve,"i"));var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);try{var a=pool.submit(()->{gate.await();return r.callNew(release,"i");});var b=pool.submit(()->{gate.await();return r.callNew(reserve,"i");});gate.countDown();assertEquals("RELEASED",a.get(30,TimeUnit.SECONDS));assertTrue(List.of("ALREADY_RESERVED","ALREADY_RELEASED").contains(b.get(30,TimeUnit.SECONDS)));}finally{pool.shutdownNow();assertTrue(pool.awaitTermination(15,TimeUnit.SECONDS));} assertEquals("ALREADY_RELEASED",r.call(reserve,"i"));r.audit("I/"+round);assertEquals("RESERVED",r.call(reserve,"new-id"));r.audit("I-new/"+round);}
        try(var r=new Run(10)){r.c.sync().del(r.stock);assertEquals("INVALID_STATE",r.call(reserve,"j"));assertNull(r.c.sync().hget(r.records,"j"));r.c.sync().set(r.stock,"bad");assertEquals("INVALID_STATE",r.call(reserve,"j"));assertEquals("bad",r.c.sync().get(r.stock));assertEquals(0,r.c.sync().hlen(r.records));r.c.sync().set(r.stock,"-1");assertEquals("INVALID_STATE",r.call(reserve,"j"));assertEquals("-1",r.c.sync().get(r.stock));r.c.sync().set(r.stock,"11");assertEquals("INVALID_STATE",r.call(release,"j"));assertEquals("11",r.c.sync().get(r.stock));r.c.sync().del(r.stock);r.c.sync().lpush(r.stock,"x");assertEquals("INVALID_STATE",r.call(reserve,"j"));r.c.sync().del(r.stock);r.c.sync().set(r.stock,"10");assertEquals("NOT_FOUND",r.call(release,"j"));assertEquals("INVALID_STATE",r.call(reserve,"bad id"));r.c.sync().hset(r.records,"j","BROKEN");assertEquals("INVALID_STATE",r.call(reserve,"j"));assertEquals("INVALID_STATE",r.call(release,"j"));assertEquals("10",r.c.sync().get(r.stock));assertEquals("BROKEN",r.c.sync().hget(r.records,"j"));System.out.println("LAB J/"+round+" missing/invalid stock, missing reservation, invalid request/state rejected; corrupt state retained");r.c.sync().hdel(r.records,"j");r.audit("J/"+round);}
    }}
}
