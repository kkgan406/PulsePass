package com.pulsepass.diagnostics;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

@Component
public class PurchaseMetrics {
  public enum Outcome {
    NEW_ORDER,
    REPLAY,
    BUSINESS_REJECTION,
    IN_PROGRESS,
    SYSTEM_FAILURE
  }

  private final Clock clock;
  private final LongSupplier ticker;
  private final Instant startedAt;
  private long requests;
  private long newOrders;
  private long replays;
  private long businessRejections;
  private long inProgressResponses;
  private long systemFailures;
  private long latencyCount;
  private double totalLatencyMillis;
  private double maxLatencyMillis;
  private final Map<String, Long> rejectionReasons = new HashMap<>();

  public PurchaseMetrics() {
    this(Clock.systemUTC(), System::nanoTime);
  }

  PurchaseMetrics(Clock clock, LongSupplier ticker) {
    this.clock = clock;
    this.ticker = ticker;
    this.startedAt = clock.instant();
  }

  public synchronized Measurement start() {
    requests++;
    return new Measurement();
  }

  public synchronized Snapshot snapshot() {
    long denominator = newOrders + replays + businessRejections + systemFailures;
    return new Snapshot(
        startedAt,
        clock.instant(),
        requests,
        newOrders,
        replays,
        businessRejections,
        inProgressResponses,
        systemFailures,
        requests - latencyCount,
        latencyCount,
        totalLatencyMillis,
        maxLatencyMillis,
        denominator == 0 ? null : (double) (newOrders + replays) / denominator,
        Map.copyOf(rejectionReasons));
  }

  public final class Measurement {
    private final long startedNanos = ticker.getAsLong();
    private boolean finished;

    public void complete(Outcome outcome) {
      complete(outcome, null);
    }

    public void complete(Outcome outcome, String rejectionCode) {
      java.util.Objects.requireNonNull(outcome);
      synchronized (PurchaseMetrics.this) {
        if (finished) return;
        finished = true;
        switch (outcome) {
          case NEW_ORDER -> newOrders++;
          case REPLAY -> replays++;
          case BUSINESS_REJECTION -> {
            businessRejections++;
            rejectionReasons.merge(normalizeRejection(rejectionCode), 1L, Long::sum);
          }
          case IN_PROGRESS -> inProgressResponses++;
          case SYSTEM_FAILURE -> systemFailures++;
        }
        double elapsedMillis = Math.max(0, ticker.getAsLong() - startedNanos) / 1_000_000.0;
        latencyCount++;
        totalLatencyMillis += elapsedMillis;
        maxLatencyMillis = Math.max(maxLatencyMillis, elapsedMillis);
      }
    }
  }

  private static String normalizeRejection(String code) {
    if (code == null) return "OTHER";
    return switch (code) {
      case "OUT_OF_STOCK",
              "LIMIT_REACHED",
              "EVENT_NOT_ON_SALE",
              "TICKET_TYPE_NOT_FOUND",
              "IDEMPOTENCY_CONFLICT" ->
          code;
      case "INVALID_REQUEST", "INVALID_IDEMPOTENCY_KEY", "INVALID_PURCHASE_REQUEST" ->
          "INVALID_REQUEST";
      default -> "OTHER";
    };
  }

  public record Snapshot(
      Instant startedAt,
      Instant observedAt,
      long requests,
      long newOrders,
      long replays,
      long businessRejections,
      long inProgressResponses,
      long systemFailures,
      long inFlight,
      long latencyCount,
      double totalLatencyMillis,
      double maxLatencyMillis,
      Double successRate,
      Map<String, Long> rejectionReasons) {}
}
