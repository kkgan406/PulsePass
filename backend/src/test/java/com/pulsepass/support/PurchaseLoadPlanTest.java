package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PurchaseLoadPlanTest {
  private final UUID run = UUID.fromString("12345678-1234-1234-1234-123456789abc");

  private PurchaseLoadPlan small() {
    return new PurchaseLoadPlan(run, 2, List.of("a", "b"), List.of(11L), List.of(21L, 22L));
  }

  @ParameterizedTest
  @ValueSource(ints = {10, 50, 100})
  void everyIntentIsANewHoldingWithEnoughInventoryAtAllThreeLoads(int vus) {
    var users = IntStream.range(0, 200).mapToObj(i -> "user-" + i).toList();
    var plan = new PurchaseLoadPlan(run, vus, users, List.of(11L, 12L), List.of(21L, 22L, 23L));
    var holdings = new HashSet<String>();
    var keys = new HashSet<String>();
    for (int vu = 0; vu < vus; vu++) {
      for (var phase : PurchaseLoadPlan.Phase.values()) {
        int count = phase == PurchaseLoadPlan.Phase.WARMUP ? 2 : 3;
        for (int iteration = 0; iteration < count; iteration++) {
          var intent = plan.intent(vu, phase, iteration);
          assertThat(intent.username()).isEqualTo("user-" + vu);
          assertThat(holdings.add(intent.username() + ":" + intent.ticketId())).isTrue();
          assertThat(keys.add(intent.key())).isTrue();
          assertThat(intent.key()).matches("[A-Za-z0-9._:-]{1,128}");
        }
      }
    }
    assertThat(holdings).hasSize(vus * 5);
    assertThat(plan.stockPerTicket()).isEqualTo(vus);
  }

  @Test
  void retryKeepsOriginalIntentAndAnotherRunGetsANewKey() {
    var plan = small();
    var first = plan.intent(0, PurchaseLoadPlan.Phase.MEASURED, 0);
    assertThat(plan.intent(0, PurchaseLoadPlan.Phase.MEASURED, 0)).isEqualTo(first);
    var other =
        new PurchaseLoadPlan(UUID.randomUUID(), 2, List.of("a", "b"), List.of(11L), List.of(21L));
    assertThat(other.intent(0, PurchaseLoadPlan.Phase.MEASURED, 0).key()).isNotEqualTo(first.key());
  }

  @Test
  void exhaustedDataStopsInsteadOfWrappingIntoLimitRejections() {
    var plan = small();
    assertThatThrownBy(() -> plan.intent(0, PurchaseLoadPlan.Phase.WARMUP, 1))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("exhausted");
    assertThatThrownBy(() -> plan.intent(0, PurchaseLoadPlan.Phase.MEASURED, 2))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("exhausted");
  }

  @Test
  void invalidWorkerAndIterationCannotAllocateAnIntent() {
    var plan = small();
    assertThatThrownBy(() -> plan.intent(-1, PurchaseLoadPlan.Phase.MEASURED, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> plan.intent(2, PurchaseLoadPlan.Phase.MEASURED, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> plan.intent(0, PurchaseLoadPlan.Phase.MEASURED, -1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> plan.intent(0, null, 0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void invalidCapacityOrSharedIdentitiesFailBeforeRequests() {
    assertThatThrownBy(() -> new PurchaseLoadPlan(run, 0, List.of("a"), List.of(11L), List.of(21L)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PurchaseLoadPlan(run, 2, List.of("a"), List.of(11L), List.of(21L)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new PurchaseLoadPlan(run, 2, List.of("a", "a"), List.of(11L), List.of(21L)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PurchaseLoadPlan(run, 1, List.of(" "), List.of(11L), List.of(21L)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new PurchaseLoadPlan(null, 1, List.of("a"), List.of(11L), List.of(21L)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void invalidOrOverlappingTicketsCannotContaminatePhases() {
    for (var tickets :
        List.of(List.<Long>of(), List.of(0L), List.of(-1L), List.of(11L, 11L), List.of(21L))) {
      assertThatThrownBy(() -> new PurchaseLoadPlan(run, 1, List.of("a"), tickets, List.of(21L)))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new PurchaseLoadPlan(run, 1, List.of("a"), List.of(11L), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void callerMutationCannotChangeAnAlreadyPreparedIntent() {
    var users = new ArrayList<>(List.of("a", "b"));
    var warmup = new ArrayList<>(List.of(11L));
    var measured = new ArrayList<>(List.of(21L));
    var plan = new PurchaseLoadPlan(run, 2, users, warmup, measured);
    users.clear();
    warmup.clear();
    measured.set(0, 999L);
    assertThat(plan.intent(0, PurchaseLoadPlan.Phase.MEASURED, 0).ticketId()).isEqualTo(21L);
    assertThat(plan.intent(1, PurchaseLoadPlan.Phase.WARMUP, 0).username()).isEqualTo("b");
  }
}
