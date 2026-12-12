package com.pulsepass.order;

import com.pulsepass.event.EventRepository;
import com.pulsepass.event.TicketTypeRepository;
import com.pulsepass.order.domain.OrderStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderCancellationService {
  private final OrderRepository orders;
  private final EventRepository events;
  private final TicketTypeRepository tickets;

  public OrderCancellationService(
      OrderRepository orders, EventRepository events, TicketTypeRepository tickets) {
    this.orders = orders;
    this.events = events;
    this.tickets = tickets;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 8)
  public OrderView cancel(long userId, String orderId) {
    // The reference read never locks the order before the shared event/ticket lock sequence.
    var reference = orders.referenceOwned(userId, orderId);
    var event = events.lock(reference.eventId());
    tickets.lock(event.id(), reference.ticketTypeId());
    var current = orders.lockOwned(userId, orderId);
    if (current.status() == OrderStatus.CANCELLED) return current;
    var now = events.now();
    current.status().cancel(event.draft().schedule().eventStartsAt(), now);
    orders.markCancelled(userId, orderId, now);
    orders.restoreStock(current.ticketTypeId());
    return orders.findOwned(userId, orderId);
  }
}
