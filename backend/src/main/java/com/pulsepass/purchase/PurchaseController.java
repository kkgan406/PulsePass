package com.pulsepass.purchase;

import com.pulsepass.common.ApiException;
import com.pulsepass.order.OrderResponse;
import com.pulsepass.security.IdentityConfiguration;
import com.pulsepass.security.TrustedIdentity;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class PurchaseController {
    private final IdempotentPurchaseService service;
    private final TrustedIdentity identity;
    public PurchaseController(IdempotentPurchaseService service, TrustedIdentity identity) { this.service=service;this.identity=identity; }
    @PostMapping("/api/v1/purchases")
    public ResponseEntity<OrderResponse> purchase(@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody PurchaseRequest request) {
        long user=IdentityConfiguration.require(identity);
        if(request.userId()!=user) throw ApiException.conflict("User identity mismatch");
        var order=service.purchase(user,key,request.ticketTypeId());
        return ResponseEntity.created(URI.create("/api/v1/orders/"+order.orderId())).body(order);
    }
}
