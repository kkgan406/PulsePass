package com.pulsepass.support;

import static com.pulsepass.support.PurchaseLoadResponse.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ClosedVuLoadTest {
  @Test
  void workerScheduledAfterWholeWindowCannotClaimToHaveSustainedItsVu() {
    var reads = new AtomicInteger();
    var calls = new AtomicInteger();
    var result =
        ClosedVuLoad.run(
            1,
            Duration.ofNanos(10),
            Duration.ofSeconds(2),
            5,
            (vu, iteration) -> {
              calls.incrementAndGet();
              return created;
            },
            () -> reads.getAndIncrement() == 0 ? 0 : 10);
    assertThat(calls).hasValue(0);
    assertThat(result.workers().getFirst().samples()).isEmpty();
    assertThat(result.complete()).isFalse();
  }

  private final Duration grace = Duration.ofSeconds(2);
  private final PurchaseLoadResponse.Outcome created =
      new PurchaseLoadResponse.Outcome(NEW_ORDER, "ORD-test", false);

  @Test
  void workersOverlapAndShareOneStartAndDeadline() {
    var clock = new AtomicLong();
    var entered = new CountDownLatch(2);
    var result =
        ClosedVuLoad.run(
            2,
            Duration.ofNanos(10),
            grace,
            5,
            (vu, iteration) -> {
              entered.countDown();
              assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
              clock.set(10);
              return created;
            },
            clock::get);
    assertThat(result.complete()).isTrue();
    assertThat(result.windowNanos()).isEqualTo(10);
    assertThat(result.workers()).hasSize(2);
    for (int vu = 0; vu < 2; vu++) {
      var worker = result.workers().get(vu);
      assertThat(worker.vu()).isEqualTo(vu);
      assertThat(worker.samples()).hasSize(1);
      var sample = worker.samples().getFirst();
      assertThat(sample.vu()).isEqualTo(vu);
      assertThat(sample.iteration()).isZero();
      assertThat(sample.startedAfterNanos()).isZero();
      assertThat(sample.elapsedNanos()).isEqualTo(10);
      assertThat(sample.outcome()).isEqualTo(created);
    }
  }

  @Test
  void eachVuRunsSequentialIterationsUntilExactBoundaryWithoutStartingAnotherRequest() {
    var clock = new AtomicLong();
    var next = new AtomicInteger();
    var result =
        ClosedVuLoad.run(
            1,
            Duration.ofNanos(3),
            grace,
            10,
            (vu, iteration) -> {
              assertThat(iteration).isEqualTo(next.getAndIncrement());
              clock.incrementAndGet();
              return created;
            },
            clock::get);
    assertThat(result.complete()).isTrue();
    assertThat(next).hasValue(3);
    assertThat(result.workers().getFirst().samples())
        .extracting(ClosedVuLoad.Sample::startedAfterNanos)
        .containsExactly(0L, 1L, 2L);
    assertThat(result.workers().getFirst().samples())
        .allSatisfy(sample -> assertThat(sample.elapsedNanos()).isEqualTo(1));
  }

  @Test
  void responseAfterDeadlineIsRetainedButNoNewRequestStarts() {
    var clock = new AtomicLong();
    var result =
        ClosedVuLoad.run(
            1,
            Duration.ofNanos(10),
            grace,
            5,
            (vu, iteration) -> {
              clock.set(15);
              return created;
            },
            clock::get);
    assertThat(result.complete()).isTrue();
    assertThat(result.workers().getFirst().samples()).hasSize(1);
    assertThat(result.workers().getFirst().samples().getFirst().elapsedNanos()).isEqualTo(15);
  }

  @Test
  void capacityExhaustionIsIncompleteInsteadOfAFullWindowOfFakeThroughput() {
    var result =
        ClosedVuLoad.run(1, Duration.ofNanos(10), grace, 2, (vu, iteration) -> created, () -> 0);
    assertThat(result.complete()).isFalse();
    assertThat(result.workers().getFirst().stop()).isEqualTo(ClosedVuLoad.Stop.SAMPLE_LIMIT);
    assertThat(result.workers().getFirst().samples()).hasSize(2);
  }

  @ParameterizedTest
  @EnumSource(
      value = PurchaseLoadResponse.Kind.class,
      names = {"IN_PROGRESS", "SYSTEM_FAILURE", "PROTOCOL_FAILURE", "TRANSPORT_UNKNOWN"})
  void unconfirmedAttemptIsRetainedAndStopsThatVuWithoutGeneratingANewIntent(
      PurchaseLoadResponse.Kind kind) {
    var result =
        ClosedVuLoad.run(
            1,
            Duration.ofNanos(10),
            grace,
            5,
            (vu, iteration) -> new PurchaseLoadResponse.Outcome(kind, null, true),
            () -> 0);
    assertThat(result.complete()).isFalse();
    var worker = result.workers().getFirst();
    assertThat(worker.stop()).isEqualTo(ClosedVuLoad.Stop.RECONCILIATION_REQUIRED);
    assertThat(worker.samples()).hasSize(1);
    assertThat(worker.samples().getFirst().iteration()).isZero();
    assertThat(worker.samples().getFirst().outcome().kind()).isEqualTo(kind);
  }

  @Test
  void authFailureStopsInsteadOfFloodingTheServerWithInvalidSessions() {
    var result =
        ClosedVuLoad.run(
            1,
            Duration.ofNanos(10),
            grace,
            5,
            (vu, iteration) -> new PurchaseLoadResponse.Outcome(AUTH_FAILURE, null, false),
            () -> 0);
    assertThat(result.complete()).isFalse();
    assertThat(result.workers().getFirst().stop()).isEqualTo(ClosedVuLoad.Stop.AUTH_FAILURE);
    assertThat(result.workers().getFirst().samples()).hasSize(1);
  }

  @Test
  void workerFailureInterruptsAndDrainsOtherWorkBeforeReturning() throws Exception {
    var entered = new CountDownLatch(2);
    var stopped = new CountDownLatch(1);
    assertThatThrownBy(
            () ->
                ClosedVuLoad.run(
                    2,
                    Duration.ofSeconds(5),
                    grace,
                    5,
                    (vu, iteration) -> {
                      entered.countDown();
                      assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
                      if (vu == 0) throw new IllegalStateException("SYNTHETIC_SECRET");
                      try {
                        new CountDownLatch(1).await();
                        return created;
                      } finally {
                        stopped.countDown();
                      }
                    }))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("worker failed")
        .hasMessageNotContaining("SYNTHETIC_SECRET");
    assertThat(stopped.await(1, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void ignoredInterruptionFailsBoundedCleanupRatherThanClaimingStableDatabaseState()
      throws Exception {
    var release = new CountDownLatch(1);
    var stopped = new CountDownLatch(1);
    try {
      assertThatThrownBy(
              () ->
                  ClosedVuLoad.run(
                      1,
                      Duration.ofNanos(1),
                      Duration.ofMillis(200),
                      1,
                      (vu, iteration) -> {
                        try {
                          while (release.getCount() != 0) {
                            try {
                              release.await();
                            } catch (InterruptedException ignored) {
                              /* Deliberately uncooperative test boundary. */
                            }
                          }
                          return created;
                        } finally {
                          stopped.countDown();
                        }
                      },
                      () -> 0))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("did not stop");
    } finally {
      release.countDown();
    }
    assertThat(stopped.await(2, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void callerInterruptionIsPreserved() {
    try {
      Thread.currentThread().interrupt();
      assertThatThrownBy(
              () ->
                  ClosedVuLoad.run(1, Duration.ofSeconds(1), grace, 1, (vu, iteration) -> created))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("interrupted");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void invalidRunParametersFailBeforeAnyAttempt() {
    assertThatThrownBy(
            () -> ClosedVuLoad.run(0, Duration.ofSeconds(1), grace, 1, (v, i) -> created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ClosedVuLoad.run(1, Duration.ZERO, grace, 1, (v, i) -> created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> ClosedVuLoad.run(1, Duration.ofMinutes(2), grace, 1, (v, i) -> created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> ClosedVuLoad.run(1, Duration.ofSeconds(1), Duration.ZERO, 1, (v, i) -> created))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> ClosedVuLoad.run(1, Duration.ofSeconds(1), grace, 0, (v, i) -> created))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
