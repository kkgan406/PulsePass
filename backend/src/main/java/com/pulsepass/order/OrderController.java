package com.pulsepass.order;

import com.pulsepass.common.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.validation.Valid;

@RestController
public class OrderController {
    private final OrderRepository orders;
    private final CancellationService cancellations;
    public OrderController(OrderRepository orders, CancellationService cancellations) { this.orders=orders; this.cancellations=cancellations; }
    @GetMapping("/api/v1/orders/{id}")
    public OrderResponse get(@PathVariable long id) {
        if (id<=0) throw ApiException.badRequest("ID must be positive");
        return orders.find(id).orElseThrow(() -> ApiException.notFound("Order not found"));
    }
    @PostMapping("/api/v1/orders/{id}/cancel")
    public OrderResponse cancel(@PathVariable long id, @Valid @RequestBody CancelRequest input) { return cancellations.cancel(id,input.userId()); }
}
