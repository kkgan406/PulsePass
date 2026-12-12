package com.pulsepass.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PurchaseLoadSummary {
  public record Summary(
      long totalRequests,
      long uniqueNewOrders,
      Map<PurchaseLoadResponse.Kind, Long> counts,
      long observedNanos,
      BigDecimal totalRps,
      BigDecimal newOrdersPerSecond,
      BigDecimal p50Millis,
      BigDecimal p95Millis,
      BigDecimal p99Millis,
      BigDecimal systemErrorRate,
      BigDecimal businessRejectionRate,
      boolean measurementComplete,
      boolean effectiveTransactionLoad,
      List<String> limitations) {
    public Summary {
      counts = Map.copyOf(counts);
      limitations = List.copyOf(limitations);
    }
  }

  public static Summary summarize(ClosedVuLoad.Result run, Set<String> persistedNewOrders) {
    if (run == null
        || persistedNewOrders == null
        || run.windowNanos() <= 0
        || run.observedNanos() < 0
        || run.workers().isEmpty()
        || persistedNewOrders.stream().anyMatch(id -> id == null || id.isBlank())) {
      throw new IllegalArgumentException("Invalid load evidence");
    }
    var counts = new EnumMap<PurchaseLoadResponse.Kind, Long>(PurchaseLoadResponse.Kind.class);
    for (var kind : PurchaseLoadResponse.Kind.values()) counts.put(kind, 0L);
    var ids = new HashSet<String>();
    var latencies = new ArrayList<Long>();
    boolean uncertain = false;
    for (int index = 0; index < run.workers().size(); index++) {
      var worker = run.workers().get(index);
      if (worker.vu() != index || worker.stop() == null)
        throw new IllegalArgumentException("Invalid load worker");
      long previousEnd = 0;
      for (int iteration = 0; iteration < worker.samples().size(); iteration++) {
        var sample = worker.samples().get(iteration);
        var outcome = sample.outcome();
        if (sample.vu() != index
            || sample.iteration() != iteration
            || sample.startedAfterNanos() < previousEnd
            || sample.startedAfterNanos() >= run.windowNanos()
            || sample.startedAfterNanos() > run.observedNanos()
            || sample.elapsedNanos() < 0
            || sample.elapsedNanos() > run.observedNanos() - sample.startedAfterNanos()
            || outcome == null
            || outcome.kind() == null
            || latencies.size() >= 1_000_000) {
          throw new IllegalArgumentException("Invalid load sample timing or outcome");
        }
        previousEnd = sample.startedAfterNanos() + sample.elapsedNanos();
        if (outcome.kind() == PurchaseLoadResponse.Kind.NEW_ORDER
            || outcome.kind() == PurchaseLoadResponse.Kind.REPLAY) {
          if (outcome.orderId() == null || outcome.orderId().isBlank())
            throw new IllegalArgumentException("Missing successful order ID");
        }
        if (outcome.kind() == PurchaseLoadResponse.Kind.NEW_ORDER) ids.add(outcome.orderId());
        counts.merge(outcome.kind(), 1L, Long::sum);
        latencies.add(sample.elapsedNanos());
        uncertain |=
            outcome.reconciliationRequired()
                || switch (outcome.kind()) {
                  case IN_PROGRESS, SYSTEM_FAILURE, PROTOCOL_FAILURE, TRANSPORT_UNKNOWN -> true;
                  default -> false;
                };
      }
    }
    long total = latencies.size();
    var limitations = new ArrayList<String>();
    boolean executionComplete =
        run.complete()
            && run.observedNanos() >= run.windowNanos()
            && run.workers().stream().noneMatch(worker -> worker.samples().isEmpty());
    if (!executionComplete) limitations.add("EXECUTION_INCOMPLETE");
    if (total == 0) limitations.add("EMPTY_LOAD");
    boolean duplicates = counts.get(PurchaseLoadResponse.Kind.NEW_ORDER) != ids.size();
    if (duplicates) limitations.add("DUPLICATE_NEW_ORDER");
    boolean ledgerMatches = ids.equals(persistedNewOrders);
    if (!ledgerMatches) limitations.add("LEDGER_MISMATCH");
    if (uncertain) limitations.add("UNCONFIRMED_OUTCOMES");
    boolean authFailure = counts.get(PurchaseLoadResponse.Kind.AUTH_FAILURE) != 0;
    if (authFailure) limitations.add("AUTH_FAILURE");
    boolean complete =
        executionComplete
            && total != 0
            && !duplicates
            && ledgerMatches
            && !uncertain
            && !authFailure;
    boolean effective = complete && ids.size() > total - ids.size();
    if (total != 0 && ids.size() <= total - ids.size()) limitations.add("NON_NEW_ORDERS_DOMINATE");
    long[] ordered = latencies.stream().mapToLong(Long::longValue).toArray();
    Arrays.sort(ordered);
    return new Summary(
        total,
        ids.size(),
        counts,
        run.observedNanos(),
        complete ? perSecond(total, run.observedNanos()) : null,
        complete ? perSecond(ids.size(), run.observedNanos()) : null,
        percentile(ordered, 50),
        percentile(ordered, 95),
        percentile(ordered, 99),
        ratio(counts.get(PurchaseLoadResponse.Kind.SYSTEM_FAILURE), total),
        ratio(counts.get(PurchaseLoadResponse.Kind.BUSINESS_REJECTION), total),
        complete,
        effective,
        limitations);
  }

  private static BigDecimal perSecond(long count, long nanos) {
    return BigDecimal.valueOf(count)
        .multiply(BigDecimal.valueOf(1_000_000_000L))
        .divide(BigDecimal.valueOf(nanos), 6, RoundingMode.HALF_EVEN);
  }

  private static BigDecimal ratio(long count, long total) {
    return total == 0
        ? null
        : BigDecimal.valueOf(count).divide(BigDecimal.valueOf(total), 6, RoundingMode.HALF_EVEN);
  }

  private static BigDecimal percentile(long[] ordered, int percent) {
    return ordered.length == 0
        ? null
        : BigDecimal.valueOf(ordered[(ordered.length * percent + 99) / 100 - 1], 6);
  }

  private PurchaseLoadSummary() {}
}
