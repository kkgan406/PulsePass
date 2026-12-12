package com.pulsepass.order;

import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.order.domain.OrderPageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
  private final OrderQueryService queries;
  private final OrderCancellationService cancellations;

  public OrderController(OrderQueryService queries, OrderCancellationService cancellations) {
    this.queries = queries;
    this.cancellations = cancellations;
  }

  @GetMapping
  public OrderPage list(
      @AuthenticationPrincipal AccountPrincipal user,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return queries.page(user.accountId(), new OrderPageRequest(page, size));
  }

  @GetMapping("/{orderId}")
  public OrderView detail(
      @AuthenticationPrincipal AccountPrincipal user, @PathVariable String orderId) {
    return queries.detail(user.accountId(), orderId);
  }

  @PostMapping("/{orderId}/cancel")
  public OrderView cancel(
      @AuthenticationPrincipal AccountPrincipal user, @PathVariable String orderId) {
    return cancellations.cancel(user.accountId(), orderId);
  }
}
