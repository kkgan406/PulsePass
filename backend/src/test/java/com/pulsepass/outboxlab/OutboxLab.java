package com.pulsepass.outboxlab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Test-only isolated MySQL and RabbitMQ protocol, never used by the application. */
final class OutboxLab {
    static final ObjectMapper JSON=new ObjectMapper();
    static final int MAX_ATTEMPTS=3;
    static String dbUrl,dbUser,dbPassword,mqUser,mqPassword;
    static void init() throws Exception {
        dbUrl=System.getenv("BENCH_DB_URL");dbUser=System.getenv("BENCH_DB_USERNAME");dbPassword=System.getenv("BENCH_DB_PASSWORD");mqUser=System.getenv("PHASE43_RABBIT_USER");mqPassword=System.getenv("PHASE43_RABBIT_PASSWORD");
        if(dbUrl==null||!dbUrl.matches("jdbc:mysql://(localhost|127\\.0\\.0\\.1):[0-9]+/pulsepass_bench(?:\\?.*)?")||dbUser==null||dbPassword==null||mqUser==null||mqPassword==null||mqUser.equals("guest"))throw new IllegalStateException("isolated lab configuration required");
        try(var c=db();var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(),VERSION()")){if(!r.next()||!r.getString(1).equals("pulsepass_bench")||!r.getString(2).startsWith("8.4.7"))throw new IllegalStateException("wrong MySQL");}
        try(var c=db();var s=c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS phase43_inventory (run_id CHAR(36) PRIMARY KEY,initial_stock INT NOT NULL,available INT NOT NULL,CHECK(initial_stock>=0 AND available>=0 AND available<=initial_stock)) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase43_orders (order_id CHAR(36) PRIMARY KEY,run_id CHAR(36) NOT NULL,request_id CHAR(36) NOT NULL,status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL,UNIQUE KEY uq_phase43_request(run_id,request_id),FOREIGN KEY(run_id) REFERENCES phase43_inventory(run_id),CHECK(status IN ('CONFIRMED','CANCELLED'))) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase43_outbox (event_id CHAR(36) PRIMARY KEY,run_id CHAR(36) NOT NULL,aggregate_id CHAR(36) NOT NULL,event_type VARCHAR(32) NOT NULL,schema_version INT NOT NULL,payload TEXT NOT NULL,state VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL,attempts INT NOT NULL DEFAULT 0,owner_token CHAR(36) NULL,lease_until DATETIME(3) NULL,created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),UNIQUE KEY uq_phase43_order_type(aggregate_id,event_type),KEY idx_phase43_claim(run_id,state,lease_until),FOREIGN KEY(aggregate_id) REFERENCES phase43_orders(order_id),CHECK(state IN ('PENDING','PUBLISHING','PUBLISHED','FAILED'))) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase43_consumed_events (consumer_name VARCHAR(64) NOT NULL,event_id CHAR(36) NOT NULL,run_id CHAR(36) NOT NULL,PRIMARY KEY(consumer_name,event_id)) ENGINE=InnoDB");
            s.execute("CREATE TABLE IF NOT EXISTS phase43_audit_events (consumer_name VARCHAR(64) NOT NULL,event_id CHAR(36) NOT NULL,run_id CHAR(36) NOT NULL,aggregate_id CHAR(36) NOT NULL,event_type VARCHAR(32) NOT NULL,PRIMARY KEY(consumer_name,event_id)) ENGINE=InnoDB");
        }
    }
    static java.sql.Connection db() throws SQLException{return DriverManager.getConnection(dbUrl,dbUser,dbPassword);}
    static void exec(java.sql.Connection c,String sql,Object... a) throws SQLException {try(var p=c.prepareStatement(sql)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);p.executeUpdate();}}
    static long count(java.sql.Connection c,String sql,Object... a) throws SQLException {try(var p=c.prepareStatement(sql)){for(int i=0;i<a.length;i++)p.setObject(i+1,a[i]);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("missing row");return r.getLong(1);}}}
    static com.rabbitmq.client.Connection broker(int port) throws Exception {var f=new ConnectionFactory();f.setHost("127.0.0.1");f.setPort(port);f.setUsername(mqUser);f.setPassword(mqPassword);f.setAutomaticRecoveryEnabled(false);f.setConnectionTimeout(3000);f.setHandshakeTimeout(5000);f.setRequestedHeartbeat(5);return f.newConnection("pulsepass-phase43-test");}
    final String run,exchange,queue,deadExchange,deadQueue;
    OutboxLab(String run){this.run=run;exchange="phase43.x."+run;queue="phase43.q."+run;deadExchange="phase43.dx."+run;deadQueue="phase43.dq."+run;}
    static OutboxLab create(int stock) throws Exception {var x=new OutboxLab(UUID.randomUUID().toString());try(var c=db()){exec(c,"INSERT INTO phase43_inventory VALUES (?,?,?)",x.run,stock,stock);}x.topology();System.out.printf("PHASE43 FIXTURE run=%s stock=%d queue=%s%n",x.run,stock,x.queue);return x;}
    void topology() throws Exception {try(var b=broker(5673);var ch=b.createChannel()){
        ch.exchangeDeclare(exchange,"direct",true);ch.exchangeDeclare(deadExchange,"direct",true);
        ch.queueDeclare(deadQueue,true,false,false,Map.of("x-queue-type","classic"));ch.queueBind(deadQueue,deadExchange,"dead");
        ch.queueDeclare(queue,true,false,false,Map.of("x-queue-type","classic","x-dead-letter-exchange",deadExchange,"x-dead-letter-routing-key","dead"));ch.queueBind(queue,exchange,"event");
    }}
    record Order(String id,String eventId) {}
    record Claim(String eventId,String token,String payload,int attempt) {}
    Order buy(String request,boolean rollback) throws Exception {
        String id=UUID.randomUUID().toString(), event=UUID.randomUUID().toString();
        try(var c=db()){c.setAutoCommit(false);try{
            try(var p=c.prepareStatement("SELECT order_id FROM phase43_orders WHERE run_id=? AND request_id=?")){p.setString(1,run);p.setString(2,request);try(var r=p.executeQuery()){if(r.next()){String existing=r.getString(1);String e=eventFor(c,existing,"ORDER_CREATED");c.rollback();return new Order(existing,e);}}}
            try(var p=c.prepareStatement("UPDATE phase43_inventory SET available=available-1 WHERE run_id=? AND available>0")){p.setString(1,run);if(p.executeUpdate()!=1)throw new IllegalStateException("sold out");}
            exec(c,"INSERT INTO phase43_orders VALUES (?,?,?,'CONFIRMED')",id,run,request);insertEvent(c,event,id,"ORDER_CREATED");
            if(rollback)c.rollback();else c.commit();return new Order(id,event);
        }catch(Exception e){c.rollback();throw e;}}
    }
    void cancel(String id) throws Exception {try(var c=db()){c.setAutoCommit(false);try{
        count(c,"SELECT available FROM phase43_inventory WHERE run_id=? FOR UPDATE",run);
        try(var p=c.prepareStatement("UPDATE phase43_orders SET status='CANCELLED' WHERE run_id=? AND order_id=? AND status='CONFIRMED'")){p.setString(1,run);p.setString(2,id);if(p.executeUpdate()!=1)throw new SQLException("not active");}
        exec(c,"UPDATE phase43_inventory SET available=available+1 WHERE run_id=?",run);insertEvent(c,UUID.randomUUID().toString(),id,"ORDER_CANCELLED");c.commit();
    }catch(Exception e){c.rollback();throw e;}}}
    String eventFor(java.sql.Connection c,String order,String type)throws SQLException{try(var p=c.prepareStatement("SELECT event_id FROM phase43_outbox WHERE aggregate_id=? AND event_type=?")){p.setString(1,order);p.setString(2,type);try(var r=p.executeQuery()){if(!r.next())throw new SQLException("event missing");return r.getString(1);}}}
    void insertEvent(java.sql.Connection c,String event,String order,String type)throws Exception {
        String payload=JSON.writeValueAsString(Map.of("schemaVersion",1,"eventId",event,"eventType",type,"aggregateId",order,"runId",run));
        exec(c,"INSERT INTO phase43_outbox(event_id,run_id,aggregate_id,event_type,schema_version,payload,state) VALUES (?,?,?,?,1,?,'PENDING')",event,run,order,type,payload);
    }
    static final class RetryableClaim extends Exception { RetryableClaim(SQLException cause){super(cause);} }
    Claim claim() throws Exception {
        for(int attempt=0;attempt<3;attempt++)try{return claimOnce();}catch(RetryableClaim e){
            var cause=(SQLException)e.getCause();System.out.printf("PHASE43 CLAIM_RETRY run=%s errno=%d attempt=%d%n",run,cause.getErrorCode(),attempt+1);
            if(attempt==2)throw cause;
        }
        throw new AssertionError();
    }
    Claim claimOnce() throws Exception {try(var c=db()){c.setTransactionIsolation(java.sql.Connection.TRANSACTION_READ_COMMITTED);c.setAutoCommit(false);boolean committing=false;try{
        exec(c,"UPDATE phase43_outbox SET state='FAILED',owner_token=NULL,lease_until=NULL WHERE run_id=? AND state='PUBLISHING' AND attempts>=3 AND lease_until<UTC_TIMESTAMP(3)",run);
        try(var p=c.prepareStatement("SELECT event_id,payload,attempts FROM phase43_outbox WHERE run_id=? AND attempts<3 AND (state='PENDING' OR (state='PUBLISHING' AND lease_until<UTC_TIMESTAMP(3))) ORDER BY created_at,event_id LIMIT 1 FOR UPDATE SKIP LOCKED")){
            p.setString(1,run);try(var r=p.executeQuery()){if(!r.next()){committing=true;c.commit();return null;}String event=r.getString(1),payload=r.getString(2),token=UUID.randomUUID().toString();int attempt=r.getInt(3)+1;
                exec(c,"UPDATE phase43_outbox SET state='PUBLISHING',owner_token=?,lease_until=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 2 SECOND),attempts=? WHERE event_id=?",token,attempt,event);committing=true;c.commit();return new Claim(event,token,payload,attempt);}}
    }catch(Exception e){
        if(committing)throw new IllegalStateException("claim commit outcome unknown; wait for lease",e);
        c.rollback();if(e instanceof SQLException sql && (sql.getErrorCode()==1213||sql.getErrorCode()==1205))throw new RetryableClaim(sql);throw e;
    }}}
    boolean publish(int port, boolean leaveClaim) throws Exception {
        Claim claim=claim();if(claim==null)return false;
        try(var b=broker(port);var ch=b.createChannel()) {
            ch.confirmSelect();var returned=new AtomicBoolean();ch.addReturnListener((a,b1,c,d,e,f)->returned.set(true));
            ch.basicPublish(exchange,"event",true,new AMQP.BasicProperties.Builder().deliveryMode(2).contentType("application/json").messageId(claim.eventId()).build(),claim.payload().getBytes(StandardCharsets.UTF_8));
            if(!ch.waitForConfirms(5000)||returned.get())throw new IllegalStateException("broker did not confirm routed publish");
            if(!leaveClaim)markPublished(claim);
            System.out.printf("PHASE43 PUBLISH run=%s event=%s attempt=%d confirm=true returned=%s marked=%s%n",run,claim.eventId(),claim.attempt(),returned.get(),!leaveClaim);
            return true;
        } catch(Exception e) {release(claim);throw e;}
    }
    void markPublished(Claim x)throws Exception{try(var c=db();var p=c.prepareStatement("UPDATE phase43_outbox SET state='PUBLISHED',owner_token=NULL,lease_until=NULL WHERE event_id=? AND state='PUBLISHING' AND owner_token=?")){p.setString(1,x.eventId());p.setString(2,x.token());if(p.executeUpdate()!=1)throw new IllegalStateException("stale claim");}}
    void release(Claim x)throws Exception{try(var c=db()){exec(c,"UPDATE phase43_outbox SET state=CASE WHEN attempts>=3 THEN 'FAILED' ELSE 'PENDING' END,owner_token=NULL,lease_until=NULL WHERE event_id=? AND state='PUBLISHING' AND owner_token=?",x.eventId(),x.token());}}
    interface Hook {default void beforeCommit() throws Exception {} default void afterCommit() throws Exception {}}
    String consume(String consumer,Hook hook,boolean fail,boolean dbUnavailable) throws Exception {
        try(var b=broker(5673);var ch=b.createChannel()) {
            var delivery=ch.basicGet(queue,false);if(delivery==null)return "EMPTY";long tag=delivery.getEnvelope().getDeliveryTag();
            JsonNode node;try {node=JSON.readTree(delivery.getBody());if(node==null||node.path("schemaVersion").asInt()!=1||!run.equals(node.path("runId").asText())||!Set.of("ORDER_CREATED","ORDER_CANCELLED").contains(node.path("eventType").asText())||!UUID.fromString(node.path("eventId").asText()).toString().equals(delivery.getProps().getMessageId())||!UUID.fromString(node.path("aggregateId").asText()).toString().equals(node.path("aggregateId").asText()))throw new IllegalArgumentException();}
            catch(Exception bad){ch.basicReject(tag,false);return "INVALID_DLQ";}
            String event=node.path("eventId").asText(), aggregate=node.path("aggregateId").asText(),type=node.path("eventType").asText();boolean duplicate=false;
            try(var c=dbUnavailable?DriverManager.getConnection("jdbc:mysql://127.0.0.1:1/pulsepass_bench?connectTimeout=1000",dbUser,dbPassword):db()) {
                c.setAutoCommit(false);try {
                    try {exec(c,"INSERT INTO phase43_consumed_events VALUES (?,?,?)",consumer,event,run);}catch(SQLException e){if(e.getErrorCode()!=1062)throw e;duplicate=true;}
                    if(!duplicate)exec(c,"INSERT INTO phase43_audit_events VALUES (?,?,?,?,?)",consumer,event,run,aggregate,type);
                    if(fail)throw new SQLException("injected temporary failure");hook.beforeCommit();c.commit();
                }catch(Exception e){c.rollback();throw e;}
                hook.afterCommit();ch.basicAck(tag,false);return duplicate?"DUPLICATE":"APPLIED";
            } catch(Exception e) {
                int attempt=delivery.getProps().getHeaders()!=null && delivery.getProps().getHeaders().get("x-attempt") instanceof Number n?n.intValue():0;
                if(attempt+1>=MAX_ATTEMPTS){ch.basicReject(tag,false);return "FAILED_DLQ";}
                ch.confirmSelect();var returned=new AtomicBoolean();ch.addReturnListener((a,b1,c,d,e1,f)->returned.set(true));var props=delivery.getProps().builder().headers(Map.of("x-attempt",attempt+1)).deliveryMode(2).build();
                ch.basicPublish(exchange,"event",true,props,delivery.getBody());if(!ch.waitForConfirms(5000)||returned.get())throw new IllegalStateException("retry unconfirmed or unroutable");ch.basicAck(tag,false);return "RETRY";
            }
        }
    }
    int queueCount(boolean dead)throws Exception{try(var b=broker(5673);var ch=b.createChannel()){return ch.queueDeclarePassive(dead?deadQueue:queue).getMessageCount();}}
    void raw(byte[] payload,String messageId)throws Exception{try(var b=broker(5673);var ch=b.createChannel()){ch.confirmSelect();ch.basicPublish(exchange,"event",true,new AMQP.BasicProperties.Builder().deliveryMode(2).contentType("application/json").messageId(messageId).build(),payload);if(!ch.waitForConfirms(5000))throw new IllegalStateException();}}
}
