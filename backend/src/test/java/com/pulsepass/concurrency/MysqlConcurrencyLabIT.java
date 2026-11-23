package com.pulsepass.concurrency;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;

/** Deliberately unsafe code is restricted to the test source set and the isolated lab database. */
class MysqlConcurrencyLabIT {
    static String url, user, password;
    static Connection connection() throws SQLException { return DriverManager.getConnection(url,user,password); }
    static void sql(Connection c,String sql,Object... args) throws SQLException {
        try(var s=c.prepareStatement(sql)) { for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]); s.executeUpdate(); }
    }
    static int scalar(Connection c,String sql,Object... args) throws SQLException {
        try(var s=c.prepareStatement(sql)) { for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]); try(var r=s.executeQuery()){ if(!r.next()) throw new SQLException("missing row"); return r.getInt(1); } }
    }
    @BeforeAll static void setup() throws Exception {
        url=System.getenv("BENCH_DB_URL"); user=System.getenv("BENCH_DB_USERNAME"); password=System.getenv("BENCH_DB_PASSWORD");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_bench(?:\\?.*)?") || user==null || password==null) throw new IllegalStateException("Isolated local pulsepass_bench required");
        try(var c=connection(); var s=c.createStatement(); var r=s.executeQuery("SELECT DATABASE(),VERSION(),@@transaction_isolation")) {
            assertTrue(r.next()); assertEquals("pulsepass_bench",r.getString(1)); assertTrue(r.getString(2).startsWith("8.4.7"));
            System.out.println("LAB ENV version="+r.getString(2)+" isolation="+r.getString(3));
        }
        try(var c=connection(); var s=c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS lab_inventory (run_id CHAR(36) PRIMARY KEY, initial_stock INT NOT NULL, available INT NOT NULL, CHECK (available >= 0)) ENGINE=InnoDB");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS lab_order (id BIGINT AUTO_INCREMENT PRIMARY KEY, run_id CHAR(36) NOT NULL, user_id BIGINT NOT NULL, status VARCHAR(16) NOT NULL, UNIQUE KEY uq_run_user (run_id,user_id), FOREIGN KEY (run_id) REFERENCES lab_inventory(run_id)) ENGINE=InnoDB");
        }
    }
    record Outcome(String kind,int code,String state) {}
    static Outcome attempt(String scheme,String id,int userId,CountDownLatch ready,CountDownLatch start,CountDownLatch reads) {
        try(var c=connection()) {
            c.setAutoCommit(false); c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try {
                ready.countDown(); if(!start.await(15,TimeUnit.SECONDS)) throw new TimeoutException("start gate");
                int changed;
                if(scheme.equals("A")) {
                    int old=scalar(c,"SELECT available FROM lab_inventory WHERE run_id=?",id);
                    if(reads!=null) { reads.countDown(); if(!reads.await(15,TimeUnit.SECONDS)) throw new TimeoutException("read gate"); }
                    if(old<=0) { c.commit(); return new Outcome("soldout",0,""); }
                    try(var s=c.prepareStatement("UPDATE lab_inventory SET available=? WHERE run_id=?")){s.setInt(1,old-1);s.setString(2,id);changed=s.executeUpdate();}
                } else if(scheme.equals("B")) {
                    try(var s=c.prepareStatement("UPDATE lab_inventory SET available=available-1 WHERE run_id=? AND available>0")){s.setString(1,id);changed=s.executeUpdate();}
                    if(changed==0) { c.commit(); return new Outcome("soldout",0,""); }
                } else {
                    int old=scalar(c,"SELECT available FROM lab_inventory WHERE run_id=? FOR UPDATE",id);
                    if(old<=0) { c.commit(); return new Outcome("soldout",0,""); }
                    try(var s=c.prepareStatement("UPDATE lab_inventory SET available=? WHERE run_id=?")){s.setInt(1,old-1);s.setString(2,id);changed=s.executeUpdate();}
                }
                if(changed!=1) throw new SQLException("unexpected update count "+changed);
                sql(c,"INSERT INTO lab_order(run_id,user_id,status) VALUES (?,?,'CONFIRMED')",id,userId);
                c.commit(); return new Outcome("success",0,"");
            } catch(Exception e) {
                c.rollback();
                if(e instanceof SQLException x) {
                    String kind=x.getErrorCode()==1062 && x.getMessage().contains("uq_run_user") ? "duplicate" : x.getErrorCode()==1213 ? "deadlock" : x.getErrorCode()==1205 ? "lock_timeout" : "sql_error";
                    return new Outcome(kind,x.getErrorCode(),x.getSQLState());
                }
                return new Outcome("coordination_error",0,e.toString());
            }
        } catch(SQLException e) { return new Outcome("sql_error",e.getErrorCode(),e.getSQLState()); }
    }
    @Test void matrix() throws Exception {
        for(String scenario:List.of("A1","B1","C1","B2","C2","A2","B3","C3")) for(int round=1;round<=5;round++) run(scenario,round);
    }
    void run(String scenario,int round) throws Exception {
        String id=UUID.randomUUID().toString(), scheme=scenario.substring(0,1);
        int stock=scenario.endsWith("1")?1:10, n=scenario.endsWith("1")?2:20;
        try(var c=connection()) { sql(c,"INSERT INTO lab_inventory VALUES (?,?,?)",id,stock,stock); }
        var pool=Executors.newFixedThreadPool(n); var ready=new CountDownLatch(n); var start=new CountDownLatch(1);
        var reads=scenario.equals("A1")?new CountDownLatch(n):null;
        List<Future<Outcome>> futures=new ArrayList<>(); List<Outcome> results=new ArrayList<>();
        try {
            for(int i=0;i<n;i++){final int u=scenario.endsWith("3")?1:i+1; futures.add(pool.submit(()->attempt(scheme,id,u,ready,start,reads)));}
            assertTrue(ready.await(20,TimeUnit.SECONDS),"connections ready: "+scenario); start.countDown();
            for(var f:futures) results.add(f.get(40,TimeUnit.SECONDS));
        } finally {start.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(10,TimeUnit.SECONDS));}
        int available,orders,duplicates;
        try(var c=connection()) {
            available=scalar(c,"SELECT available FROM lab_inventory WHERE run_id=?",id);
            orders=scalar(c,"SELECT COUNT(*) FROM lab_order WHERE run_id=? AND status='CONFIRMED'",id);
            duplicates=scalar(c,"SELECT COUNT(*) FROM (SELECT user_id FROM lab_order WHERE run_id=? AND status='CONFIRMED' GROUP BY user_id HAVING COUNT(*)>1) d",id);
        }
        long ok=results.stream().filter(x->x.kind.equals("success")).count(), sold=results.stream().filter(x->x.kind.equals("soldout")).count(), dup=results.stream().filter(x->x.kind.equals("duplicate")).count();
        long errors=n-ok-sold-dup; int oversold=Math.max(0,orders-stock); boolean conserved=available+orders==stock, lost=available+orders>stock;
        System.out.printf("LAB scenario=%s round=%d run_id=%s stock=%d threads=%d attempts=%d tx_committed=%d success=%d soldout=%d duplicate=%d errors=%d available=%d orders=%d oversold=%d lost=%s conserved=%s unique=%s details=%s%n",scenario,round,id,stock,n,n,ok+sold,ok,sold,dup,errors,available,orders,oversold,lost,conserved,duplicates==0,results.stream().filter(x->x.code!=0 || x.kind.equals("coordination_error")).toList());
        assertEquals(0,errors,scenario+results); assertEquals(ok,orders); assertEquals(0,duplicates);
        if(scenario.equals("A1")){assertEquals(2,ok);assertEquals(0,available);assertEquals(1,oversold);assertTrue(lost);assertFalse(conserved);}
        if(!scheme.equals("A")){assertEquals(0,oversold);assertTrue(conserved);assertEquals(scenario.endsWith("3")?1:stock,orders);}
        try(var c=connection()){sql(c,"DELETE FROM lab_order WHERE run_id=?",id);sql(c,"DELETE FROM lab_inventory WHERE run_id=?",id); assertEquals(0,scalar(c,"SELECT COUNT(*) FROM lab_inventory WHERE run_id=?",id)); assertEquals(0,scalar(c,"SELECT COUNT(*) FROM lab_order WHERE run_id=?",id));}
    }
    @Test void pessimisticLockReallyWaits() throws Exception {
        String id=UUID.randomUUID().toString();
        try(var holder=connection(); var waiter=connection()) {
            sql(holder,"INSERT INTO lab_inventory VALUES (?,1,1)",id); holder.setAutoCommit(false); waiter.setAutoCommit(false);
            assertEquals(1,scalar(holder,"SELECT available FROM lab_inventory WHERE run_id=? FOR UPDATE",id));
            try(var s=waiter.createStatement()){s.execute("SET innodb_lock_wait_timeout=1");}
            var pool=Executors.newSingleThreadExecutor(); var started=new CountDownLatch(1);
            try {
                var f=pool.submit(()->{started.countDown(); try {scalar(waiter,"SELECT available FROM lab_inventory WHERE run_id=? FOR UPDATE",id); return new Outcome("unexpected",0,"");} catch(SQLException e){waiter.rollback();return new Outcome("wait",e.getErrorCode(),e.getSQLState());}});
                assertTrue(started.await(5,TimeUnit.SECONDS)); var result=f.get(10,TimeUnit.SECONDS);
                System.out.println("LAB LOCK holder=FOR_UPDATE waiter="+result+" rollback=completed"); assertEquals(1205,result.code); assertEquals("40001",result.state);
                holder.commit(); assertEquals(1,scalar(waiter,"SELECT available FROM lab_inventory WHERE run_id=? FOR UPDATE",id)); waiter.rollback();
            } finally {holder.rollback();pool.shutdownNow();assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS));}
            holder.setAutoCommit(true); sql(holder,"DELETE FROM lab_inventory WHERE run_id=?",id);
        }
    }
}
