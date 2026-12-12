package com.pulsepass.diagnostics;

import java.time.Instant;
import java.util.List;

public record OrderStatistics(
    Instant observedAt, int page, int size, long totalElements, Totals totals, List<Ticket> items) {
  public record Totals(
      long totalStock, long availableStock, long confirmedOrders, long cancelledOrders) {}

  public record Ticket(
      long eventId,
      String eventName,
      String eventStatus,
      long ticketTypeId,
      String ticketName,
      long totalStock,
      long availableStock,
      long confirmedOrders,
      long cancelledOrders) {}
}
