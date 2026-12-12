package com.pulsepass.order;

import com.pulsepass.order.domain.OrderPageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderQueryService {
  private final OrderRepository orders;

  public OrderQueryService(OrderRepository orders) {
    this.orders = orders;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public OrderView detail(long userId, String orderId) {
    return orders.findOwned(userId, orderId);
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public OrderPage page(long userId, OrderPageRequest request) {
    long count = orders.countOwned(userId);
    return new OrderPage(
        orders.pageOwned(userId, request.size(), request.offset()),
        request.page(),
        request.size(),
        count);
  }
}
