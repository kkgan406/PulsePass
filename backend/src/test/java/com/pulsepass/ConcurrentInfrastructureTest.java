package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pulsepass.support.ConcurrentBatch;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConcurrentInfrastructureTest extends ConcurrentScenarioSupport {
  @Test
  void independentScenariosAndPreparedUsersExerciseRealHttpWithoutSharingInventory()
      throws Exception {
    var one = scenario("First isolated scenario", 3, 7);
    var two = scenario("Second isolated scenario", 3, 7);
    assertThat(one.eventId()).isNotEqualTo(two.eventId());
    assertThat(
            List.of(
                one.primaryTicket(),
                one.secondaryTicket(),
                two.primaryTicket(),
                two.secondaryTicket()))
        .doesNotHaveDuplicates();
    seedLoadUsers(2);
    var buyer = readyUser("load-user-00001");
    var other = readyUser("load-user-00002");
    assertThat(buyer.userId()).isNotEqualTo(other.userId());
    var results =
        ConcurrentBatch.run(
            List.of(
                buyer.purchase(one.primaryTicket(), "fixture-primary"),
                other.purchase(one.secondaryTicket(), "fixture-secondary")),
            Duration.ofSeconds(20));
    assertThat(results).extracting(Reply::status).containsExactly(201, 201);
    assertThat(results)
        .extracting(result -> result.body().path("amountCent").asLong())
        .containsExactly(19900L, 39900L);
    assertThat(results)
        .extracting(Reply::orderId)
        .doesNotHaveDuplicates()
        .allSatisfy(id -> assertThat(id).startsWith("ORD-"));
    var snapshot = ledger().read();
    snapshot.assertValid();
    assertThat(snapshot.balances()).hasSize(4);
    assertThat(snapshot.ticket(one.primaryTicket()).available()).isEqualTo(2);
    assertThat(snapshot.ticket(one.secondaryTicket()).available()).isEqualTo(6);
    assertThat(snapshot.ticket(two.primaryTicket()).available()).isEqualTo(3);
    assertThat(snapshot.ticket(two.secondaryTicket()).available()).isEqualTo(7);
  }

  @Test
  void checkerDetectsCommittedStockDeductionWithoutAnOrder() {
    var fixture = scenario("Deliberately broken ledger", 3, 7);
    jdbc.update(
        "UPDATE ticket_type SET available_stock = available_stock - 1 WHERE id = ?",
        fixture.primaryTicket());
    var snapshot = ledger().read();
    assertThat(snapshot.ticket(fixture.primaryTicket()).confirmed()).isZero();
    assertThat(snapshot.ticket(fixture.primaryTicket()).available()).isEqualTo(2);
    assertThatThrownBy(snapshot::assertValid).isInstanceOf(AssertionError.class);
  }

  @Test
  void cancelledHistoryIsExcludedAndMissingRefundIsDetected() throws Exception {
    var fixture = scenario("Cancelled history", 3, 7);
    var buyer = readyUser("demo-user-1");
    var purchase =
        ConcurrentBatch.run(
                List.of(buyer.purchase(fixture.primaryTicket(), "fixture-cancel")),
                Duration.ofSeconds(20))
            .getFirst();
    assertThat(purchase.status()).isEqualTo(201);
    var cancel =
        ConcurrentBatch.run(List.of(buyer.cancel(purchase.orderId())), Duration.ofSeconds(20))
            .getFirst();
    assertThat(cancel.status()).isEqualTo(200);
    var snapshot = ledger().read();
    snapshot.assertValid();
    var balance = snapshot.ticket(fixture.primaryTicket());
    assertThat(balance.cancelled()).isEqualTo(1);
    assertThat(balance.confirmed()).isZero();
    assertThat(balance.available()).isEqualTo(3);
    jdbc.update(
        "UPDATE ticket_type SET available_stock = available_stock - 1 WHERE id = ?",
        fixture.primaryTicket());
    assertThatThrownBy(() -> ledger().read().assertValid()).isInstanceOf(AssertionError.class);
  }

  @Test
  void absentExpectedTicketCannotBeSilentlyAccepted() {
    scenario("Expected fixture", 3, 7);
    var snapshot = ledger().read();
    assertThatThrownBy(() -> snapshot.ticket(Long.MAX_VALUE)).isInstanceOf(AssertionError.class);
  }
}
