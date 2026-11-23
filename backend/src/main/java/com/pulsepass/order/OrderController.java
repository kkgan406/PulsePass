package com.pulsepass.order;

import com.pulsepass.common.ApiException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {
    private final OrderRepository orders;
    public OrderController(OrderRepository orders) { this.orders=orders; }
    @GetMapping("/api/v1/orders/{id}")
    public OrderResponse get(@PathVariable long id) {
        if (id<=0) throw ApiException.badRequest("ID must be positive");
        return orders.find(id).orElseThrow(() -> ApiException.notFound("Order not found"));
    }
}
