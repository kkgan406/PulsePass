package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.support.ConcurrentBatch;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CancellationCompetitionTest extends ConcurrentScenarioSupport {
  @Test
  void c05CancellationRacingRepurchaseHasLegalCommittedStateAndSafeConvergence() throws Exception {
    var fixture = scenario("C05 cancellation and repurchase competition", 50, 7);
    var buyer = readyUser("demo-user-1");
    String originalKey = "c05-original";
    String newKey = "c05-new-intent";
    var original = buyer.purchase(fixture.primaryTicket(), originalKey).call();
    assertThat(original.status()).isEqualTo(201);
    var before = ledger().read();
    before.assertValid();
    assertThat(before.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(before.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    var results =
        ConcurrentBatch.run(
            List.of(
                buyer.cancel(original.orderId()), buyer.purchase(fixture.primaryTicket(), newKey)),
            Duration.ofSeconds(30));
    assertThat(results).hasSize(2);
    var cancellation = results.get(0);
    var attempt = results.get(1);
    assertThat(cancellation.status()).isEqualTo(200);
    assertThat(cancellation.orderId()).isEqualTo(original.orderId());
    assertThat(cancellation.body().path("status").asText()).isEqualTo("CANCELLED");
    assertThat(cancellation.body().path("cancelledAt").asText()).isNotBlank();
    assertThat(cancellation.body().path("userId").asLong()).isEqualTo(buyer.userId());
    assertThat(attempt.status()).isIn(201, 409);
    boolean purchased = attempt.status() == 201;
    if (purchased) {
      assertThat(attempt.orderId()).isNotEqualTo(original.orderId());
      assertThat(attempt.body().path("status").asText()).isEqualTo("CONFIRMED");
    } else {
      assertThat(attempt.code()).isEqualTo("LIMIT_REACHED");
    }
    // Check the committed race outcome before a retry could mask an invalid intermediate state.
    var raced = ledger().read();
    raced.assertValid();
    assertThat(raced.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(purchased ? 1 : 0);
    assertThat(raced.ticket(fixture.primaryTicket()).available()).isEqualTo(purchased ? 49 : 50);
    assertThat(raced.ticket(fixture.primaryTicket()).cancelled()).isEqualTo(1);
    assertThat(raced.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(raced.ticket(fixture.secondaryTicket()).confirmed()).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(purchased ? 2 : 1);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM purchase_order WHERE order_id = ?",
                String.class,
                original.orderId()))
        .isEqualTo("CANCELLED");
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                Integer.class))
        .isEqualTo(purchased ? 2 : 1);
    var settled = buyer.purchase(fixture.primaryTicket(), newKey).call();
    assertThat(settled.status()).isEqualTo(purchased ? 200 : 201);
    if (purchased) assertThat(settled.body()).isEqualTo(attempt.body());
    assertThat(settled.orderId()).isNotEqualTo(original.orderId());
    assertThat(settled.body().path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(settled.body().path("ticketTypeId").asLong()).isEqualTo(fixture.primaryTicket());
    assertThat(settled.body().path("amountCent").asLong()).isEqualTo(19900);
    var stored =
        jdbc.queryForMap(
            "SELECT user_id, ticket_type_id, amount_cent, status, cancelled_at FROM purchase_order WHERE order_id = ?",
            settled.orderId());
    assertThat(((Number) stored.get("user_id")).longValue()).isEqualTo(buyer.userId());
    assertThat(((Number) stored.get("ticket_type_id")).longValue())
        .isEqualTo(fixture.primaryTicket());
    assertThat(((Number) stored.get("amount_cent")).longValue()).isEqualTo(19900);
    assertThat(stored.get("status")).isEqualTo("CONFIRMED");
    assertThat(stored.get("cancelled_at")).isNull();
    var converged = ledger().read();
    converged.assertValid();
    assertThat(converged.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(converged.ticket(fixture.primaryTicket()).cancelled()).isEqualTo(1);
    assertThat(converged.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(converged.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    var oldCancellation = buyer.cancel(original.orderId()).call();
    assertThat(oldCancellation.status()).isEqualTo(200);
    assertThat(oldCancellation.body()).isEqualTo(cancellation.body());
    var oldReplay = buyer.purchase(fixture.primaryTicket(), originalKey).call();
    assertThat(oldReplay.status()).isEqualTo(200);
    assertThat(oldReplay.body()).isEqualTo(original.body());
    assertThat(ledger().read()).isEqualTo(converged);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                Integer.class))
        .isEqualTo(2);
    System.out.printf(
        "C05 verified: requests=2 cancelStatus=200 repurchaseStatus=%d raceConfirmed=%d raceAvailable=%d settleStatus=%d finalConfirmed=1 cancelledOrders=1 available=49 orderRows=2 systemErrors=0%n",
        attempt.status(),
        raced.ticket(fixture.primaryTicket()).confirmed(),
        raced.ticket(fixture.primaryTicket()).available(),
        settled.status());
  }

  @Test
  void c04TwentyCancellationsReturnOnePersistedResultAndRestoreExactlyOneTicket() throws Exception {
    var fixture = scenario("C04 cancellation competition", 50, 7);
    var buyer = readyUser("demo-user-1");
    var purchase = buyer.purchase(fixture.primaryTicket(), "c04-original").call();
    assertThat(purchase.status()).isEqualTo(201);
    var before = ledger().read();
    before.assertValid();
    assertThat(before.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(before.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    var calls = new ArrayList<Callable<Reply>>();
    for (int index = 0; index < 20; index++) calls.add(buyer.cancel(purchase.orderId()));
    var results = ConcurrentBatch.run(calls, Duration.ofSeconds(30));
    assertThat(results).hasSize(20);
    var first = results.getFirst();
    assertThat(first.status()).isEqualTo(200);
    assertThat(first.body().path("status").asText()).isEqualTo("CANCELLED");
    assertThat(first.orderId()).isEqualTo(purchase.orderId());
    assertThat(first.body().path("userId").asLong()).isEqualTo(buyer.userId());
    assertThat(first.body().path("ticketTypeId").asLong()).isEqualTo(fixture.primaryTicket());
    assertThat(first.body().path("amountCent").asLong()).isEqualTo(19900);
    var cancelledAt = Instant.parse(first.body().path("cancelledAt").asText());
    assertThat(cancelledAt)
        .isAfterOrEqualTo(Instant.parse(first.body().path("createdAt").asText()));
    assertThat(results)
        .allSatisfy(
            result -> {
              assertThat(result.status()).isEqualTo(200);
              assertThat(result.body()).isEqualTo(first.body());
            });
    var stored =
        jdbc.queryForMap(
            "SELECT user_id, ticket_type_id, amount_cent, status, created_at, cancelled_at FROM purchase_order WHERE order_id = ?",
            purchase.orderId());
    assertThat(stored.get("status")).isEqualTo("CANCELLED");
    assertThat(((Number) stored.get("user_id")).longValue()).isEqualTo(buyer.userId());
    assertThat(((Number) stored.get("ticket_type_id")).longValue())
        .isEqualTo(fixture.primaryTicket());
    var savedTime =
        jdbc.queryForObject(
                "SELECT cancelled_at FROM purchase_order WHERE order_id = ?",
                java.time.LocalDateTime.class,
                purchase.orderId())
            .toInstant(java.time.ZoneOffset.UTC);
    assertThat(savedTime).isEqualTo(cancelledAt);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    var after = ledger().read();
    after.assertValid();
    assertThat(after.ticket(fixture.primaryTicket()).available()).isEqualTo(50);
    assertThat(
            after.ticket(fixture.primaryTicket()).available()
                - before.ticket(fixture.primaryTicket()).available())
        .isEqualTo(1);
    assertThat(after.ticket(fixture.primaryTicket()).confirmed()).isZero();
    assertThat(after.ticket(fixture.primaryTicket()).cancelled()).isEqualTo(1);
    assertThat(after.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(after.ticket(fixture.secondaryTicket()).confirmed()).isZero();
    var repeat = buyer.cancel(purchase.orderId()).call();
    assertThat(repeat.status()).isEqualTo(200);
    assertThat(repeat.body()).isEqualTo(first.body());
    var oldReplay = buyer.purchase(fixture.primaryTicket(), "c04-original").call();
    assertThat(oldReplay.status()).isEqualTo(200);
    assertThat(oldReplay.body()).isEqualTo(purchase.body());
    assertThat(ledger().read()).isEqualTo(after);
    System.out.println(
        "C04 verified: requests=20 cancelledResponses=20 cancelledOrders=1 confirmed=0 beforeAvailable=49 available=50 restored=1 systemErrors=0");
  }
}
