package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.pulsepass.order.PurchaseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdempotencyRecoveryTest extends ConcurrentScenarioSupport {
  @MockitoSpyBean PurchaseRepository purchases;

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void i01ParameterConflictPreservesSuccessfulOrBusinessRejectedBinding(boolean successful)
      throws Exception {
    var fixture = scenario("I01 canonical parameter conflict", 50, 7);
    var buyer = readyUser("demo-user-1");
    long boundTicket = successful ? fixture.primaryTicket() : Long.MAX_VALUE;
    var original = buyer.purchase(boundTicket, "i01-bound").call();
    assertThat(original.status()).isEqualTo(successful ? 201 : 404);
    if (!successful) assertThat(original.code()).isEqualTo("TICKET_TYPE_NOT_FOUND");
    var before = ledger().read();
    before.assertValid();
    var conflict = buyer.purchase(fixture.secondaryTicket(), "i01-bound").call();
    assertThat(conflict.status()).isEqualTo(409);
    assertThat(conflict.code()).isEqualTo("IDEMPOTENCY_CONFLICT");
    var retried = buyer.purchase(boundTicket, "i01-bound").call();
    assertThat(retried.status()).isEqualTo(successful ? 200 : 404);
    if (successful) assertThat(retried.body()).isEqualTo(original.body());
    else assertThat(retried.code()).isEqualTo("TICKET_TYPE_NOT_FOUND");
    assertThat(ledger().read()).isEqualTo(before);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(successful ? 1 : 0);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT ticket_type_id FROM idempotency_request", Long.class))
        .isEqualTo(boundTicket);
    assertThat(jdbc.queryForObject("SELECT user_id FROM idempotency_request", Long.class))
        .isEqualTo(buyer.userId());
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo(successful ? "SUCCEEDED" : "BOUND");
    System.out.printf(
        "I01 verified: originalStatus=%d conflictStatus=409 retryStatus=%d orderRows=%d bindingRows=1 available=%d%n",
        original.status(),
        retried.status(),
        successful ? 1 : 0,
        before.ticket(fixture.primaryTicket()).available());
  }

  @Test
  void i02OldSuccessfulKeyNeverRepurchasesAfterRealCancellation() throws Exception {
    var fixture = scenario("I02 historical replay after cancellation", 50, 7);
    var buyer = readyUser("demo-user-1");
    var original = buyer.purchase(fixture.primaryTicket(), "i02-original").call();
    assertThat(original.status()).isEqualTo(201);
    var cancelled = buyer.cancel(original.orderId()).call();
    assertThat(cancelled.status()).isEqualTo(200);
    assertThat(cancelled.body().path("status").asText()).isEqualTo("CANCELLED");
    var before = ledger().read();
    before.assertValid();
    assertThat(before.ticket(fixture.primaryTicket()).available()).isEqualTo(50);
    assertThat(before.ticket(fixture.primaryTicket()).confirmed()).isZero();
    assertThat(before.ticket(fixture.primaryTicket()).cancelled()).isEqualTo(1);
    var old = buyer.purchase(fixture.primaryTicket(), "i02-original").call();
    assertThat(old.status()).isEqualTo(200);
    assertThat(old.body()).isEqualTo(original.body());
    assertThat(ledger().read()).isEqualTo(before);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM purchase_order WHERE order_id = ?",
                String.class,
                original.orderId()))
        .isEqualTo("CANCELLED");
    var fresh = buyer.purchase(fixture.primaryTicket(), "i02-new-intent").call();
    assertThat(fresh.status()).isEqualTo(201);
    assertThat(fresh.orderId()).isNotEqualTo(original.orderId());
    var converged = ledger().read();
    converged.assertValid();
    assertThat(converged.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(converged.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(converged.ticket(fixture.primaryTicket()).cancelled()).isEqualTo(1);
    var replayAgain = buyer.purchase(fixture.primaryTicket(), "i02-original").call();
    assertThat(replayAgain.status()).isEqualTo(200);
    assertThat(replayAgain.body()).isEqualTo(original.body());
    assertThat(ledger().read()).isEqualTo(converged);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(2);
    System.out.println(
        "I02 verified: cancelStatus=200 oldReplayStatus=200 oldReplayAvailable=50 newStatus=201 finalAvailable=49 confirmed=1 cancelledOrders=1 orderRows=2");
  }

  @Test
  void i03DiscardedCompletedResponseRecoversOriginalPersistedOrderWithoutSecondDeduction()
      throws Exception {
    var fixture = scenario("I03 client discards completed response", 50, 7);
    var buyer = readyUser("demo-user-1");
    // Deliberately discard the complete HTTP result; this does not simulate a broken connection.
    buyer.purchase(fixture.primaryTicket(), "i03-lost-result").call();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    var storedId = jdbc.queryForObject("SELECT order_id FROM purchase_order", String.class);
    var storedResponse =
        json.readTree(
            jdbc.queryForObject("SELECT success_body FROM idempotency_request", String.class));
    var committed = ledger().read();
    committed.assertValid();
    assertThat(committed.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    var retry = buyer.purchase(fixture.primaryTicket(), "i03-lost-result").call();
    assertThat(retry.status()).isEqualTo(200);
    assertThat(retry.orderId()).isEqualTo(storedId);
    assertThat(retry.body()).isEqualTo(storedResponse);
    assertThat(retry.body().path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(retry.body().path("ticketTypeId").asLong()).isEqualTo(fixture.primaryTicket());
    assertThat(retry.body().path("amountCent").asLong()).isEqualTo(19900);
    assertThat(ledger().read()).isEqualTo(committed);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT user_id FROM purchase_order", Long.class))
        .isEqualTo(buyer.userId());
    System.out.println(
        "I03 verified: discardedResponses=1 retryStatus=200 available=49 confirmed=1 orderRows=1 bindingRows=1");
  }

  @Test
  void c06FailureAfterRealStockWriteRollsBackAndOriginalBoundIntentCanRecover() throws Exception {
    var fixture = scenario("C06 transaction failure recovery", 50, 7);
    var buyer = readyUser("demo-user-1");
    doAnswer(
            call -> {
              call.callRealMethod();
              throw new IllegalStateException("synthetic-private-after-stock-failure");
            })
        .when(purchases)
        .decrementStock(anyLong());
    var failed = buyer.purchase(fixture.primaryTicket(), "c06-original").call();
    assertThat(failed.status()).isEqualTo(500);
    assertThat(failed.code()).isEqualTo("INTERNAL_ERROR");
    assertThat(failed.body().toString())
        .doesNotContain("synthetic-private", "SQLException", "jdbc:");
    var rolledBack = ledger().read();
    rolledBack.assertValid();
    assertThat(rolledBack.ticket(fixture.primaryTicket()).available()).isEqualTo(50);
    assertThat(rolledBack.ticket(fixture.primaryTicket()).confirmed()).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("BOUND");
    assertThat(jdbc.queryForObject("SELECT success_body FROM idempotency_request", String.class))
        .isNull();
    assertThat(
            jdbc.queryForObject("SELECT success_order_id FROM idempotency_request", String.class))
        .isNull();
    var conflict = buyer.purchase(fixture.secondaryTicket(), "c06-original").call();
    assertThat(conflict.status()).isEqualTo(409);
    assertThat(conflict.code()).isEqualTo("IDEMPOTENCY_CONFLICT");
    reset(purchases);
    var recovered = buyer.purchase(fixture.primaryTicket(), "c06-original").call();
    assertThat(recovered.status()).isEqualTo(201);
    var replay = buyer.purchase(fixture.primaryTicket(), "c06-original").call();
    assertThat(replay.status()).isEqualTo(200);
    assertThat(replay.body()).isEqualTo(recovered.body());
    var settled = ledger().read();
    settled.assertValid();
    assertThat(settled.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(settled.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(settled.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject("SELECT success_order_id FROM idempotency_request", String.class))
        .isEqualTo(recovered.orderId());
    assertThat(
            json.readTree(
                jdbc.queryForObject("SELECT success_body FROM idempotency_request", String.class)))
        .isEqualTo(recovered.body());
    System.out.println(
        "C06 verified: failureStatus=500 failureAvailable=50 failureOrders=0 conflictStatus=409 retryStatus=201 replayStatus=200 available=49 confirmed=1 orderRows=1");
  }
}
