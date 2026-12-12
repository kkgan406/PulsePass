package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pulsepass.order.IdempotencyBindingService;
import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdempotencyBindingTest extends EventHttpTestSupport {
  @Autowired IdempotencyBindingService bindings;
  @Autowired PlatformTransactionManager transactions;

  @Test
  void persistsCanonicalParameterEvenForNonexistentTicketAndRepeatedBinding() {
    bind(user("demo-user-1"), "stable", 999999L);
    bind(user("demo-user-1"), "stable", 999999L);

    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT ticket_type_id FROM idempotency_request", Long.class))
        .isEqualTo(999999L);
  }

  @Test
  void differentParameterCannotReplaceExistingBinding() {
    bind(user("demo-user-1"), "stable", 111L);

    assertThatThrownBy(() -> bind(user("demo-user-1"), "stable", 222L))
        .isInstanceOf(PurchaseRuleViolation.class)
        .satisfies(
            error ->
                assertThat(((PurchaseRuleViolation) error).code())
                    .isEqualTo("IDEMPOTENCY_CONFLICT"));
  }

  @Test
  void userAndCaseSensitiveKeyAreIndependent() {
    bind(user("demo-user-1"), "Key", 111L);
    bind(user("demo-user-1"), "key", 222L);
    bind(user("demo-user-2"), "Key", 333L);

    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(3);
  }

  @Test
  void bindingSurvivesCallingTransactionRollback() {
    var userId = user("demo-user-1");
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            tx -> {
              bind(userId, "survives", 111L);
              tx.setRollbackOnly();
            });

    assertThatThrownBy(() -> bind(userId, "survives", 222L))
        .isInstanceOf(PurchaseRuleViolation.class);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
  }

  private long user(String name) {
    return jdbc.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, name);
  }

  private void bind(long userId, String key, long ticketId) {
    bindings.bind(userId, new IdempotencyKey(key), new PurchaseRequest(ticketId));
  }
}
