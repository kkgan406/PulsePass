package com.pulsepass.order.domain;

public record IdempotencyKey(String value) {
  public IdempotencyKey {
    if (value == null || !value.matches("[A-Za-z0-9._:-]{1,128}")) {
      throw new PurchaseRuleViolation(
          "INVALID_IDEMPOTENCY_KEY", "幂等 Key 必须为 1—128 位 ASCII 字母、数字或 ._:-");
    }
  }

  @Override
  public String toString() {
    return "IdempotencyKey[REDACTED]";
  }
}
