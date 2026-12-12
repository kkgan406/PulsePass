package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.support.ConcurrentBatch;
import com.pulsepass.support.PurchaseLoadPlan;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseLoadDataHttpTest extends ConcurrentScenarioSupport {
  @Test
  void warmupAndMeasuredIntentsAllCreateDurableOrdersWithoutLimitOrStockRejections()
      throws Exception {
    var warmup = scenario("Load warmup allocation", 2, 2);
    var measured = scenario("Load measured allocation", 2, 2);
    var plan =
        new PurchaseLoadPlan(
            UUID.randomUUID(),
            2,
            List.of("demo-user-1", "demo-user-2"),
            List.of(warmup.primaryTicket(), warmup.secondaryTicket()),
            List.of(measured.primaryTicket(), measured.secondaryTicket()));
    var users = List.of(readyUser("demo-user-1"), readyUser("demo-user-2"));
    var orderIds = new HashSet<String>();
    for (var phase : PurchaseLoadPlan.Phase.values()) {
      for (int iteration = 0; iteration < 2; iteration++) {
        var calls = new ArrayList<Callable<Reply>>();
        for (int vu = 0; vu < 2; vu++) {
          var intent = plan.intent(vu, phase, iteration);
          calls.add(users.get(vu).purchase(intent.ticketId(), intent.key()));
        }
        var replies = ConcurrentBatch.run(calls, Duration.ofSeconds(30));
        for (int vu = 0; vu < 2; vu++) {
          var reply = replies.get(vu);
          var intent = plan.intent(vu, phase, iteration);
          assertThat(reply.status()).isEqualTo(201);
          assertThat(reply.body().path("ticketTypeId").asLong()).isEqualTo(intent.ticketId());
          assertThat(reply.body().path("status").asText()).isEqualTo("CONFIRMED");
          assertThat(orderIds.add(reply.orderId())).isTrue();
          var row =
              jdbc.queryForMap(
                  "SELECT user_id, ticket_type_id FROM purchase_order WHERE order_id = ?",
                  reply.orderId());
          assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(users.get(vu).userId());
          assertThat(((Number) row.get("ticket_type_id")).longValue()).isEqualTo(intent.ticketId());
        }
      }
      var snapshot = ledger().read();
      snapshot.assertValid();
      assertThat(snapshot.ticket(warmup.primaryTicket()).confirmed()).isEqualTo(2);
      assertThat(snapshot.ticket(warmup.secondaryTicket()).confirmed()).isEqualTo(2);
      assertThat(snapshot.ticket(measured.primaryTicket()).confirmed())
          .isEqualTo(phase == PurchaseLoadPlan.Phase.WARMUP ? 0 : 2);
      assertThat(snapshot.ticket(measured.secondaryTicket()).confirmed())
          .isEqualTo(phase == PurchaseLoadPlan.Phase.WARMUP ? 0 : 2);
    }
    assertThat(orderIds).hasSize(8);
    var first = plan.intent(0, PurchaseLoadPlan.Phase.WARMUP, 0);
    var replay = users.getFirst().purchase(first.ticketId(), first.key()).call();
    assertThat(replay.status()).isEqualTo(200);
    assertThat(orderIds).contains(replay.orderId());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(8);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_request WHERE state = 'SUCCEEDED'",
                Integer.class))
        .isEqualTo(8);
    ledger().read().assertValid();
  }
}
