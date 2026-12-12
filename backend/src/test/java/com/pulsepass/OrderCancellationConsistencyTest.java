package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.pulsepass.order.OrderCancellationService;
import com.pulsepass.order.OrderRepository;
import com.pulsepass.order.PurchaseService;
import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderCancellationConsistencyTest extends OrderHttpTestSupport {
  @Autowired OrderCancellationService cancellations;
  @Autowired PurchaseService purchases;
  @Autowired PlatformTransactionManager transactions;
  @MockitoSpyBean OrderRepository orders;

  @ParameterizedTest
  @ValueSource(strings = {"STATUS", "STOCK"})
  void realWriteFailureRollsBackCancellationAndStockAndCanRetrySameOrder(String phase)
      throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var receipt = purchased(user, ticket, "purchase");
    var id = receipt.path("orderId").asText();
    var fault =
        doAnswer(
            call -> {
              call.callRealMethod();
              throw new IllegalStateException("synthetic-private-cancel-failure");
            });
    if (phase.equals("STATUS")) fault.when(orders).markCancelled(anyLong(), anyString(), any());
    else fault.when(orders).restoreStock(anyLong());

    var response = user.sendJson("POST", "/api/orders/" + id + "/cancel", Map.of(), true);
    error(response, 500, "INTERNAL_ERROR");
    assertThat(response.body()).doesNotContain("synthetic-private-cancel-failure");
    var current = body(user.get("/api/orders/" + id));
    assertThat(current.path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(current.path("cancelledAt").isNull()).isTrue();
    invariant(ticket, 2, 1);
    assertThat(body(buy(user, ticket, "purchase"))).isEqualTo(receipt);
    reset(orders);
    assertThat(user.sendJson("POST", "/api/orders/" + id + "/cancel", Map.of(), true).statusCode())
        .isEqualTo(200);
    invariant(ticket, 2, 0);
  }

  @Test
  void concurrentCancellationReturnsSamePersistedResultAndOnlyOneStock() throws Exception {
    long ticket = ticket(2);
    var receipt = purchased(login("demo-user-1"), ticket, "cancel-race");
    String id = receipt.path("orderId").asText();
    long userId = userId();
    var results =
        race(() -> cancellations.cancel(userId, id), () -> cancellations.cancel(userId, id));
    assertThat(results.get(0)).isEqualTo(results.get(1));
    assertThat(results.get(0).status().name()).isEqualTo("CANCELLED");
    assertThat(results.get(0).cancelledAt()).isNotNull();
    invariant(ticket, 2, 0);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void cancellationRacingRepurchaseConvergesWithoutDuplicateActiveOrders() throws Exception {
    long ticket = ticket(2);
    var receipt = purchased(login("demo-user-1"), ticket, "old");
    String id = receipt.path("orderId").asText();
    long userId = userId();
    var key = new IdempotencyKey("new");
    var request = new PurchaseRequest(ticket);
    var results =
        race(
            () -> {
              cancellations.cancel(userId, id);
              return "CANCELLED";
            },
            () -> {
              try {
                purchases.purchase(userId, key, request);
                return "NEW";
              } catch (PurchaseRuleViolation failure) {
                return failure.code();
              }
            });
    assertThat(results.get(0)).isEqualTo("CANCELLED");
    assertThat(results.get(1)).isIn("NEW", "LIMIT_REACHED");
    var settled = purchases.purchase(userId, key, request);
    assertThat(settled.replayed()).isEqualTo(results.get(1).equals("NEW"));
    invariant(ticket, 2, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
    assertThat(json.readTree(purchases.purchase(userId, new IdempotencyKey("old"), request).body()))
        .isEqualTo(receipt);
    assertThat(cancellations.cancel(userId, id).status().name()).isEqualTo("CANCELLED");
    invariant(ticket, 2, 1);
  }

  @Test
  void cancellationWaitingForEventLockRechecksUpdatedDeadline() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    String id = purchased(user, ticket, "deadline").path("orderId").asText();
    long event =
        jdbc.queryForObject("SELECT event_id FROM ticket_type WHERE id = ?", Long.class, ticket);
    var held = new CountDownLatch(1);
    var referenceRead = new CountDownLatch(1);
    doAnswer(
            call -> {
              var result = call.callRealMethod();
              referenceRead.countDown();
              return result;
            })
        .when(orders)
        .referenceOwned(anyLong(), anyString());
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var holder =
          pool.submit(
              () ->
                  new TransactionTemplate(transactions)
                      .executeWithoutResult(
                          tx -> {
                            jdbc.queryForMap(
                                "SELECT id FROM activity_event WHERE id = ? FOR UPDATE", event);
                            held.countDown();
                            await(referenceRead);
                            // Isolated fixture advances the schedule while holding the real event
                            // lock.
                            jdbc.update(
                                "UPDATE activity_event SET sale_starts_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 3 HOUR), sale_ends_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 2 HOUR), event_starts_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 HOUR) WHERE id = ?",
                                event);
                          }));
      assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
      var waiting =
          pool.submit(() -> user.sendJson("POST", "/api/orders/" + id + "/cancel", Map.of(), true));
      holder.get(10, TimeUnit.SECONDS);
      error(waiting.get(10, TimeUnit.SECONDS), 409, "CANCELLATION_DEADLINE_PASSED");
    }
    invariant(ticket, 2, 1);
  }

  private long userId() {
    return jdbc.queryForObject(
        "SELECT id FROM app_user WHERE username = 'demo-user-1'", Long.class);
  }

  private <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var one =
          pool.submit(
              () -> {
                ready.countDown();
                await(start);
                return first.call();
              });
      var two =
          pool.submit(
              () -> {
                ready.countDown();
                await(start);
                return second.call();
              });
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
    } finally {
      start.countDown();
    }
  }

  private void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Synchronization timeout");
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new AssertionError(failure);
    }
  }
}
