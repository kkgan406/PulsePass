package com.pulsepass.event;

import com.pulsepass.event.domain.EventStatus;
import com.pulsepass.event.domain.SalesStatus;
import java.time.Instant;
import java.util.List;

public record EventView(
    long id,
    String name,
    String description,
    String location,
    Instant eventStartsAt,
    Instant saleStartsAt,
    Instant saleEndsAt,
    EventStatus status,
    SalesStatus salesStatus,
    boolean purchasable,
    Instant observedAt,
    List<TicketView> ticketTypes) {
  static EventView from(
      EventRepository.StoredEvent row,
      List<TicketTypeRepository.StoredTicket> ticketTypes,
      Instant now) {
    var draft = row.draft();
    var schedule = draft.schedule();
    var sale =
        SalesStatus.observe(
            row.status(),
            schedule,
            now,
            ticketTypes.stream().anyMatch(ticket -> ticket.availableStock() > 0));
    boolean active = sale == SalesStatus.ON_SALE;
    return new EventView(
        row.id(),
        draft.name(),
        draft.description(),
        draft.location(),
        schedule.eventStartsAt(),
        schedule.saleStartsAt(),
        schedule.saleEndsAt(),
        row.status(),
        sale,
        active,
        now,
        ticketTypes.stream().map(ticket -> TicketView.from(ticket, active)).toList());
  }
}
