package com.pulsepass.diagnostics;

import static com.pulsepass.diagnostics.PurchaseMetrics.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PurchaseMetricsTest {
  private final Instant now = Instant.parse("2026-12-12T00:00:00Z");
  private final AtomicLong nanos = new AtomicLong();
  private final PurchaseMetrics metrics =
      new PurchaseMetrics(Clock.fixed(now, ZoneOffset.UTC), nanos::get);

  @Test
  void emptyWindowHasNoInventedSuccessRateAndCarriesObservationTimes() {
    var snapshot = metrics.snapshot();
    assertThat(snapshot.requests()).isZero();
    assertThat(snapshot.successRate()).isNull();
    assertThat(snapshot.startedAt()).isEqualTo(now);
    assertThat(snapshot.observedAt()).isEqualTo(now);
    assertThat(snapshot.latencyCount()).isZero();
  }

  @Test
  void replayDoesNotCreateANewOrderAndCompletedRateExcludesInFlightAndProcessing() {
    metrics.start().complete(NEW_ORDER);
    metrics.start().complete(REPLAY);
    metrics.start().complete(BUSINESS_REJECTION);
    metrics.start().complete(SYSTEM_FAILURE);
    metrics.start().complete(IN_PROGRESS);
    metrics.start();
    var snapshot = metrics.snapshot();
    assertThat(snapshot.requests()).isEqualTo(6);
    assertThat(snapshot.newOrders()).isEqualTo(1);
    assertThat(snapshot.replays()).isEqualTo(1);
    assertThat(snapshot.businessRejections()).isEqualTo(1);
    assertThat(snapshot.systemFailures()).isEqualTo(1);
    assertThat(snapshot.inProgressResponses()).isEqualTo(1);
    assertThat(snapshot.inFlight()).isEqualTo(1);
    assertThat(snapshot.latencyCount()).isEqualTo(5);
    assertThat(snapshot.successRate()).isEqualTo(0.5);
  }

  @Test
  void processingAndUnfinishedRequestsAloneCannotProduceASuccessRate() {
    metrics.start().complete(IN_PROGRESS);
    metrics.start();
    assertThat(metrics.snapshot().successRate()).isNull();
    assertThat(metrics.snapshot().requests()).isEqualTo(2);
    assertThat(metrics.snapshot().inFlight()).isEqualTo(1);
  }

  @Test
  void latencyUsesElapsedMonotonicTimeAndDuplicateCompletionCannotDoubleCount() {
    var first = metrics.start();
    nanos.set(12_500_000);
    first.complete(NEW_ORDER);
    first.complete(SYSTEM_FAILURE);
    var second = metrics.start();
    nanos.set(30_000_000);
    second.complete(REPLAY);
    var snapshot = metrics.snapshot();
    assertThat(snapshot.latencyCount()).isEqualTo(2);
    assertThat(snapshot.totalLatencyMillis()).isEqualTo(30.0);
    assertThat(snapshot.maxLatencyMillis()).isEqualTo(17.5);
    assertThat(snapshot.systemFailures()).isZero();
    assertThat(snapshot.inFlight()).isZero();
  }

  @Test
  void newCollectorResetsRuntimeCountersWithoutReconstructingOrdersFromMemory() {
    metrics.start().complete(NEW_ORDER);
    var restarted =
        new PurchaseMetrics(Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC), nanos::get);
    assertThat(metrics.snapshot().newOrders()).isEqualTo(1);
    assertThat(restarted.snapshot().requests()).isZero();
    assertThat(restarted.snapshot().startedAt()).isEqualTo(now.plusSeconds(60));
    assertThat(restarted.snapshot().successRate()).isNull();
  }

  @Test
  void rejectionReasonsAreBoundedAndNeverUseArbitraryIdentifiersAsLabels() {
    metrics.start().complete(BUSINESS_REJECTION, "OUT_OF_STOCK");
    metrics.start().complete(BUSINESS_REJECTION, "INVALID_IDEMPOTENCY_KEY");
    metrics.start().complete(BUSINESS_REJECTION, "INVALID_PURCHASE_REQUEST");
    metrics.start().complete(BUSINESS_REJECTION, "INVALID_REQUEST");
    metrics.start().complete(BUSINESS_REJECTION, "user-secret-1001");
    metrics.start().complete(BUSINESS_REJECTION, "user-secret-1002");
    metrics.start().complete(REPLAY, "OUT_OF_STOCK");
    assertThat(metrics.snapshot().rejectionReasons())
        .containsExactlyInAnyOrderEntriesOf(
            java.util.Map.of("OUT_OF_STOCK", 1L, "INVALID_REQUEST", 3L, "OTHER", 2L));
    assertThat(metrics.snapshot().businessRejections()).isEqualTo(6);
  }

  @Test
  void concurrentCompletionDoesNotLoseCountsAndSnapshotsBalance() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
      for (int index = 0; index < 200; index++) {
        tasks.add(
            executor.submit(
                () -> {
                  metrics.start().complete(REPLAY);
                  var snapshot = metrics.snapshot();
                  assertThat(snapshot.requests())
                      .isEqualTo(snapshot.replays() + snapshot.inFlight());
                }));
      }
      for (var task : tasks) task.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
    assertThat(metrics.snapshot().requests()).isEqualTo(200);
    assertThat(metrics.snapshot().replays()).isEqualTo(200);
    assertThat(metrics.snapshot().inFlight()).isZero();
  }
}
