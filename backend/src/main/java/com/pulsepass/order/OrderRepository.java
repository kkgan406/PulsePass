package com.pulsepass.order;

import com.pulsepass.order.domain.OrderStatus;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class OrderRepository {
  private final JdbcTemplate jdbc;
  private static final RowMapper<OrderView> MAPPER =
      (row, index) -> {
        var cancelled = row.getObject("cancelled_at", LocalDateTime.class);
        return new OrderView(
            row.getString("order_id"),
            row.getLong("user_id"),
            row.getLong("ticket_type_id"),
            row.getLong("amount_cent"),
            OrderStatus.valueOf(row.getString("status")),
            row.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
            cancelled == null ? null : cancelled.toInstant(ZoneOffset.UTC));
      };

  public OrderRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public OrderView findOwned(long userId, String orderId) {
    var rows =
        jdbc.query(
            "SELECT * FROM purchase_order WHERE user_id = ? AND order_id = ?",
            MAPPER,
            userId,
            orderId);
    if (rows.isEmpty()) throw new PurchaseRuleViolation("ORDER_NOT_FOUND", "订单不存在");
    return rows.getFirst();
  }

  public long countOwned(long userId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM purchase_order WHERE user_id = ?", Long.class, userId);
  }

  public Reference referenceOwned(long userId, String orderId) {
    var rows =
        jdbc.query(
            "SELECT o.ticket_type_id, t.event_id FROM purchase_order o JOIN ticket_type t ON t.id = o.ticket_type_id WHERE o.user_id = ? AND o.order_id = ?",
            (row, index) -> new Reference(row.getLong("ticket_type_id"), row.getLong("event_id")),
            userId,
            orderId);
    if (rows.isEmpty()) throw new PurchaseRuleViolation("ORDER_NOT_FOUND", "订单不存在");
    return rows.getFirst();
  }

  public OrderView lockOwned(long userId, String orderId) {
    var rows =
        jdbc.query(
            "SELECT * FROM purchase_order WHERE user_id = ? AND order_id = ? FOR UPDATE",
            MAPPER,
            userId,
            orderId);
    if (rows.isEmpty()) throw new PurchaseRuleViolation("ORDER_NOT_FOUND", "订单不存在");
    return rows.getFirst();
  }

  public void markCancelled(long userId, String orderId, Instant now) {
    if (jdbc.update(
            "UPDATE purchase_order SET status = 'CANCELLED', cancelled_at = ? WHERE user_id = ? AND order_id = ? AND status = 'CONFIRMED'",
            LocalDateTime.ofInstant(now, ZoneOffset.UTC),
            userId,
            orderId)
        != 1) {
      throw new IllegalStateException("Cancellation did not update exactly one confirmed order");
    }
  }

  public void restoreStock(long ticketId) {
    if (jdbc.update(
            "UPDATE ticket_type SET available_stock = available_stock + 1 WHERE id = ? AND available_stock < total_stock",
            ticketId)
        != 1) {
      throw new IllegalStateException("Cancellation could not return exactly one ticket");
    }
  }

  public record Reference(long ticketTypeId, long eventId) {}

  public List<OrderView> pageOwned(long userId, int size, long offset) {
    return jdbc.query(
        "SELECT * FROM purchase_order WHERE user_id = ? ORDER BY created_at DESC, order_id DESC LIMIT ? OFFSET ?",
        MAPPER,
        userId,
        size,
        offset);
  }
}
