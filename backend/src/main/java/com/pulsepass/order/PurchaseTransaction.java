package com.pulsepass.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.event.EventRepository;
import com.pulsepass.event.TicketTypeRepository;
import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseTransaction {
  private final PurchaseRepository purchases;
  private final EventRepository events;
  private final TicketTypeRepository tickets;
  private final ObjectMapper json;

  public PurchaseTransaction(
      PurchaseRepository purchases,
      EventRepository events,
      TicketTypeRepository tickets,
      ObjectMapper json) {
    this.purchases = purchases;
    this.events = events;
    this.tickets = tickets;
    this.json = json;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 8)
  public Outcome execute(long userId, IdempotencyKey key, PurchaseRequest request) {
    var binding = purchases.lockBinding(userId, key);
    if (binding.ticketTypeId() != request.ticketTypeId()) {
      throw new PurchaseRuleViolation("IDEMPOTENCY_CONFLICT", "此幂等 Key 已绑定其他购票参数");
    }
    if (binding.successBody() != null) return new Outcome(binding.successBody(), true);

    // All writers serialize on the event, then the ticket. Read time after acquiring both locks.
    var event = events.lock(purchases.eventId(request.ticketTypeId()));
    var ticket = tickets.lock(event.id(), request.ticketTypeId());
    var now = events.now();
    event.status().requirePurchasable(event.draft().schedule(), now);
    if (purchases.hasConfirmedOrder(userId, ticket.id())) {
      throw new PurchaseRuleViolation("LIMIT_REACHED", "每位用户对同一票种最多持有一张有效票");
    }
    purchases.decrementStock(ticket.id());
    var orderId = "ORD-" + UUID.randomUUID();
    purchases.insertOrder(orderId, userId, ticket.id(), ticket.definition().priceCent(), now);
    var receipt = new Receipt(orderId, ticket.id(), "CONFIRMED", ticket.definition().priceCent());
    String response;
    try {
      response = json.writeValueAsString(receipt);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Cannot serialize purchase receipt", failure);
    }
    purchases.succeed(userId, key, orderId, response);
    return new Outcome(response, false);
  }

  public record Receipt(String orderId, long ticketTypeId, String status, long amountCent) {}

  public record Outcome(String body, boolean replayed) {}
}
