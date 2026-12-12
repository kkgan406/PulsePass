package com.pulsepass.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

public final class ClosedVuLoad {
  public enum Stop {
    TIME_LIMIT,
    START_MISSED,
    SAMPLE_LIMIT,
    RECONCILIATION_REQUIRED,
    AUTH_FAILURE
  }

  public record Sample(
      int vu,
      int iteration,
      long startedAfterNanos,
      long elapsedNanos,
      PurchaseLoadResponse.Outcome outcome) {}

  public record Worker(int vu, Stop stop, List<Sample> samples) {
    public Worker {
      samples = List.copyOf(samples);
    }
  }

  public record Result(long windowNanos, long observedNanos, List<Worker> workers) {
    public Result {
      workers = List.copyOf(workers);
    }

    public boolean complete() {
      return workers.stream().allMatch(worker -> worker.stop() == Stop.TIME_LIMIT);
    }
  }

  @FunctionalInterface
  public interface Attempt {
    PurchaseLoadResponse.Outcome run(int vu, int iteration) throws Exception;
  }

  public static Result run(
      int vus, Duration window, Duration grace, int maxIterations, Attempt attempt) {
    return run(vus, window, grace, maxIterations, attempt, System::nanoTime);
  }

  static Result run(
      int vus,
      Duration window,
      Duration grace,
      int maxIterations,
      Attempt attempt,
      LongSupplier ticks) {
    if (vus < 1
        || vus > 100
        || window == null
        || window.isZero()
        || window.isNegative()
        || window.compareTo(Duration.ofMinutes(1)) > 0
        || grace == null
        || grace.isZero()
        || grace.isNegative()
        || grace.compareTo(Duration.ofSeconds(30)) > 0
        || maxIterations < 1
        || (long) maxIterations * vus > 1_000_000
        || attempt == null
        || ticks == null) {
      throw new IllegalArgumentException("Invalid bounded load parameters");
    }
    var pool = Executors.newVirtualThreadPerTaskExecutor();
    var completion = new ExecutorCompletionService<Worker>(pool);
    var futures = new ArrayList<Future<Worker>>();
    var ready = new CountDownLatch(vus);
    var start = new CountDownLatch(1);
    var startedAt = new AtomicLong();
    boolean interrupted = false;
    try {
      for (int index = 0; index < vus; index++) {
        final int vu = index;
        futures.add(
            completion.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  var samples = new ArrayList<Sample>();
                  while (true) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    long before = ticks.getAsLong();
                    if (before - startedAt.get() >= window.toNanos())
                      return new Worker(
                          vu, samples.isEmpty() ? Stop.START_MISSED : Stop.TIME_LIMIT, samples);
                    if (samples.size() >= maxIterations)
                      return new Worker(vu, Stop.SAMPLE_LIMIT, samples);
                    int iteration = samples.size();
                    var outcome = Objects.requireNonNull(attempt.run(vu, iteration));
                    long elapsed = ticks.getAsLong() - before;
                    if (elapsed < 0) throw new IllegalStateException("Load clock moved backwards");
                    samples.add(
                        new Sample(vu, iteration, before - startedAt.get(), elapsed, outcome));
                    if (outcome.kind() == PurchaseLoadResponse.Kind.AUTH_FAILURE)
                      return new Worker(vu, Stop.AUTH_FAILURE, samples);
                    if (outcome.reconciliationRequired())
                      return new Worker(vu, Stop.RECONCILIATION_REQUIRED, samples);
                  }
                }));
      }
      if (!ready.await(grace.toNanos(), TimeUnit.NANOSECONDS))
        throw new AssertionError("Load readiness exceeded deadline");
      // All workers share this start. Readiness and authentication preparation are outside the
      // window.
      long waitDeadline = System.nanoTime() + window.toNanos() + grace.toNanos();
      startedAt.set(ticks.getAsLong());
      start.countDown();
      var workers = new ArrayList<Worker>(Collections.nCopies(vus, null));
      for (int index = 0; index < vus; index++) {
        var finished =
            completion.poll(Math.max(0, waitDeadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        if (finished == null)
          throw new AssertionError("Load completion exceeded deadline; run invalid");
        var worker = finished.get();
        workers.set(worker.vu(), worker);
      }
      return new Result(window.toNanos(), ticks.getAsLong() - startedAt.get(), workers);
    } catch (InterruptedException failure) {
      interrupted = true;
      throw new AssertionError("Load execution interrupted; run invalid");
    } catch (ExecutionException failure) {
      // Callback exceptions may contain response bodies or credentials. Do not propagate their
      // text.
      throw new AssertionError("Load worker failed; run invalid");
    } finally {
      futures.forEach(future -> future.cancel(true));
      pool.shutdownNow();
      interrupted |= Thread.interrupted();
      boolean terminated = false;
      long cleanupDeadline = System.nanoTime() + grace.toNanos();
      do {
        try {
          terminated =
              pool.awaitTermination(
                  Math.max(0, cleanupDeadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException failure) {
          interrupted = true;
        }
      } while (!terminated && System.nanoTime() < cleanupDeadline);
      if (interrupted) Thread.currentThread().interrupt();
      if (!terminated)
        throw new AssertionError("Load workers did not stop; database validation must not proceed");
    }
  }

  private ClosedVuLoad() {}
}
