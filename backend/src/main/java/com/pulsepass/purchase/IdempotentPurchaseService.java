package com.pulsepass.purchase;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.common.ApiException;
import com.pulsepass.order.OrderRepository;
import com.pulsepass.order.OrderResponse;
import com.pulsepass.observability.OperationalMetrics;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Objects;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Transaction coordinator for the local API. It is not an authentication mechanism. */
@Service
public class IdempotentPurchaseService {
    private final JdbcTemplate jdbc;
    private final PurchaseService purchases;
    private final PurchaseRepository purchaseRepository;
    private final OrderRepository orders;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final OperationalMetrics metrics;
    record Result(OrderResponse order, HttpStatus errorStatus, String error) {}
    record Stored(String fingerprint, String status, Long orderId, String snapshot, Integer errorStatus) {}
    static final class Existing extends RuntimeException {}
    public IdempotentPurchaseService(JdbcTemplate jdbc,PurchaseService purchases,PurchaseRepository purchaseRepository,
                                     OrderRepository orders,ObjectMapper mapper,PlatformTransactionManager manager,OperationalMetrics metrics) {
        this.jdbc=jdbc;this.purchases=purchases;this.purchaseRepository=purchaseRepository;this.orders=orders;this.mapper=mapper;this.metrics=metrics;
        this.transaction=new TransactionTemplate(manager);this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public OrderResponse purchase(long trustedUser,String key,long ticket) {
        metrics.purchaseAttempt();
        try { return executePurchase(trustedUser,key,ticket); }
        catch(ApiException e) { metrics.purchase(classify(e));throw e; }
        catch(DataAccessException e) { metrics.database(OperationalMetrics.Database.OTHER_ERROR);metrics.purchase(OperationalMetrics.Purchase.SYSTEM_ERROR);throw e; }
        catch(RuntimeException e) { metrics.purchase(OperationalMetrics.Purchase.SYSTEM_ERROR);throw e; }
    }
    private static OperationalMetrics.Purchase classify(ApiException e) {
        if(e.status()==HttpStatus.SERVICE_UNAVAILABLE)return OperationalMetrics.Purchase.UNKNOWN;
        return switch(e.getMessage()) {
            case "Sold out" -> OperationalMetrics.Purchase.SOLD_OUT;
            case "Active order already exists" -> OperationalMetrics.Purchase.ACTIVE_ORDER;
            case "Idempotency key parameters differ" -> OperationalMetrics.Purchase.KEY_CONFLICT;
            default -> OperationalMetrics.Purchase.OTHER_BUSINESS;
        };
    }
    private OrderResponse executePurchase(long trustedUser,String key,long ticket) {
        if(key==null || !key.matches("[A-Za-z0-9_-]{1,64}")) throw ApiException.badRequest("Invalid Idempotency-Key");
        if(trustedUser<=0 || ticket<=0) throw ApiException.badRequest("IDs must be positive");
        String fp=fingerprint(ticket);
        for(int attempt=0;attempt<3;attempt++) {
            boolean[] finished={false};
            try {
                Result result=transaction.execute(status->{
                    if(!purchaseRepository.userExists(trustedUser)) throw ApiException.notFound("User not found");
                    try {jdbc.update("INSERT INTO purchase_requests(user_id,request_id,request_fingerprint,request_status) VALUES (?,?,?,'PROCESSING')",trustedUser,key,fp);}
                    catch(DuplicateKeyException e){throw new Existing();}
                    Object savepoint=status.createSavepoint();
                    Result outcome;
                    try {
                        OrderResponse order=purchases.purchaseInTransaction(new PurchaseRequest(trustedUser,ticket));
                        jdbc.update("UPDATE purchase_requests SET request_status='SUCCEEDED',order_id=?,response_snapshot=? WHERE user_id=? AND request_id=?",order.orderId(),serialize(order),trustedUser,key);
                        outcome=new Result(order,null,null);
                    } catch(ApiException e) {
                        status.rollbackToSavepoint(savepoint);
                        jdbc.update("UPDATE purchase_requests SET request_status='FAILED_FINAL',response_snapshot=?,error_status=? WHERE user_id=? AND request_id=?",e.getMessage(),e.status().value(),trustedUser,key);
                        outcome=new Result(null,e.status(),e.getMessage());
                    }
                    status.releaseSavepoint(savepoint);finished[0]=true;return outcome;
                });
                result=Objects.requireNonNull(result);
                if(result.order()!=null)metrics.purchase(OperationalMetrics.Purchase.CREATED);
                return unwrap(result);
            } catch(Existing e) { var result=recover(trustedUser,key,ticket,fp);if(result.order()!=null)metrics.purchase(OperationalMetrics.Purchase.REPLAY);return unwrap(result); }
            catch(TransactionException e) { metrics.database(OperationalMetrics.Database.OUTCOME_UNCERTAIN);var result=recover(trustedUser,key,ticket,fp);if(result.order()!=null)metrics.purchase(OperationalMetrics.Purchase.RECOVERED);return unwrap(result); }
            catch(DataAccessException e) {
                if(finished[0]) {metrics.database(OperationalMetrics.Database.OUTCOME_UNCERTAIN);var result=recover(trustedUser,key,ticket,fp);if(result.order()!=null)metrics.purchase(OperationalMetrics.Purchase.RECOVERED);return unwrap(result);}
                SQLException sql=sqlCause(e);
                if(sql!=null && sql.getErrorCode()==1213)metrics.database(OperationalMetrics.Database.DEADLOCK_OBSERVED);
                if(sql!=null && sql.getErrorCode()==1205)metrics.database(OperationalMetrics.Database.LOCK_TIMEOUT_OBSERVED);
                if(sql!=null && (sql.getErrorCode()==1213 || sql.getErrorCode()==1205) && attempt<2) {metrics.database(OperationalMetrics.Database.ROLLBACK_RETRY);continue;}
                throw e;
            }
        }
        throw new IllegalStateException("retry exhausted");
    }
    private Result recover(long user,String key,long ticket,String fp) {
        try {
            var found=jdbc.query("SELECT request_fingerprint,request_status,order_id,response_snapshot,error_status FROM purchase_requests WHERE user_id=? AND request_id=?",(r,n)->{
                long id=r.getLong(3);Long orderId=r.wasNull()?null:id;int code=r.getInt(5);Integer error=r.wasNull()?null:code;
                return new Stored(r.getString(1),r.getString(2),orderId,r.getString(4),error);
            },user,key);
            if(found.isEmpty()) throw pending();
            var row=found.getFirst();if(!fp.equals(row.fingerprint())) throw ApiException.conflict("Idempotency key parameters differ");
            if("FAILED_FINAL".equals(row.status()) && row.errorStatus()!=null && row.errorStatus()>=400 && row.errorStatus()<500 && row.snapshot()!=null)
                return new Result(null,HttpStatus.valueOf(row.errorStatus()),row.snapshot());
            if("SUCCEEDED".equals(row.status()) && row.orderId()!=null && row.snapshot()!=null) {
                OrderResponse snapshot=mapper.readValue(row.snapshot(),OrderResponse.class);
                var order=orders.find(row.orderId()).orElseThrow(()->new IllegalStateException("request order missing"));
                if(snapshot.orderId()!=row.orderId() || snapshot.userId()!=user || snapshot.ticketTypeId()!=ticket || !"CONFIRMED".equals(snapshot.status()) ||
                   order.userId()!=user || order.ticketTypeId()!=ticket || order.activityId()!=snapshot.activityId() || order.priceSnapshot().compareTo(snapshot.priceSnapshot())!=0 || !order.createdAt().equals(snapshot.createdAt()))
                    throw new IllegalStateException("request snapshot mismatch");
                return new Result(snapshot,null,null);
            }
            throw new IllegalStateException("invalid request record");
        } catch(DataAccessException e) { throw pending(); }
        catch(JsonProcessingException e) { throw new IllegalStateException("invalid request snapshot",e); }
    }
    private static ApiException pending() { return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"Purchase result unknown; retry with the same Idempotency-Key"); }
    private static OrderResponse unwrap(Result r) { if(r.errorStatus()!=null) throw new ApiException(r.errorStatus(),r.error()); return r.order(); }
    private String serialize(OrderResponse r) {try{return mapper.writeValueAsString(r);}catch(JsonProcessingException e){throw new IllegalStateException(e);}}
    private static String fingerprint(long ticket) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(("purchase-v1|"+ticket+"|1").getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static SQLException sqlCause(Throwable e) {for(Throwable t=e;t!=null;t=t.getCause())if(t instanceof SQLException sql)return sql;return null;}
}
