package com.pulsepass.support;

import static com.pulsepass.support.PurchaseLoadResponse.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class PurchaseLoadSummaryTest {
  private ClosedVuLoad.Sample sample(
      int iteration, long start, long millis, PurchaseLoadResponse.Kind kind, String id) {
    boolean uncertain =
        Set.of(SYSTEM_FAILURE, IN_PROGRESS, PROTOCOL_FAILURE, TRANSPORT_UNKNOWN).contains(kind);
    return new ClosedVuLoad.Sample(
        0,
        iteration,
        start,
        millis * 1_000_000,
        new PurchaseLoadResponse.Outcome(kind, id, uncertain));
  }

  private ClosedVuLoad.Result run(
      long window, long observed, ClosedVuLoad.Stop stop, List<ClosedVuLoad.Sample> samples) {
    return new ClosedVuLoad.Result(
        window, observed, List.of(new ClosedVuLoad.Worker(0, stop, samples)));
  }

  @Test
  void knownDistributionUsesNearestRankAndActualObservationTime() {
    var samples = new ArrayList<ClosedVuLoad.Sample>();
    var ids = new HashSet<String>();
    long offset = 0;
    for (int index = 1; index <= 200; index++) {
      String id = "ORD-" + index;
      ids.add(id);
      samples.add(sample(index - 1, offset, index, NEW_ORDER, id));
      offset += index * 1_000_000L;
    }
    var result =
        PurchaseLoadSummary.summarize(
            run(21_000_000_000L, 22_000_000_000L, ClosedVuLoad.Stop.TIME_LIMIT, samples), ids);
    assertThat(result.totalRequests()).isEqualTo(200);
    assertThat(result.uniqueNewOrders()).isEqualTo(200);
    assertThat(result.totalRps()).isEqualByComparingTo("9.090909");
    assertThat(result.newOrdersPerSecond()).isEqualByComparingTo("9.090909");
    assertThat(result.p50Millis()).isEqualByComparingTo("100");
    assertThat(result.p95Millis()).isEqualByComparingTo("190");
    assertThat(result.p99Millis()).isEqualByComparingTo("198");
    assertThat(result.measurementComplete()).isTrue();
    assertThat(result.effectiveTransactionLoad()).isTrue();
    assertThat(result.limitations()).isEmpty();
  }

  @Test
  void lateReceiptCountsButItsDrainTimeCannotBeHiddenFromThroughputDenominator() {
    var result =
        PurchaseLoadSummary.summarize(
            run(
                1_000_000_000,
                2_000_000_000,
                ClosedVuLoad.Stop.TIME_LIMIT,
                List.of(sample(0, 0, 2000, NEW_ORDER, "ORD-1"))),
            Set.of("ORD-1"));
    assertThat(result.totalRps()).isEqualByComparingTo("0.5");
    assertThat(result.newOrdersPerSecond()).isEqualByComparingTo("0.5");
    assertThat(result.p99Millis()).isEqualByComparingTo("2000");
  }

  @Test
  void allEightCategoriesRemainSeparateAndLatencyIncludesFailures() {
    var samples = new ArrayList<ClosedVuLoad.Sample>();
    long offset = 0;
    for (var kind : PurchaseLoadResponse.Kind.values()) {
      int index = samples.size();
      samples.add(
          sample(
              index,
              offset,
              index + 1,
              kind,
              kind == NEW_ORDER || kind == REPLAY ? "ORD-1" : null));
      offset += (index + 1) * 1_000_000L;
    }
    var result =
        PurchaseLoadSummary.summarize(
            run(100_000_000, 50_000_000, ClosedVuLoad.Stop.RECONCILIATION_REQUIRED, samples),
            Set.of("ORD-1"));
    assertThat(result.totalRequests()).isEqualTo(8);
    for (var kind : PurchaseLoadResponse.Kind.values())
      assertThat(result.counts().get(kind)).isEqualTo(1);
    assertThat(result.systemErrorRate()).isEqualByComparingTo("0.125");
    assertThat(result.businessRejectionRate()).isEqualByComparingTo("0.125");
    assertThat(result.p50Millis()).isEqualByComparingTo("4");
    assertThat(result.p95Millis()).isEqualByComparingTo("8");
    assertThat(result.totalRps()).isNull();
    assertThat(result.newOrdersPerSecond()).isNull();
    assertThat(result.measurementComplete()).isFalse();
    assertThat(result.limitations())
        .contains("EXECUTION_INCOMPLETE", "UNCONFIRMED_OUTCOMES", "AUTH_FAILURE");
  }

  @Test
  void repeatedCreationReceiptCannotBeCountedAsTwoNewOrders() {
    var result =
        PurchaseLoadSummary.summarize(
            run(
                10_000_000,
                10_000_000,
                ClosedVuLoad.Stop.TIME_LIMIT,
                List.of(
                    sample(0, 0, 1, NEW_ORDER, "ORD-1"),
                    sample(1, 1_000_000, 1, NEW_ORDER, "ORD-1"))),
            Set.of("ORD-1"));
    assertThat(result.totalRequests()).isEqualTo(2);
    assertThat(result.uniqueNewOrders()).isEqualTo(1);
    assertThat(result.counts().get(NEW_ORDER)).isEqualTo(2);
    assertThat(result.measurementComplete()).isFalse();
    assertThat(result.newOrdersPerSecond()).isNull();
    assertThat(result.limitations()).contains("DUPLICATE_NEW_ORDER");
  }

  static Stream<Set<String>> mismatchedLedger() {
    return Stream.of(Set.of(), Set.of("ORD-1", "ORD-extra"));
  }

  @ParameterizedTest
  @MethodSource("mismatchedLedger")
  void missingOrUnobservedCommittedOrdersInvalidateNewOrderRate(Set<String> persisted) {
    var result =
        PurchaseLoadSummary.summarize(
            run(
                10_000_000,
                10_000_000,
                ClosedVuLoad.Stop.TIME_LIMIT,
                List.of(sample(0, 0, 1, NEW_ORDER, "ORD-1"))),
            persisted);
    assertThat(result.measurementComplete()).isFalse();
    assertThat(result.newOrdersPerSecond()).isNull();
    assertThat(result.limitations()).contains("LEDGER_MISMATCH");
  }

  @Test
  void noSamplesAreUnknownRatherThanZeroLatencyOrAValidFullLoad() {
    var result =
        PurchaseLoadSummary.summarize(
            run(10_000_000, 10_000_000, ClosedVuLoad.Stop.START_MISSED, List.of()), Set.of());
    assertThat(result.totalRequests()).isZero();
    assertThat(result.p50Millis()).isNull();
    assertThat(result.p95Millis()).isNull();
    assertThat(result.p99Millis()).isNull();
    assertThat(result.systemErrorRate()).isNull();
    assertThat(result.businessRejectionRate()).isNull();
    assertThat(result.totalRps()).isNull();
    assertThat(result.measurementComplete()).isFalse();
    assertThat(result.effectiveTransactionLoad()).isFalse();
    assertThat(result.limitations()).contains("EMPTY_LOAD");
  }

  @Test
  void replayAndRejectionDominatedLoadCannotBePresentedAsNewPurchaseCapacity() {
    var result =
        PurchaseLoadSummary.summarize(
            run(
                10_000_000,
                10_000_000,
                ClosedVuLoad.Stop.TIME_LIMIT,
                List.of(
                    sample(0, 0, 1, NEW_ORDER, "ORD-1"),
                    sample(1, 1_000_000, 1, REPLAY, "ORD-1"),
                    sample(2, 2_000_000, 1, BUSINESS_REJECTION, null),
                    sample(3, 3_000_000, 1, BUSINESS_REJECTION, null))),
            Set.of("ORD-1"));
    assertThat(result.totalRps()).isEqualByComparingTo("400");
    assertThat(result.newOrdersPerSecond()).isEqualByComparingTo("100");
    assertThat(result.measurementComplete()).isTrue();
    assertThat(result.effectiveTransactionLoad()).isFalse();
    assertThat(result.limitations()).contains("NON_NEW_ORDERS_DOMINATE");
  }

  @ParameterizedTest
  @EnumSource(value = ClosedVuLoad.Stop.class, mode = EnumSource.Mode.EXCLUDE, names = "TIME_LIMIT")
  void earlyStopDoesNotCreateACompleteWindowRate(ClosedVuLoad.Stop stop) {
    var result =
        PurchaseLoadSummary.summarize(
            run(10_000_000, 5_000_000, stop, List.of(sample(0, 0, 1, NEW_ORDER, "ORD-1"))),
            Set.of("ORD-1"));
    assertThat(result.totalRps()).isNull();
    assertThat(result.newOrdersPerSecond()).isNull();
    assertThat(result.measurementComplete()).isFalse();
  }

  @Test
  void impossibleOrOverlappingTimingFailsInsteadOfProducingPlausibleStatistics() {
    for (var samples :
        List.of(
            List.of(sample(0, -1, 1, NEW_ORDER, "ORD-1")),
            List.of(sample(0, 0, -1, NEW_ORDER, "ORD-1")),
            List.of(sample(0, 0, 11, NEW_ORDER, "ORD-1")),
            List.of(sample(0, 10_000_000, 0, NEW_ORDER, "ORD-1")),
            List.of(
                sample(0, 0, 2, NEW_ORDER, "ORD-1"),
                sample(1, 1_000_000, 1, NEW_ORDER, "ORD-2")))) {
      assertThatThrownBy(
              () ->
                  PurchaseLoadSummary.summarize(
                      run(10_000_000, 10_000_000, ClosedVuLoad.Stop.TIME_LIMIT, samples),
                      Set.of("ORD-1")))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
