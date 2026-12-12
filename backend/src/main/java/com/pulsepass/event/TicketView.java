package com.pulsepass.event;

public record TicketView(
    long id,
    long eventId,
    String name,
    long priceCent,
    int totalStock,
    int availableStock,
    boolean purchasable) {
  static TicketView from(TicketTypeRepository.StoredTicket row, boolean eventOnSale) {
    var definition = row.definition();
    return new TicketView(
        row.id(),
        row.eventId(),
        definition.name(),
        definition.priceCent(),
        definition.totalStock(),
        row.availableStock(),
        eventOnSale && row.availableStock() > 0);
  }
}
