package com.pulsepass.order;

import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdempotencyBindingService {
  private final JdbcTemplate jdbc;

  public IdempotencyBindingService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      timeout = 5)
  public void bind(long userId, IdempotencyKey key, PurchaseRequest request) {
    var existing = find(userId, key);
    if (existing == null) {
      try {
        jdbc.update(
            "INSERT INTO idempotency_request (user_id, operation, request_key, ticket_type_id) VALUES (?, 'PURCHASE', ?, ?)",
            userId,
            key.value(),
            request.ticketTypeId());
        return;
      } catch (DuplicateKeyException race) {
        existing = find(userId, key);
        if (existing == null) throw race;
      }
    }
    if (!existing.equals(request.ticketTypeId())) {
      throw new PurchaseRuleViolation("IDEMPOTENCY_CONFLICT", "此幂等 Key 已绑定其他购票参数");
    }
  }

  private Long find(long userId, IdempotencyKey key) {
    var rows =
        jdbc.queryForList(
            "SELECT ticket_type_id FROM idempotency_request WHERE user_id = ? AND operation = 'PURCHASE' AND request_key = ?",
            Long.class,
            userId,
            key.value());
    return rows.isEmpty() ? null : rows.getFirst();
  }
}
