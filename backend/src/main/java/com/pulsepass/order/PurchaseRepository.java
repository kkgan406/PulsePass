package com.pulsepass.order;

import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PurchaseRepository {
  private final JdbcTemplate jdbc;

  public PurchaseRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Binding lockBinding(long userId, IdempotencyKey key) {
    return jdbc.queryForObject(
        "SELECT ticket_type_id, success_body FROM idempotency_request WHERE user_id = ? AND operation = 'PURCHASE' AND request_key = ? FOR UPDATE",
        (row, index) -> new Binding(row.getLong("ticket_type_id"), row.getString("success_body")),
        userId,
        key.value());
  }

  public long eventId(long ticketId) {
    var rows =
        jdbc.queryForList("SELECT event_id FROM ticket_type WHERE id = ?", Long.class, ticketId);
    if (rows.isEmpty()) throw new PurchaseRuleViolation("TICKET_TYPE_NOT_FOUND", "票种不存在");
    return rows.getFirst();
  }

  public boolean hasConfirmedOrder(long userId, long ticketId) {
    return jdbc.queryForObject(
            "SELECT COUNT(*) FROM purchase_order WHERE user_id = ? AND ticket_type_id = ? AND status = 'CONFIRMED'",
            Integer.class,
            userId,
            ticketId)
        > 0;
  }

  public void decrementStock(long ticketId) {
    if (jdbc.update(
            "UPDATE ticket_type SET available_stock = available_stock - 1 WHERE id = ? AND available_stock > 0",
            ticketId)
        != 1) {
      throw new PurchaseRuleViolation("OUT_OF_STOCK", "当前票种已售罄");
    }
  }

  public void insertOrder(String orderId, long userId, long ticketId, long amount, Instant now) {
    jdbc.update(
        "INSERT INTO purchase_order (order_id, user_id, ticket_type_id, amount_cent, status, created_at) VALUES (?, ?, ?, ?, 'CONFIRMED', ?)",
        orderId,
        userId,
        ticketId,
        amount,
        LocalDateTime.ofInstant(now, ZoneOffset.UTC));
  }

  public void succeed(long userId, IdempotencyKey key, String orderId, String response) {
    if (jdbc.update(
            "UPDATE idempotency_request SET state = 'SUCCEEDED', success_order_id = ?, success_body = ? WHERE user_id = ? AND operation = 'PURCHASE' AND request_key = ? AND state = 'BOUND'",
            orderId,
            response,
            userId,
            key.value())
        != 1) {
      throw new IllegalStateException("Missing pending purchase binding");
    }
  }

  public record Binding(long ticketTypeId, String successBody) {}
}
