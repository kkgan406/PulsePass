package com.pulsepass.order;

import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PurchaseController {
  private final PurchaseService purchases;

  public PurchaseController(PurchaseService purchases) {
    this.purchases = purchases;
  }

  @PostMapping("/api/orders")
  public ResponseEntity<String> purchase(
      @AuthenticationPrincipal AccountPrincipal user,
      @RequestHeader(value = "Idempotency-Key", required = false) String rawKey,
      @RequestBody PurchaseRequest request) {
    var result = purchases.purchase(user.accountId(), new IdempotencyKey(rawKey), request);
    return ResponseEntity.status(result.replayed() ? 200 : 201)
        .contentType(MediaType.APPLICATION_JSON)
        .header("Idempotency-Replayed", Boolean.toString(result.replayed()))
        .body(result.body());
  }
}
