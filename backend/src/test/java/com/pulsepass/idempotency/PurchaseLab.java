package com.pulsepass.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.HexFormat;

/** Isolated protocol experiment, not a production service. */
final class PurchaseLab {
    record Request(long user, String requestId, long activity, long ticket, int quantity) {}
    record Result(String status, Long orderId, String snapshot) {}
    enum Fault { NONE, AFTER_ORDER, BEFORE_COMMIT, AFTER_COMMIT }
    static final class Unknown extends Exception { Unknown(Throwable cause) { super(cause); } }
    static final class Conflict extends Exception { Conflict(String message) { super(message); } }
    interface Hook { default void afterClaim(Connection c, int attempt) throws Exception {} default void beforeCommit(Connection c) throws Exception {} default void onRetry(SQLException e, int attempt) throws Exception {} }
    private final Hook hook;
    private final String url, user, password;
    PurchaseLab(String url, String user, String password) { this(url,user,password,new Hook() {}); }
    PurchaseLab(String url, String user, String password, Hook hook) { this.url=url; this.user=user; this.password=password; this.hook=hook; }
    Connection open() throws SQLException { return DriverManager.getConnection(url,user,password); }
    static void execute(Connection c,String sql,Object... args) throws SQLException {
        try(var p=c.prepareStatement(sql)) { for(int i=0;i<args.length;i++) p.setObject(i+1,args[i]); p.executeUpdate(); }
    }
    static String fingerprint(Request r) throws Exception {
        String canonical="v1|"+r.activity()+"|"+r.ticket()+"|"+r.quantity();
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    }
    Result purchase(Request r, Fault fault) throws Exception {
        if(r.user()<=0 || r.activity()<=0 || r.ticket()<=0 || r.quantity()<=0 || r.requestId()==null || r.requestId().isBlank() || r.requestId().length()>64) throw new IllegalArgumentException();
        String fp=fingerprint(r);
        // Only known-rolled-back deadlocks or lock timeouts are eligible for bounded retry.
        for(int attempt=0;attempt<3;attempt++) {
            try { return once(r,fp,fault,attempt); }
            catch(SQLException e) { if((e.getErrorCode()!=1213 && e.getErrorCode()!=1205) || attempt==2) throw e; hook.onRetry(e,attempt); }
        }
        throw new AssertionError();
    }
    private Result once(Request r,String fp,Fault fault,int attempt) throws Exception {
        try(Connection c=open()) {
            c.setAutoCommit(false);
            boolean committing=false;
            try {
                try {
                    execute(c,"INSERT INTO phase40_purchase_requests(user_id,request_id,request_fingerprint,request_status) VALUES (?,?,?,'PROCESSING')",r.user(),r.requestId(),fp);
                } catch(SQLException e) {
                    if(e.getErrorCode()!=1062) throw e;
                    // End the losing transaction before reading the authoritative committed row.
                    c.rollback(); return recover(r,fp);
                }
                hook.afterClaim(c,attempt);
                if(r.quantity()!=1) throw new IllegalArgumentException("only one ticket supported");
                Savepoint business=c.setSavepoint();
                String price;
                try(var p=c.prepareStatement("SELECT id FROM phase40_activities WHERE id=? FOR SHARE")) {
                    p.setLong(1,r.activity()); try(var rows=p.executeQuery()){if(!rows.next()) throw new IllegalArgumentException("activity missing");}
                }
                try(var p=c.prepareStatement("SELECT price FROM phase40_tickets WHERE id=? AND activity_id=? FOR SHARE")) {
                    p.setLong(1,r.ticket());p.setLong(2,r.activity());try(var rows=p.executeQuery()){if(!rows.next()) throw new IllegalArgumentException("ticket missing");price=rows.getBigDecimal(1).toPlainString();}
                }
                int changed;
                try(var p=c.prepareStatement("UPDATE phase40_inventory SET available=available-1 WHERE ticket_id=? AND available>0")) {p.setLong(1,r.ticket());changed=p.executeUpdate();}
                if(changed==0) return finishFailure(c,r,"SOLD_OUT",business);
                long id;
                try(var p=c.prepareStatement("INSERT INTO phase40_orders(user_id,activity_id,ticket_id,price,status) VALUES (?,?,?,?,'CONFIRMED')",Statement.RETURN_GENERATED_KEYS)) {
                    p.setLong(1,r.user());p.setLong(2,r.activity());p.setLong(3,r.ticket());p.setBigDecimal(4,new java.math.BigDecimal(price));
                    try {p.executeUpdate();} catch(SQLException e) {
                        if(e.getErrorCode()==1062 && e.getMessage().contains("uq_phase40_active")) return finishFailure(c,r,"ACTIVE_ORDER",business);
                        throw e;
                    }
                    try(var keys=p.getGeneratedKeys()){if(!keys.next()) throw new SQLException("missing key"); id=keys.getLong(1);}
                }
                if(fault==Fault.AFTER_ORDER) throw new SQLException("injected after order");
                String snapshot="v1|"+id+"|"+r.user()+"|"+r.activity()+"|"+r.ticket()+"|"+price;
                execute(c,"UPDATE phase40_purchase_requests SET request_status='SUCCEEDED',order_id=?,response_snapshot=? WHERE user_id=? AND request_id=?",id,snapshot,r.user(),r.requestId());
                hook.beforeCommit(c);
                if(fault==Fault.BEFORE_COMMIT) throw new SQLException("injected before commit");
                committing=true; c.commit(); committing=false;
                if(fault==Fault.AFTER_COMMIT) throw new Unknown(null);
                return new Result("SUCCEEDED",id,snapshot);
            } catch(Exception e) {
                if(committing) throw new Unknown(e);
                try {c.rollback();} catch(SQLException rollback) { throw new Unknown(rollback); }
                throw e;
            }
        }
    }
    private Result finishFailure(Connection c,Request r,String reason,Savepoint sp) throws Exception {
        c.rollback(sp);
        execute(c,"UPDATE phase40_purchase_requests SET request_status='FAILED_FINAL',response_snapshot=? WHERE user_id=? AND request_id=?",reason,r.user(),r.requestId());
        try { c.commit(); } catch(SQLException e) { throw new Unknown(e); }
        return new Result("FAILED_FINAL",null,reason);
    }
    Result recover(Request r,String fp) throws Exception {
        try(var c=open();var p=c.prepareStatement("SELECT request_fingerprint,request_status,order_id,response_snapshot FROM phase40_purchase_requests WHERE user_id=? AND request_id=?")) {
            p.setLong(1,r.user());p.setString(2,r.requestId());try(var rows=p.executeQuery()) {
                if(!rows.next()) throw new Unknown(null);
                if(!fp.equals(rows.getString(1))) throw new Conflict("request parameters differ");
                String status=rows.getString(2), snapshot=rows.getString(4); long id=rows.getLong(3); boolean missing=rows.wasNull();
                if("SUCCEEDED".equals(status) && !missing && snapshot!=null) {
                    try(var order=c.prepareStatement("SELECT price FROM phase40_orders WHERE id=? AND user_id=? AND activity_id=? AND ticket_id=?")) {
                        order.setLong(1,id);order.setLong(2,r.user());order.setLong(3,r.activity());order.setLong(4,r.ticket());
                        try(var o=order.executeQuery()) { if(o.next() && snapshot.equals("v1|"+id+"|"+r.user()+"|"+r.activity()+"|"+r.ticket()+"|"+o.getBigDecimal(1).toPlainString())) return new Result(status,id,snapshot); }
                    }
                }
                if("FAILED_FINAL".equals(status) && missing && ("SOLD_OUT".equals(snapshot)||"ACTIVE_ORDER".equals(snapshot))) return new Result(status,null,snapshot);
                throw new IllegalStateException("invalid request record");
            }
        } catch(SQLException e) { throw new Unknown(e); }
    }
}
