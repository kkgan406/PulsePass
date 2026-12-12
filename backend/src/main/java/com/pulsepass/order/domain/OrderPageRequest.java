package com.pulsepass.order.domain;

public record OrderPageRequest(int page, int size) {
  public OrderPageRequest {
    if (page < 0 || size < 1 || size > 100) {
      throw new PurchaseRuleViolation("INVALID_PAGINATION", "分页页码须非负，每页数量须在 1 到 100 之间");
    }
  }

  public long offset() {
    return (long) page * size;
  }
}
