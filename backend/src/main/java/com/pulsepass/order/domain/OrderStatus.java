package com.pulsepass.order.domain;

import java.time.Instant;

public enum OrderStatus {
  CONFIRMED,
  CANCELLED;

  public OrderStatus cancel(Instant eventStartsAt, Instant now) {
    if (this == CANCELLED) return CANCELLED;
    if (!now.isBefore(eventStartsAt)) {
      throw new PurchaseRuleViolation("CANCELLATION_DEADLINE_PASSED", "活动已开始，无法首次取消订单");
    }
    return CANCELLED;
  }
}
