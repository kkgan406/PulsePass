package com.pulsepass.idempotency;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

class PurchaseIdempotencyLabIT {
    static PurchaseLab lab;
    static long base;
    static final Map<Long,String> runIds=new ConcurrentHashMap<>();
    static void sql(Connection c,String q,Object... a) throws SQLException { PurchaseLab.execute(c,q,a); }
    static long scalar(Connection c,String q,Object... a) throws SQLException {
        try(var p=c.prepareStatement(q)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("missing");return r.getLong(1);}}
    }
    static PurchaseLab.Request req(long user,String id,long activity,long ticket) { return new PurchaseLab.Request(user,id,activity,ticket,1); }
    @BeforeAll static void init() throws Exception {
        String url=System.getenv("BENCH_DB_URL"),user=System.getenv("BENCH_DB_USERNAME"),pass=System.getenv("BENCH_DB_PASSWORD");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_bench(?:\\?.*)?") || user==null || pass==null) throw new IllegalStateException("isolated local bench required");
        lab=new PurchaseLab(url,user,pass); base=1_000_000_000_000L+new java.security.SecureRandom().nextLong(8_000_000_000_000_000L);
        try(var c=lab.open();var s=c.createStatement()){
            try(var r=s.executeQuery("SELECT DATABASE(), VERSION()")){assertTrue(r.next());assertEquals("pulsepass_bench",r.getString(1));assertTrue(r.getString(2).startsWith("8.4.7"));System.out.println("PHASE40 DB "+r.getString(1)+" "+r.getString(2));}
            s.execute("CREATE TABLE IF NOT EXISTS phase40_activities (id BIGINT PRIMARY KEY) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase40_tickets (id BIGINT PRIMARY KEY,activity_id BIGINT NOT NULL,price DECIMAL(10,2) NOT NULL,UNIQUE KEY (activity_id,id),FOREIGN KEY (activity_id) REFERENCES phase40_activities(id)) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase40_inventory (ticket_id BIGINT PRIMARY KEY,initial_stock INT NOT NULL,available INT NOT NULL,CHECK (initial_stock>=0 AND available>=0 AND available<=initial_stock),FOREIGN KEY (ticket_id) REFERENCES phase40_tickets(id)) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase40_orders (id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL,activity_id BIGINT NOT NULL,ticket_id BIGINT NOT NULL,price DECIMAL(10,2) NOT NULL,status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL,active_marker TINYINT GENERATED ALWAYS AS (CASE WHEN status='CONFIRMED' THEN 1 ELSE NULL END) STORED,UNIQUE KEY uq_phase40_active(user_id,activity_id,active_marker),FOREIGN KEY (activity_id,ticket_id) REFERENCES phase40_tickets(activity_id,id),CHECK (status IN ('CONFIRMED','CANCELLED'))) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase40_purchase_requests (user_id BIGINT NOT NULL,request_id VARCHAR(64) COLLATE utf8mb4_0900_as_cs NOT NULL,request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,request_status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL,order_id BIGINT NULL,response_snapshot VARCHAR(255) NULL,created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),PRIMARY KEY(user_id,request_id),FOREIGN KEY(order_id) REFERENCES phase40_orders(id),CHECK (request_status IN ('PROCESSING','SUCCEEDED','FAILED_FINAL'))) ENGINE=InnoDB");
        }
    }
    static void fixture(long a,long t,int stock) throws Exception { String run=UUID.randomUUID().toString();runIds.put(t,run);System.out.printf("PHASE40 FIXTURE run=%s activity=%d ticket=%d%n",run,a,t); try(var c=lab.open()){sql(c,"INSERT INTO phase40_activities VALUES (?)",a);sql(c,"INSERT INTO phase40_tickets VALUES (?,?,123.45)",t,a);sql(c,"INSERT INTO phase40_inventory VALUES (?,?,?)",t,stock,stock);} }
    static void audit(long t,int available,int active,int requests) throws Exception {try(var c=lab.open()){
        long initial=scalar(c,"SELECT initial_stock FROM phase40_inventory WHERE ticket_id=?",t), left=scalar(c,"SELECT available FROM phase40_inventory WHERE ticket_id=?",t), count=scalar(c,"SELECT COUNT(*) FROM phase40_orders WHERE ticket_id=? AND status='CONFIRMED'",t);
        long records=scalar(c,"SELECT COUNT(*) FROM phase40_purchase_requests WHERE response_snapshot LIKE ?", "%|"+t+"|%");
        System.out.printf("PHASE40 AUDIT run=%s ticket=%d initial=%d available=%d active=%d matching_success_records=%d%n",runIds.get(t),t,initial,left,count,records);
        assertEquals(available,left);assertEquals(active,count);assertEquals(requests,records);assertEquals(initial,left+count);
    }}
    @Test void sequentialAndRecovery() throws Exception {
        long a=base+1,t=base+2;fixture(a,t,3);var r=req(base,"same",a,t);
        var first=lab.purchase(r,PurchaseLab.Fault.NONE);assertEquals(first,lab.purchase(r,PurchaseLab.Fault.NONE));
        assertThrows(PurchaseLab.Conflict.class,()->lab.purchase(req(base,"same",a,t+1),PurchaseLab.Fault.NONE));
        assertThrows(PurchaseLab.Conflict.class,()->lab.purchase(req(base,"same",a+1,t),PurchaseLab.Fault.NONE));
        assertEquals("ACTIVE_ORDER",lab.purchase(req(base,"new",a,t),PurchaseLab.Fault.NONE).snapshot());
        try(var c=lab.open()){sql(c,"UPDATE phase40_tickets SET price=999 WHERE id=?",t);sql(c,"UPDATE phase40_orders SET status='CANCELLED' WHERE id=?",first.orderId());sql(c,"UPDATE phase40_inventory SET available=available+1 WHERE ticket_id=?",t);}
        assertEquals(first,lab.purchase(r,PurchaseLab.Fault.NONE));var second=lab.purchase(req(base,"after-cancel",a,t),PurchaseLab.Fault.NONE);assertNotEquals(first.orderId(),second.orderId());assertTrue(second.snapshot().endsWith("|999.00"));
        assertEquals(first,new PurchaseLab(System.getenv("BENCH_DB_URL"),System.getenv("BENCH_DB_USERNAME"),System.getenv("BENCH_DB_PASSWORD")).purchase(r,PurchaseLab.Fault.NONE));
        audit(t,2,1,2);
    }
    @Test void identityParametersAndCorruption() throws Exception {
        long a=base+20,t=base+21;fixture(a,t,3);var r=req(base+30,"key",a,t);
        var original=lab.purchase(r,PurchaseLab.Fault.NONE);
        assertThrows(PurchaseLab.Conflict.class,()->lab.purchase(new PurchaseLab.Request(base+30,"key",a,t,2),PurchaseLab.Fault.NONE));
        var other=lab.purchase(req(base+31,"key",a,t),PurchaseLab.Fault.NONE);
        assertNotEquals(original.orderId(),other.orderId());
        try(var c=lab.open()){sql(c,"UPDATE phase40_purchase_requests SET response_snapshot='corrupt' WHERE user_id=? AND request_id=?",r.user(),r.requestId());}
        assertThrows(IllegalStateException.class,()->lab.purchase(r,PurchaseLab.Fault.NONE));
        try(var c=lab.open()){sql(c,"UPDATE phase40_purchase_requests SET response_snapshot=? WHERE user_id=? AND request_id=?",original.snapshot(),r.user(),r.requestId());}
        assertEquals(original,lab.purchase(r,PurchaseLab.Fault.NONE));audit(t,1,2,2);
    }
    @Test void faultsAndSoldOut() throws Exception {
        long a=base+10,t=base+11;fixture(a,t,2);var r=req(base+1,"fault",a,t);
        assertThrows(SQLException.class,()->lab.purchase(r,PurchaseLab.Fault.AFTER_ORDER));audit(t,2,0,0);
        assertThrows(SQLException.class,()->lab.purchase(r,PurchaseLab.Fault.BEFORE_COMMIT));audit(t,2,0,0);
        assertThrows(PurchaseLab.Unknown.class,()->lab.purchase(r,PurchaseLab.Fault.AFTER_COMMIT));assertEquals("SUCCEEDED",lab.purchase(r,PurchaseLab.Fault.NONE).status());audit(t,1,1,1);
        long a2=base+12,t2=base+13;fixture(a2,t2,0);assertEquals("SOLD_OUT",lab.purchase(req(base+2,"sold",a2,t2),PurchaseLab.Fault.NONE).snapshot());audit(t2,0,0,0);
    }
    @Test void concurrentCases() throws Exception {
        for(int round=0;round<3;round++) for(int kind=0;kind<3;kind++){
            long a=base+100+round*10+kind*2,t=a+1;fixture(a,t,kind==1?1:20);int n=kind==0?20:2;
            var pool=Executors.newFixedThreadPool(n);var ready=new CountDownLatch(n);var start=new CountDownLatch(1);List<Future<PurchaseLab.Result>> fs=new ArrayList<>();
            try {for(int i=0;i<n;i++){final int x=i,k=kind;fs.add(pool.submit(()->{ready.countDown();if(!start.await(20,TimeUnit.SECONDS))throw new TimeoutException();return lab.purchase(req(k==1?a+x:a,k==0?"same":"r"+x,a,t),PurchaseLab.Fault.NONE);}));}
                assertTrue(ready.await(20,TimeUnit.SECONDS));start.countDown();List<PurchaseLab.Result> results=new ArrayList<>();for(var f:fs)results.add(f.get(45,TimeUnit.SECONDS));
                long successes=results.stream().filter(v->v.status().equals("SUCCEEDED")).count();System.out.printf("PHASE40 CONCURRENT round=%d kind=%d results=%s%n",round,kind,results);
                assertEquals(kind==0?20:1,successes);if(kind==0)assertEquals(1,results.stream().map(PurchaseLab.Result::orderId).distinct().count());audit(t,kind==1?0:19,1,1);
            }finally{start.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
        }
    }
}
