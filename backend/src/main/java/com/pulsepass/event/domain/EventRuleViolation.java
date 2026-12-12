package com.pulsepass.event.domain;

import java.io.Serial;

public final class EventRuleViolation extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private final String code;

  public EventRuleViolation(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
