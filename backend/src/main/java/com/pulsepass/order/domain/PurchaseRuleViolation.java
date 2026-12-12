package com.pulsepass.order.domain;

import java.io.Serial;

public final class PurchaseRuleViolation extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private final String code;

  public PurchaseRuleViolation(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
