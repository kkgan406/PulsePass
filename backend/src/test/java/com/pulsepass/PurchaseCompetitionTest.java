package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.support.ConcurrentBatch;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseCompetitionTest extends ConcurrentScenarioSupport {
  @Test
  void c03TwentyIdenticalKeysConvergeOnOneDurableHistoricalReceipt() throws Exception {
    var fixture = scenario("C03 same-key competition", 50, 7);
    var buyer = readyUser("demo-user-1");
    String key = "c03-same-key";
    var calls = new ArrayList<Callable<Reply>>();
    for (int index = 0; index < 20; index++)
      calls.add(buyer.purchase(fixture.primaryTicket(), key));
    var results = ConcurrentBatch.run(calls, Duration.ofSeconds(30));
    assertThat(results).hasSize(20);
    long created = results.stream().filter(result -> result.status() == 201).count();
    long replayed = results.stream().filter(result -> result.status() == 200).count();
    long inProgress =
        results.stream()
            .filter(result -> result.status() == 409 && result.code().equals("REQUEST_IN_PROGRESS"))
            .count();
    assertThat(created).isEqualTo(1);
    assertThat(replayed + inProgress).isEqualTo(19);
    var original =
        results.stream().filter(result -> result.status() == 201).findFirst().orElseThrow();
    assertThat(original.body().path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(original.body().path("ticketTypeId").asLong()).isEqualTo(fixture.primaryTicket());
    assertThat(original.body().path("amountCent").asLong()).isEqualTo(19900);
    for (var result : results) {
      if (result.status() == 409) {
        assertThat(result.code()).isEqualTo("REQUEST_IN_PROGRESS");
        var retry = buyer.purchase(fixture.primaryTicket(), key).call();
        assertThat(retry.status()).isEqualTo(200);
        assertThat(retry.body()).isEqualTo(original.body());
      } else {
        assertThat(result.status()).isIn(200, 201);
        assertThat(result.body()).isEqualTo(original.body());
      }
    }
    var settled = buyer.purchase(fixture.primaryTicket(), key).call();
    assertThat(settled.status()).isEqualTo(200);
    assertThat(settled.body()).isEqualTo(original.body());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT user_id FROM purchase_order", Long.class))
        .isEqualTo(buyer.userId());
    assertThat(jdbc.queryForObject("SELECT order_id FROM purchase_order", String.class))
        .isEqualTo(original.orderId());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("SUCCEEDED");
    assertThat(
            jdbc.queryForObject("SELECT success_order_id FROM idempotency_request", String.class))
        .isEqualTo(original.orderId());
    assertThat(
            json.readTree(
                jdbc.queryForObject("SELECT success_body FROM idempotency_request", String.class)))
        .isEqualTo(original.body());
    var snapshot = ledger().read();
    snapshot.assertValid();
    assertThat(snapshot.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(snapshot.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(snapshot.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(snapshot.ticket(fixture.secondaryTicket()).confirmed()).isZero();
    System.out.printf(
        "C03 verified: requests=20 newOrders=%d replay=%d inProgress=%d postBatchRetries=%d available=49 systemErrors=0%n",
        created, replayed, inProgress, inProgress + 1);
  }

  @Test
  void c02TwentyDifferentKeysForOneUserCannotBypassActiveOrderLimit() throws Exception {
    var fixture = scenario("C02 different-key competition", 50, 7);
    var buyer = readyUser("demo-user-1");
    var calls = new ArrayList<Callable<Reply>>();
    for (int index = 0; index < 20; index++) {
      calls.add(buyer.purchase(fixture.primaryTicket(), "c02-request-" + index));
    }
    var results = ConcurrentBatch.run(calls, Duration.ofSeconds(30));
    assertThat(results).hasSize(20);
    assertThat(results.stream().filter(result -> result.status() == 201).count()).isEqualTo(1);
    assertThat(
            results.stream()
                .filter(result -> result.status() == 409 && result.code().equals("LIMIT_REACHED"))
                .count())
        .isEqualTo(19);
    assertThat(results)
        .allSatisfy(
            result -> {
              if (result.status() != 201) {
                assertThat(result.status()).isEqualTo(409);
                assertThat(result.code()).isEqualTo("LIMIT_REACHED");
              }
            });
    var receipt =
        results.stream().filter(result -> result.status() == 201).findFirst().orElseThrow();
    var order =
        jdbc.queryForMap(
            "SELECT user_id, ticket_type_id, amount_cent, status FROM purchase_order WHERE order_id = ?",
            receipt.orderId());
    assertThat(((Number) order.get("user_id")).longValue()).isEqualTo(buyer.userId());
    assertThat(((Number) order.get("ticket_type_id")).longValue())
        .isEqualTo(fixture.primaryTicket());
    assertThat(((Number) order.get("amount_cent")).longValue()).isEqualTo(19900);
    assertThat(order.get("status")).isEqualTo("CONFIRMED");
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(20);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                Integer.class))
        .isEqualTo(1);
    var snapshot = ledger().read();
    snapshot.assertValid();
    assertThat(snapshot.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(1);
    assertThat(snapshot.ticket(fixture.primaryTicket()).available()).isEqualTo(49);
    assertThat(snapshot.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(snapshot.ticket(fixture.secondaryTicket()).confirmed()).isZero();
    System.out.println(
        "C02 verified: requests=20 newOrders=1 limitReached=19 available=49 systemErrors=0");
  }

  @Test
  void c01TwoHundredDistinctUsersCompeteForFiftyTicketsWithoutSystemErrors() throws Exception {
    var fixture = scenario("C01 distinct-user competition", 50, 7);
    seedLoadUsers(200);
    var calls = new ArrayList<Callable<Reply>>();
    var users = new HashSet<Long>();
    var requestOwners = new ArrayList<Long>();
    for (int index = 1; index <= 200; index++) {
      var user = readyUser(String.format(Locale.ROOT, "load-user-%05d", index));
      assertThat(users.add(user.userId()))
          .as("Every participant must be a distinct authenticated user")
          .isTrue();
      calls.add(user.purchase(fixture.primaryTicket(), "c01-request-" + index));
      requestOwners.add(user.userId());
      if (index % 50 == 0) System.out.printf("C01 prepared authenticated users: %d/200%n", index);
    }
    var results = ConcurrentBatch.run(calls, Duration.ofSeconds(30));
    assertThat(results).hasSize(200);
    assertThat(results.stream().filter(result -> result.status() == 201).count()).isEqualTo(50);
    assertThat(
            results.stream()
                .filter(result -> result.status() == 409 && result.code().equals("OUT_OF_STOCK"))
                .count())
        .isEqualTo(150);
    assertThat(results)
        .allSatisfy(
            result -> {
              if (result.status() == 201) {
                assertThat(result.body().path("status").asText()).isEqualTo("CONFIRMED");
                assertThat(result.body().path("ticketTypeId").asLong())
                    .isEqualTo(fixture.primaryTicket());
                assertThat(result.body().path("amountCent").asLong()).isEqualTo(19900);
                var stored =
                    jdbc.queryForMap(
                        "SELECT ticket_type_id, amount_cent, status FROM purchase_order WHERE order_id = ?",
                        result.orderId());
                assertThat(((Number) stored.get("ticket_type_id")).longValue())
                    .isEqualTo(fixture.primaryTicket());
                assertThat(((Number) stored.get("amount_cent")).longValue()).isEqualTo(19900);
                assertThat(stored.get("status")).isEqualTo("CONFIRMED");
              } else {
                assertThat(result.status()).isEqualTo(409);
                assertThat(result.code()).isEqualTo("OUT_OF_STOCK");
              }
            });
    assertThat(
            results.stream()
                .filter(result -> result.status() == 201)
                .map(Reply::orderId)
                .distinct()
                .count())
        .isEqualTo(50);
    for (int index = 0; index < results.size(); index++) {
      var result = results.get(index);
      if (result.status() == 201) {
        assertThat(
                jdbc.queryForObject(
                    "SELECT user_id FROM purchase_order WHERE order_id = ?",
                    Long.class,
                    result.orderId()))
            .as("Persisted owner must match the authenticated request participant")
            .isEqualTo(requestOwners.get(index));
      }
    }
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(50);
    var snapshot = ledger().read();
    snapshot.assertValid();
    assertThat(snapshot.ticket(fixture.primaryTicket()).confirmed()).isEqualTo(50);
    assertThat(snapshot.ticket(fixture.primaryTicket()).available()).isZero();
    assertThat(snapshot.ticket(fixture.primaryTicket()).cancelled()).isZero();
    assertThat(snapshot.ticket(fixture.secondaryTicket()).available()).isEqualTo(7);
    assertThat(snapshot.ticket(fixture.secondaryTicket()).confirmed()).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isEqualTo(200);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                Integer.class))
        .isEqualTo(50);
    System.out.println(
        "C01 verified: requests=200 newOrders=50 outOfStock=150 available=0 systemErrors=0");
  }
}
