package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LoadResourceRecorderTest {
  private final LoadResourceProbe.Snapshot sample =
      new LoadResourceProbe.Snapshot(
          Instant.parse("2026-12-12T10:00:00Z"), null, null, null, null, List.of("SYNTHETIC"));

  @Test
  void sampleCapacityBoundsWorkAndPublishedResultIsImmutable() throws Exception {
    var reads = new AtomicInteger();
    var captured = new CountDownLatch(3);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              reads.incrementAndGet();
              captured.countDown();
              return sample;
            },
            Duration.ofMillis(1),
            3,
            Duration.ofSeconds(2));
    // Capacity completion may follow the supplier return. close after an explicit final read
    // barrier.
    await(captured);
    recorder.close();
    var result = recorder.recording();
    assertThat(reads).hasValue(3);
    assertThat(result.entries().size() + result.discardedOnStop()).isEqualTo(3);
    assertThat(result.entries().size()).isLessThanOrEqualTo(3);
    assertThat(result.interval()).isEqualTo(Duration.ofMillis(1));
    assertThat(result.capacity()).isEqualTo(3);
    assertThat(result.capacityReached()).isTrue();
    assertThatThrownBy(() -> result.entries().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    recorder.close();
    assertThat(reads).hasValue(3);
  }

  @Test
  void samplingReadsNeverOverlapOrCreateCatchupThreads() throws Exception {
    var active = new AtomicInteger();
    var maximum = new AtomicInteger();
    var completed = new CountDownLatch(3);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              maximum.accumulateAndGet(active.incrementAndGet(), Math::max);
              try {
                return sample;
              } finally {
                active.decrementAndGet();
                completed.countDown();
              }
            },
            Duration.ofMillis(1),
            3,
            Duration.ofSeconds(2));
    await(completed);
    recorder.close();
    assertThat(maximum).hasValue(1);
    assertThat(active).hasValue(0);
    assertThat(recorder.recording().entries().size() + recorder.recording().discardedOnStop())
        .isEqualTo(3);
  }

  @Test
  void failedReadIsExplicitAndDoesNotSilentlyTerminateFutureSampling() throws Exception {
    var reads = new AtomicInteger();
    var second = new CountDownLatch(1);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              if (reads.incrementAndGet() == 1)
                throw new IllegalStateException("jdbc:SYNTHETIC_SECRET");
              second.countDown();
              return sample;
            },
            Duration.ofMillis(1),
            2,
            Duration.ofSeconds(2));
    await(second);
    recorder.close();
    var result = recorder.recording();
    assertThat(result.entries()).isNotEmpty();
    assertThat(result.entries().getFirst().errorCode()).isEqualTo("RESOURCE_SAMPLE_FAILED");
    assertThat(result.entries().getFirst().data()).isNull();
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET", "jdbc:");
    assertThat(reads).hasValue(2);
  }

  @Test
  void closingInterruptsPendingReadAndRetainsNoLateSnapshot() throws Exception {
    var entered = new CountDownLatch(1);
    var stopped = new CountDownLatch(1);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              entered.countDown();
              try {
                new CountDownLatch(1).await();
                return sample;
              } catch (InterruptedException failure) {
                throw new IllegalStateException("ignored sensitive message");
              } finally {
                stopped.countDown();
              }
            },
            Duration.ofMillis(1),
            10,
            Duration.ofSeconds(2));
    await(entered);
    recorder.close();
    await(stopped);
    assertThat(recorder.recording().entries()).isEmpty();
    assertThat(recorder.recording().discardedOnStop()).isEqualTo(1);
  }

  @Test
  void uncooperativeReadFailsBoundedStopAndCannotPublishAStableRecording() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var stopped = new CountDownLatch(1);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              entered.countDown();
              try {
                while (release.getCount() != 0) {
                  try {
                    release.await();
                  } catch (InterruptedException ignored) {
                    /* Deliberate test boundary. */
                  }
                }
                return sample;
              } finally {
                stopped.countDown();
              }
            },
            Duration.ofMillis(1),
            10,
            Duration.ofMillis(50));
    try {
      await(entered);
      assertThatThrownBy(recorder::close)
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("did not stop");
      assertThatThrownBy(recorder::recording).isInstanceOf(IllegalStateException.class);
    } finally {
      release.countDown();
    }
    await(stopped);
    assertThatThrownBy(recorder::recording).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void closingPreservesCallerInterruption() throws Exception {
    var entered = new CountDownLatch(1);
    var recorder =
        LoadResourceRecorder.start(
            () -> {
              entered.countDown();
              return sample;
            },
            Duration.ofMillis(1),
            1,
            Duration.ofSeconds(2));
    await(entered);
    try {
      Thread.currentThread().interrupt();
      recorder.close();
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
    assertThat(recorder.recording()).isNotNull();
  }

  @Test
  void liveRecordingCannotBeMistakenForACompletedCapture() {
    var recorder =
        LoadResourceRecorder.start(() -> sample, Duration.ofSeconds(1), 10, Duration.ofSeconds(2));
    try {
      assertThatThrownBy(recorder::recording).isInstanceOf(IllegalStateException.class);
    } finally {
      recorder.close();
    }
  }

  @Test
  void invalidBoundsFailBeforeCreatingBackgroundWork() {
    assertThatThrownBy(
            () -> LoadResourceRecorder.start(() -> sample, Duration.ZERO, 1, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                LoadResourceRecorder.start(
                    () -> sample, Duration.ofSeconds(1), 0, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                LoadResourceRecorder.start(
                    () -> sample, Duration.ofSeconds(1), 10001, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> LoadResourceRecorder.start(() -> sample, Duration.ofSeconds(1), 1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
  }
}
