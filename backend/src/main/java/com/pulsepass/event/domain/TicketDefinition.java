package com.pulsepass.event.domain;

public record TicketDefinition(String name, Long priceCent, Integer totalStock) {
  public TicketDefinition {
    if (name == null
        || name.isBlank()
        || name.length() > 100
        || priceCent == null
        || priceCent < 0
        || totalStock == null
        || totalStock <= 0) {
      throw new EventRuleViolation("INVALID_TICKET_TYPE", "票种名称、金额或总库存不合法");
    }
    name = name.strip();
  }
}
