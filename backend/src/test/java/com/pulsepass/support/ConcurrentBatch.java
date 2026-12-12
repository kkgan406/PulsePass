package com.pulsepass.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public final class ConcurrentBatch {
  private ConcurrentBatch() {}

  public static <T> List<T> run(List<? extends Callable<T>> calls, Duration budget) {
    if (calls.isEmpty()
        || budget.isNegative()
        || budget.isZero()
        || budget.compareTo(Duration.ofMinutes(2)) > 0) {
      throw new IllegalArgumentException(
          "A nonempty batch needs a positive budget of at most two minutes");
    }
    var deadline = System.nanoTime() + budget.toNanos();
    var ready = new CountDownLatch(calls.size());
    var start = new CountDownLatch(1);
    var pool = Executors.newVirtualThreadPerTaskExecutor();
    var completions = new ExecutorCompletionService<Indexed<T>>(pool);
    var futures = new ArrayList<Future<Indexed<T>>>();
    boolean interrupted = false;
    try {
      for (int index = 0; index < calls.size(); index++) {
        final int position = index;
        var call = calls.get(index);
        futures.add(
            completions.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  return new Indexed<>(position, call.call());
                }));
      }
      if (!ready.await(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
        throw new AssertionError("Concurrent batch readiness exceeded deadline");
      }
      start.countDown();
      var results = new ArrayList<T>(Collections.nCopies(calls.size(), null));
      for (int index = 0; index < calls.size(); index++) {
        var completed =
            completions.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        if (completed == null)
          throw new AssertionError("Concurrent batch completion exceeded deadline");
        var result = completed.get();
        results.set(result.index(), result.value());
      }
      return List.copyOf(results);
    } catch (InterruptedException failure) {
      interrupted = true;
      throw new AssertionError("Concurrent batch interrupted", failure);
    } catch (ExecutionException failure) {
      throw new AssertionError("Concurrent worker failed", failure.getCause());
    } finally {
      start.countDown();
      futures.forEach(future -> future.cancel(true));
      pool.shutdownNow();
      interrupted |= Thread.interrupted();
      boolean terminated = false;
      var cleanupDeadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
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
        throw new AssertionError(
            "Concurrent workers did not stop; database acceptance must not proceed");
    }
  }

  private record Indexed<T>(int index, T value) {}
}
