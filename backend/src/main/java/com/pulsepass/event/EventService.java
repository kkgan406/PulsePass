package com.pulsepass.event;

import com.pulsepass.event.domain.EventPageRequest;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {
  private final EventRepository events;
  private final TicketTypeRepository tickets;

  public EventService(EventRepository events, TicketTypeRepository tickets) {
    this.events = events;
    this.tickets = tickets;
  }

  @Transactional
  public EventView create(EventPatch request) {
    return view(events.find(events.create(request.complete())));
  }

  @Transactional
  public EventView edit(long id, EventPatch patch) {
    var current = events.lock(id);
    current.status().requireDraftEdit();
    events.update(id, patch.applyTo(current.draft()));
    return view(events.find(id));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EventView adminDetail(long id) {
    return view(events.find(id));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EventView publicDetail(long id) {
    return view(events.findPublic(id));
  }

  @Transactional
  public TicketView addTicket(long eventId, TicketPatch request) {
    var event = events.lock(eventId);
    event.status().requireDraftEdit();
    var ticketId = tickets.create(eventId, request.complete());
    return TicketView.from(tickets.lock(eventId, ticketId), false);
  }

  @Transactional
  public TicketView editTicket(long eventId, long ticketId, TicketPatch patch) {
    var event = events.lock(eventId);
    event.status().requireDraftEdit();
    var ticket = tickets.lock(eventId, ticketId);
    tickets.update(eventId, ticketId, patch.applyTo(ticket.definition()));
    return TicketView.from(tickets.lock(eventId, ticketId), false);
  }

  @Transactional
  public EventView publish(long id) {
    var current = events.lock(id);
    var next = current.status().publish(!tickets.list(id).isEmpty());
    events.setStatus(id, next);
    return view(events.find(id));
  }

  @Transactional
  public EventView close(long id) {
    var current = events.lock(id);
    events.setStatus(id, current.status().close());
    return view(events.find(id));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EventPage publicList(int page, int size) {
    return page(true, new EventPageRequest(page, size));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public EventPage adminList(int page, int size) {
    return page(false, new EventPageRequest(page, size));
  }

  private EventPage page(boolean publicOnly, EventPageRequest request) {
    var now = events.now();
    var total = events.count(publicOnly);
    var items =
        events.page(publicOnly, request.size(), request.offset()).stream()
            .map(row -> EventView.from(row, tickets.list(row.id()), now))
            .toList();
    return new EventPage(items, request.page(), request.size(), total);
  }

  private EventView view(EventRepository.StoredEvent row) {
    return EventView.from(row, tickets.list(row.id()), events.now());
  }
}
