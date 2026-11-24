package com.pulsepass.order;

import com.pulsepass.common.ApiException;
import com.pulsepass.security.IdentityConfiguration;
import com.pulsepass.security.TrustedIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;

@RestController
public class OrderController {
    private final OrderRepository orders;
    private final CancellationService cancellations;
    private final TrustedIdentity identity;
    public OrderController(OrderRepository orders, CancellationService cancellations, TrustedIdentity identity) { this.orders=orders; this.cancellations=cancellations;this.identity=identity; }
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
        long user=IdentityConfiguration.require(identity);
        if(input.userId()!=user) throw new ApiException(HttpStatus.FORBIDDEN,"ORDER_FORBIDDEN");
        return cancellations.cancel(id,user);
    }
}
