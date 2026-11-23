package com.pulsepass.purchase;

import com.pulsepass.order.OrderResponse;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PurchaseController {
    private final PurchaseService service;
    public PurchaseController(PurchaseService service) { this.service=service; }
    @PostMapping("/api/v1/purchases")
    public ResponseEntity<OrderResponse> purchase(@Valid @RequestBody PurchaseRequest request) {
        var order=service.purchase(request);
        return ResponseEntity.created(URI.create("/api/v1/orders/"+order.orderId())).body(order);
    }
}
