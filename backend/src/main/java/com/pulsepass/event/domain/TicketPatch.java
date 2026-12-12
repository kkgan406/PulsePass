package com.pulsepass.event.domain;

public record TicketPatch(String name, Long priceCent, Integer totalStock) {
  public TicketDefinition complete() {
    return new TicketDefinition(name, priceCent, totalStock);
  }

  public TicketDefinition applyTo(TicketDefinition existing) {
    return new TicketDefinition(
        name == null ? existing.name() : name,
        priceCent == null ? existing.priceCent() : priceCent,
        totalStock == null ? existing.totalStock() : totalStock);
  }
}
