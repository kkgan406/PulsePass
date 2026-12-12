package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.pulsepass.event.EventService;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import com.pulsepass.order.IdempotencyBindingService;
import com.pulsepass.order.PurchaseRepository;
import com.pulsepass.order.PurchaseService;
import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseConsistencyTest extends EventHttpTestSupport {
  @Autowired EventService events;
  @Autowired PurchaseService purchases;
  @Autowired IdempotencyBindingService bindings;
  @Autowired PlatformTransactionManager transactions;
  @MockitoSpyBean PurchaseRepository repository;

  @ParameterizedTest
  @ValueSource(strings = {"STOCK", "ORDER", "RESULT"})
  void exceptionAfterRealWriteRollsBackEntirePurchaseAndOriginalKeyCanRetry(String phase)
      throws Exception {
    long ticket = ticket(2);
    var failure =
        doAnswer(
            call -> {
              call.callRealMethod();
              throw new IllegalStateException("synthetic-private-failure");
            });
    switch (phase) {
      case "STOCK" -> failure.when(repository).decrementStock(anyLong());
      case "ORDER" ->
          failure.when(repository).insertOrder(anyString(), anyLong(), anyLong(), anyLong(), any());
      case "RESULT" -> failure.when(repository).succeed(anyLong(), any(), anyString(), anyString());
      default -> throw new AssertionError(phase);
    }

    var user = login("demo-user-1");
    var response =
        user.sendJson(
            "POST",
            "/api/orders",
            Map.of("ticketTypeId", ticket),
            true,
            Map.of("Idempotency-Key", "rollback"));

    assertThat(response.statusCode()).isEqualTo(500);
    assertThat(body(response).path("code").asText()).isEqualTo("INTERNAL_ERROR");
    assertThat(response.body()).doesNotContain("synthetic-private-failure", "stackTrace");
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("BOUND");
    assertThat(jdbc.queryForObject("SELECT success_body FROM idempotency_request", String.class))
        .isNull();
    invariant(ticket, 2, 0);
    reset(repository);
    assertThat(buy(userId("demo-user-1"), ticket, "rollback")).isEqualTo("NEW");
    invariant(ticket, 2, 1);
  }

  @Test
  void dependencyFailureKeepsBindingAndReturnsSafeRetriableError() throws Exception {
    long ticket = ticket(2);
    doThrow(
            new org.springframework.dao.DataAccessResourceFailureException(
                "synthetic-private-jdbc-url"))
        .when(repository)
        .lockBinding(anyLong(), any());
    var response =
        login("demo-user-1")
            .sendJson(
                "POST",
                "/api/orders",
                Map.of("ticketTypeId", ticket),
                true,
                Map.of("Idempotency-Key", "dependency"));
    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(body(response).path("code").asText()).isEqualTo("DEPENDENCY_UNAVAILABLE");
    assertThat(response.body()).doesNotContain("synthetic-private-jdbc-url", "stackTrace");
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("BOUND");
    invariant(ticket, 2, 0);
    reset(repository);
    assertThat(buy(userId("demo-user-1"), ticket, "dependency")).isEqualTo("NEW");
    invariant(ticket, 2, 1);
  }

  @Test
  void businessRejectionIsNotCachedAndOriginalBoundIntentCanSucceedAfterPublish() {
    var now = Instant.now();
    long event =
        events
            .create(
                new EventPatch(
                    "Draft",
                    "Synthetic",
                    "Venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    long ticket = events.addTicket(event, new TicketPatch("Ticket", 0L, 2)).id();
    long user = userId("demo-user-1");
    assertThat(buy(user, ticket, "later")).isEqualTo("EVENT_NOT_ON_SALE");
    events.publish(event);
    assertThat(buy(user, ticket, "later")).isEqualTo("NEW");
    assertThat(jdbc.queryForObject("SELECT amount_cent FROM purchase_order", Long.class)).isZero();
    invariant(ticket, 2, 1);
  }

  @Test
  void concurrentSameKeyConvergesOnOneSuccessAndHistoricalResult() throws Exception {
    long ticket = ticket(4);
    long user = userId("demo-user-1");
    var results =
        race(
            List.of(
                () -> buy(user, ticket, "same"),
                () -> buy(user, ticket, "same"),
                () -> buy(user, ticket, "same"),
                () -> buy(user, ticket, "same")));
    assertThat(results).containsExactlyInAnyOrder("NEW", "REPLAY", "REPLAY", "REPLAY");
    invariant(ticket, 4, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void concurrentDifferentKeysCannotBypassUserLimit() throws Exception {
    long ticket = ticket(4);
    long user = userId("demo-user-1");
    assertThat(race(List.of(() -> buy(user, ticket, "first"), () -> buy(user, ticket, "second"))))
        .containsExactlyInAnyOrder("NEW", "LIMIT_REACHED");
    invariant(ticket, 4, 1);
  }

  @Test
  void twoUsersCompeteForLastTicketWithoutOverselling() throws Exception {
    long ticket = ticket(1);
    long one = userId("demo-user-1");
    long two = userId("demo-user-2");
    assertThat(race(List.of(() -> buy(one, ticket, "shared"), () -> buy(two, ticket, "shared"))))
        .containsExactlyInAnyOrder("NEW", "OUT_OF_STOCK");
    invariant(ticket, 1, 1);
  }

  @Test
  void oldKeyReplaysHistoricalConfirmationAfterFixtureCancellationAndNewKeyCanRepurchase()
      throws Exception {
    long ticket = ticket(2);
    long user = userId("demo-user-1");
    var key = new IdempotencyKey("old");
    var request = new PurchaseRequest(ticket);
    var original = purchases.purchase(user, key, request);
    // Isolated fixture only: cancellation API and its business rules belong to M2.4.
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            tx -> {
              jdbc.update(
                  "UPDATE purchase_order SET status = 'CANCELLED', cancelled_at = UTC_TIMESTAMP(6)");
              jdbc.update(
                  "UPDATE ticket_type SET available_stock = available_stock + 1 WHERE id = ?",
                  ticket);
            });

    var replay = purchases.purchase(user, key, request);
    assertThat(replay.replayed()).isTrue();
    assertThat(json.readTree(replay.body())).isEqualTo(json.readTree(original.body()));
    assertThat(json.readTree(replay.body()).path("status").asText()).isEqualTo("CONFIRMED");
    invariant(ticket, 2, 0);
    assertThat(buy(user, ticket, "new")).isEqualTo("NEW");
    invariant(ticket, 2, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void databaseConstraintsRejectDuplicateActiveOrderAndNegativeStock() {
    long ticket = ticket(3);
    assertThat(buy(userId("demo-user-1"), ticket, "constraint")).isEqualTo("NEW");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO purchase_order (order_id, user_id, ticket_type_id, amount_cent, status, created_at) SELECT 'ORD-duplicate', user_id, ticket_type_id, amount_cent, 'CONFIRMED', created_at FROM purchase_order"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.update("UPDATE ticket_type SET available_stock = -1 WHERE id = ?", ticket))
        .isInstanceOf(DataAccessException.class)
        .rootCause()
        .isInstanceOfSatisfying(
            java.sql.SQLException.class, error -> assertThat(error.getErrorCode()).isEqualTo(3819));
    invariant(ticket, 3, 1);
  }

  @Test
  void purchaseAfterCompletedCloseIsRejected() {
    long ticket = ticket(2);
    long event =
        jdbc.queryForObject("SELECT event_id FROM ticket_type WHERE id = ?", Long.class, ticket);
    events.close(event);
    assertThat(buy(userId("demo-user-1"), ticket, "closed")).isEqualTo("EVENT_NOT_ON_SALE");
    invariant(ticket, 2, 0);
  }

  @Test
  void sameKeyLockWaitIsBoundedAndRetryConvergesAfterLockReleased() throws Exception {
    long ticket = ticket(2);
    long user = userId("demo-user-1");
    bindings.bind(user, new IdempotencyKey("busy"), new PurchaseRequest(ticket));
    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var holder =
          pool.submit(
              () ->
                  new TransactionTemplate(transactions)
                      .executeWithoutResult(
                          tx -> {
                            jdbc.queryForMap(
                                "SELECT * FROM idempotency_request WHERE user_id = ? AND request_key = 'busy' FOR UPDATE",
                                user);
                            locked.countDown();
                            try {
                              if (!release.await(20, TimeUnit.SECONDS))
                                throw new AssertionError("Lock release timeout");
                            } catch (InterruptedException interrupted) {
                              Thread.currentThread().interrupt();
                              throw new AssertionError(interrupted);
                            }
                          }));
      try {
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        var waiting = pool.submit(() -> buy(user, ticket, "busy"));
        assertThat(waiting.get(12, TimeUnit.SECONDS)).isEqualTo("REQUEST_IN_PROGRESS");
        invariant(ticket, 2, 0);
      } finally {
        release.countDown();
        holder.get(5, TimeUnit.SECONDS);
      }
    }
    assertThat(buy(user, ticket, "busy")).isEqualTo("NEW");
    assertThat(buy(user, ticket, "busy")).isEqualTo("REPLAY");
    invariant(ticket, 2, 1);
  }

  private long ticket(int stock) {
    var now = Instant.now();
    long event =
        events
            .create(
                new EventPatch(
                    "Test",
                    "Synthetic",
                    "Venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    long ticket = events.addTicket(event, new TicketPatch("Ticket", 19900L, stock)).id();
    events.publish(event);
    return ticket;
  }

  private long userId(String name) {
    return jdbc.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, name);
  }

  private String buy(long user, long ticket, String key) {
    try {
      return purchases
              .purchase(user, new IdempotencyKey(key), new PurchaseRequest(ticket))
              .replayed()
          ? "REPLAY"
          : "NEW";
    } catch (PurchaseRuleViolation failure) {
      return failure.code();
    } catch (com.pulsepass.event.domain.EventRuleViolation failure) {
      return failure.code();
    }
  }

  private List<String> race(List<Callable<String>> calls) throws Exception {
    var ready = new CountDownLatch(calls.size());
    var start = new CountDownLatch(1);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<Future<String>>();
      for (var call : calls)
        futures.add(
            pool.submit(
                () -> {
                  ready.countDown();
                  if (!start.await(5, TimeUnit.SECONDS))
                    throw new AssertionError("Race start timeout");
                  return call.call();
                }));
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      var results = new ArrayList<String>();
      for (var future : futures) results.add(future.get(15, TimeUnit.SECONDS));
      return results;
    } finally {
      start.countDown();
    }
  }

  private void invariant(long ticket, int total, int confirmed) {
    var row =
        jdbc.queryForMap(
            "SELECT t.total_stock, t.available_stock, (SELECT COUNT(*) FROM purchase_order o WHERE o.ticket_type_id = t.id AND o.status = 'CONFIRMED') AS confirmed FROM ticket_type t WHERE t.id = ?",
            ticket);
    assertThat(((Number) row.get("total_stock")).intValue()).isEqualTo(total);
    assertThat(((Number) row.get("confirmed")).intValue()).isEqualTo(confirmed);
    assertThat(((Number) row.get("available_stock")).intValue())
        .isEqualTo(total - confirmed)
        .isBetween(0, total);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT user_id, ticket_type_id FROM purchase_order WHERE status = 'CONFIRMED' GROUP BY user_id, ticket_type_id HAVING COUNT(*) > 1) duplicates",
                Integer.class))
        .isZero();
  }
}
