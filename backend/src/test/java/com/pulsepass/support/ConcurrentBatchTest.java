package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class ConcurrentBatchTest {
  @Test
  void workersActuallyOverlapAndResultsRetainSubmissionOrder() {
    var entered = new CountDownLatch(2);
    var secondCompleted = new CountDownLatch(1);
    var results =
        ConcurrentBatch.run(
            List.of(
                () -> {
                  entered.countDown();
                  require(entered);
                  require(secondCompleted);
                  return "first";
                },
                () -> {
                  entered.countDown();
                  require(entered);
                  secondCompleted.countDown();
                  return "second";
                }),
            Duration.ofSeconds(5));
    assertThat(results).containsExactly("first", "second");
  }

  @Test
  void workerExceptionFailsBatchAndInterruptsUnfinishedWorkBeforeReturning() {
    var running = new CountDownLatch(1);
    var never = new CountDownLatch(1);
    var stopped = new AtomicBoolean();
    Callable<String> blocked =
        () -> {
          running.countDown();
          try {
            never.await();
            return "unexpected";
          } finally {
            stopped.set(true);
          }
        };
    Callable<String> broken =
        () -> {
          require(running);
          throw new IllegalStateException("synthetic-worker-failure");
        };
    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          assertThatThrownBy(
                  () -> ConcurrentBatch.run(List.of(blocked, broken), Duration.ofSeconds(3)))
              .isInstanceOf(AssertionError.class)
              .hasCauseInstanceOf(IllegalStateException.class);
          assertThat(stopped).isTrue();
        });
  }

  @Test
  void sharedDeadlineFailsAndJoinsInterruptibleWorkers() {
    var never = new CountDownLatch(1);
    var stopped = new AtomicBoolean();
    Callable<String> blocked =
        () -> {
          try {
            never.await();
            return "unexpected";
          } finally {
            stopped.set(true);
          }
        };
    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          assertThatThrownBy(() -> ConcurrentBatch.run(List.of(blocked), Duration.ofSeconds(1)))
              .isInstanceOf(AssertionError.class)
              .hasMessageContaining("deadline");
          assertThat(stopped).isTrue();
        });
  }

  @Test
  void interruptIsNotLostOrReportedAsSuccessfulBatch() {
    try {
      Thread.currentThread().interrupt();
      assertThatThrownBy(() -> ConcurrentBatch.run(List.of(() -> "value"), Duration.ofSeconds(2)))
          .isInstanceOf(AssertionError.class)
          .hasCauseInstanceOf(InterruptedException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void emptyBatchCannotProduceVacuousAcceptance() {
    assertThatThrownBy(() -> ConcurrentBatch.run(List.of(), Duration.ofSeconds(2)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void nonPositiveBudgetIsRejected() {
    assertThatThrownBy(() -> ConcurrentBatch.run(List.of(() -> 1), Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private void require(CountDownLatch latch) throws InterruptedException {
    if (!latch.await(3, TimeUnit.SECONDS))
      throw new AssertionError("Worker overlap not established");
  }
}
