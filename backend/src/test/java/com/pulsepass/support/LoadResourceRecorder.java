package com.pulsepass.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class LoadResourceRecorder<T> implements AutoCloseable {
  private final Supplier<T> source;
  private final Duration interval;
  private final int capacity;
  private final Duration shutdownBudget;
  private final ScheduledExecutorService executor;
  private final long startedNanos = System.nanoTime();
  private final List<Entry<T>> entries = new ArrayList<>();
  private volatile boolean closed;
  private volatile boolean failed;
  private boolean capacityReached;
  private int attempts;
  private long discardedOnStop;

  private LoadResourceRecorder(
      Supplier<T> source, Duration interval, int capacity, Duration shutdownBudget) {
    this.source = source;
    this.interval = interval;
    this.capacity = capacity;
    this.shutdownBudget = shutdownBudget;
    executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("load-resource-recorder").factory());
    executor.scheduleWithFixedDelay(this::capture, 0, interval.toNanos(), TimeUnit.NANOSECONDS);
  }

  public record Entry<T>(
      Instant startedAt, long startedAfterNanos, long elapsedNanos, T data, String errorCode) {}

  public record Recording<T>(
      Duration interval,
      int capacity,
      boolean capacityReached,
      long discardedOnStop,
      List<Entry<T>> entries) {
    public Recording {
      entries = List.copyOf(entries);
    }
  }

  public static <T> LoadResourceRecorder<T> start(
      Supplier<T> source, Duration interval, int capacity, Duration shutdownBudget) {
    if (source == null
        || interval == null
        || interval.compareTo(Duration.ofMillis(1)) < 0
        || interval.compareTo(Duration.ofSeconds(10)) > 0
        || capacity < 1
        || capacity > 10000
        || shutdownBudget == null
        || shutdownBudget.isZero()
        || shutdownBudget.isNegative()
        || shutdownBudget.compareTo(Duration.ofSeconds(10)) > 0) {
      throw new IllegalArgumentException("Invalid bounded resource recording parameters");
    }
    return new LoadResourceRecorder<>(source, interval, capacity, shutdownBudget);
  }

  private void capture() {
    if (closed || attempts >= capacity) return;
    attempts++;
    capacityReached = attempts == capacity;
    long before = System.nanoTime();
    Instant at = Instant.now();
    T data = null;
    String errorCode = null;
    try {
      data = Objects.requireNonNull(source.get());
    } catch (RuntimeException failure) {
      errorCode = "RESOURCE_SAMPLE_FAILED";
    }
    if (closed) discardedOnStop++;
    else
      entries.add(
          new Entry<>(at, before - startedNanos, System.nanoTime() - before, data, errorCode));
    if (capacityReached) executor.shutdown();
  }

  @Override
  public synchronized void close() {
    if (failed) throw new AssertionError("Resource sampling failed to stop; recording invalid");
    if (closed && executor.isTerminated()) return;
    closed = true;
    executor.shutdownNow();
    boolean interrupted = Thread.interrupted();
    boolean terminated = false;
    long deadline = System.nanoTime() + shutdownBudget.toNanos();
    do {
      try {
        terminated =
            executor.awaitTermination(
                Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
      } catch (InterruptedException failure) {
        interrupted = true;
      }
    } while (!terminated && System.nanoTime() < deadline);
    if (interrupted) Thread.currentThread().interrupt();
    if (!terminated) {
      failed = true;
      throw new AssertionError("Resource sampler did not stop; recording invalid");
    }
  }

  public synchronized Recording<T> recording() {
    if (!closed || failed || !executor.isTerminated())
      throw new IllegalStateException("Resource recording is not safely stopped");
    return new Recording<>(interval, capacity, capacityReached, discardedOnStop, entries);
  }
}
