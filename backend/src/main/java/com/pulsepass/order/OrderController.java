package com.pulsepass.order;

import com.pulsepass.common.ApiException;
import com.pulsepass.security.IdentityConfiguration;
import com.pulsepass.security.TrustedIdentity;
import com.pulsepass.observability.OperationalMetrics;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;

@RestController
public class OrderController {
    private final OrderRepository orders;
    private final CancellationService cancellations;
    private final TrustedIdentity identity;
    private final OperationalMetrics metrics;
    public OrderController(OrderRepository orders, CancellationService cancellations, TrustedIdentity identity, OperationalMetrics metrics) { this.orders=orders; this.cancellations=cancellations;this.identity=identity;this.metrics=metrics; }
    @GetMapping("/api/v1/orders")
    public java.util.List<OrderResponse> list(@RequestParam(defaultValue="0") int page) {
        long user=IdentityConfiguration.require(identity);
        if(page<0 || page>10000)throw ApiException.badRequest("Invalid page");
        return orders.findForUser(user,page);
    }
    @GetMapping("/api/v1/orders/{id}")
    public OrderResponse get(@PathVariable long id) {
        long user=IdentityConfiguration.require(identity);
        if (id<=0) throw ApiException.badRequest("ID must be positive");
        var order=orders.find(id).orElseThrow(() -> ApiException.notFound("Order not found"));
        if(order.userId()!=user) throw new ApiException(HttpStatus.FORBIDDEN,"ORDER_FORBIDDEN");
        return order;
    }
    @PostMapping("/api/v1/orders/{id}/cancel")
    public OrderResponse cancel(@PathVariable long id, @Valid @RequestBody CancelRequest input) {
        try {
            long user=IdentityConfiguration.require(identity);
            if(input.userId()!=user) throw new ApiException(HttpStatus.FORBIDDEN,"ORDER_FORBIDDEN");
            var result=cancellations.cancel(id,user);
            metrics.cancellation(OperationalMetrics.Cancellation.SUCCESS);return result;
        } catch(ApiException e) {
            var result=switch(e.getMessage()) {
                case "ORDER_FORBIDDEN" -> OperationalMetrics.Cancellation.FORBIDDEN;
                case "ORDER_ALREADY_CANCELLED" -> OperationalMetrics.Cancellation.ALREADY_CANCELLED;
                case "Order not found" -> OperationalMetrics.Cancellation.NOT_FOUND;
                default -> OperationalMetrics.Cancellation.OTHER;
            };
            metrics.cancellation(result);throw e;
        } catch(TransactionException e) {
            metrics.cancellation(OperationalMetrics.Cancellation.UNKNOWN);metrics.database(OperationalMetrics.Database.OUTCOME_UNCERTAIN);throw e;
        } catch(DataAccessException e) {
            metrics.cancellation(OperationalMetrics.Cancellation.DB_ERROR);metrics.database(OperationalMetrics.Database.OTHER_ERROR);throw e;
        } catch(RuntimeException e) { metrics.cancellation(OperationalMetrics.Cancellation.OTHER);throw e; }
    }
}
