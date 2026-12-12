package com.pulsepass.order.domain;

public record PurchaseRequest(Long ticketTypeId) {
  public PurchaseRequest {
    if (ticketTypeId == null || ticketTypeId <= 0) {
      throw new PurchaseRuleViolation("INVALID_PURCHASE_REQUEST", "票种 ID 必须为正整数");
    }
  }
}
