package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.diagnostics.RuntimeDiagnostics;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import com.pulsepass.support.ClosedVuLoad;
import com.pulsepass.support.LedgerProbe;
import com.pulsepass.support.LoadResourceProbe;
import com.pulsepass.support.LoadResourceRecorder;
import com.pulsepass.support.PurchaseLoadPlan;
import com.pulsepass.support.PurchaseLoadResponse;
import com.pulsepass.support.PurchaseLoadSummary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClosedVuLoadHttpTest extends OrderHttpTestSupport {
  @Autowired PlatformTransactionManager transactions;
  @Autowired RuntimeDiagnostics runtime;

  @Test
  void shortWarmupAndMeasuredWindowsCreateOnlyMatchingDurableOrdersAndDrainBeforeLedgerRead()
      throws Exception {
    var now = Instant.now();
    long event =
        events
            .create(
                new EventPatch(
                    "Short VU smoke",
                    "Synthetic",
                    "Test venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    var warmup = tickets(event, "warmup");
    var measured = tickets(event, "measured");
    events.publish(event);
    var plan =
        new PurchaseLoadPlan(
            UUID.randomUUID(), 2, List.of("demo-user-1", "demo-user-2"), warmup, measured);
    var users = List.of(login("demo-user-1"), login("demo-user-2"));
    try {
      var headers = new ArrayList<Map<String, String>>();
      for (var user : users) {
        var csrf = body(user.get("/api/auth/csrf"));
        assertThat(csrf.path("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
        assertThat(csrf.path("token").asText()).isNotBlank();
        headers.add(Map.of("X-CSRF-TOKEN", csrf.path("token").asText()));
      }
      var phases = new LinkedHashMap<String, Object>();
      var summaries = new LinkedHashMap<String, Object>();
      var resources = new LinkedHashMap<String, Object>();
      var periodicResources = new LinkedHashMap<String, Object>();
      var resourceProbe = LoadResourceProbe.jvm(runtime::pool);
      var orderIds = new HashSet<String>();
      for (var phase : PurchaseLoadPlan.Phase.values()) {
        var resourceBefore = resourceProbe.sample();
        var beforeIds =
            new HashSet<>(jdbc.queryForList("SELECT order_id FROM purchase_order", String.class));
        var firstResource = new CountDownLatch(1);
        var recorder =
            LoadResourceRecorder.start(
                () -> {
                  var reading = resourceProbe.sample();
                  firstResource.countDown();
                  return reading;
                },
                Duration.ofMillis(25),
                32,
                Duration.ofSeconds(2));
        ClosedVuLoad.Result result;
        try (recorder) {
          assertThat(firstResource.await(5, TimeUnit.SECONDS)).isTrue();
          result =
              ClosedVuLoad.run(
                  2,
                  Duration.ofMillis(100),
                  Duration.ofSeconds(20),
                  64,
                  (vu, iteration) -> {
                    var intent = plan.intent(vu, phase, iteration);
                    var requestHeaders = new LinkedHashMap<>(headers.get(vu));
                    requestHeaders.put("Idempotency-Key", intent.key());
                    try {
                      var response =
                          users
                              .get(vu)
                              .sendJson(
                                  "POST",
                                  "/api/orders",
                                  Map.of("ticketTypeId", intent.ticketId()),
                                  false,
                                  requestHeaders);
                      return PurchaseLoadResponse.classify(response, intent.ticketId(), 19900);
                    } catch (IOException failure) {
                      return PurchaseLoadResponse.transportUnknown();
                    }
                  });
        }
        var recording = recorder.recording();
        assertThat(recording.entries()).isNotEmpty();
        assertThat(recording.capacityReached()).isFalse();
        assertThat(recording.discardedOnStop()).isBetween(0L, 1L);
        for (var entry : recording.entries()) {
          assertThat(entry.errorCode()).isNull();
          assertThat(entry.startedAfterNanos()).isNotNegative();
          assertThat(entry.elapsedNanos()).isNotNegative();
          assertThat(entry.data().pool().available()).isTrue();
          assertThat(entry.data().memory().heapUsedBytes()).isPositive();
        }
        periodicResources.put(phase.name(), recording);
        var resourceAfter = resourceProbe.sample();
        for (var reading : List.of(resourceBefore, resourceAfter)) {
          assertThat(reading.sampledAt()).isNotNull();
          assertThat(reading.environment().availableProcessors()).isPositive();
          assertThat(reading.environment().osName()).isNotBlank();
          assertThat(reading.environment().javaVersion()).startsWith("21");
          assertThat(reading.memory().heapUsedBytes()).isPositive();
          assertThat(reading.memory().heapCommittedBytes())
              .isGreaterThanOrEqualTo(reading.memory().heapUsedBytes());
          assertThat(reading.pool().available()).isTrue();
          assertThat(reading.pool().max()).isPositive();
          assertThat(reading.pool().active()).isNotNegative();
          assertThat(reading.pool().waiting()).isNotNegative();
          if (reading.cpu().processCpuNanos() != null)
            assertThat(reading.cpu().processCpuNanos()).isNotNegative();
        }
        resources.put(phase.name(), List.of(resourceBefore, resourceAfter));
        assertThat(result.complete()).isTrue();
        assertThat(result.observedNanos()).isGreaterThanOrEqualTo(result.windowNanos());
        for (var worker : result.workers()) {
          assertThat(worker.samples()).isNotEmpty();
          for (var sample : worker.samples()) {
            assertThat(sample.startedAfterNanos()).isBetween(0L, result.windowNanos() - 1);
            assertThat(sample.elapsedNanos()).isNotNegative();
            assertThat(sample.outcome().kind()).isEqualTo(PurchaseLoadResponse.Kind.NEW_ORDER);
            assertThat(sample.outcome().reconciliationRequired()).isFalse();
            assertThat(orderIds.add(sample.outcome().orderId())).isTrue();
            var intent = plan.intent(worker.vu(), phase, sample.iteration());
            var row =
                jdbc.queryForMap(
                    "SELECT u.username, o.ticket_type_id, o.amount_cent FROM purchase_order o JOIN app_user u ON u.id = o.user_id WHERE o.order_id = ?",
                    sample.outcome().orderId());
            assertThat(row.get("username")).isEqualTo(intent.username());
            assertThat(((Number) row.get("ticket_type_id")).longValue())
                .isEqualTo(intent.ticketId());
            assertThat(((Number) row.get("amount_cent")).longValue()).isEqualTo(19900);
          }
        }
        var snapshot = new LedgerProbe(jdbc, transactions).read();
        snapshot.assertValid();
        assertThat(snapshot.balances()).hasSize(128);
        assertThat(snapshot.balances().stream().mapToLong(LedgerProbe.Balance::confirmed).sum())
            .isEqualTo(orderIds.size());
        if (phase == PurchaseLoadPlan.Phase.WARMUP) {
          for (long ticket : measured) assertThat(snapshot.ticket(ticket).confirmed()).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
            .isEqualTo(orderIds.size());
        phases.put(phase.name(), result);
        var newIds =
            new HashSet<>(jdbc.queryForList("SELECT order_id FROM purchase_order", String.class));
        newIds.removeAll(beforeIds);
        var summary = PurchaseLoadSummary.summarize(result, newIds);
        assertThat(summary.measurementComplete()).isTrue();
        assertThat(summary.effectiveTransactionLoad()).isTrue();
        assertThat(summary.uniqueNewOrders()).isEqualTo(newIds.size());
        assertThat(summary.totalRequests()).isEqualTo(newIds.size());
        assertThat(summary.totalRps()).isEqualByComparingTo(summary.newOrdersPerSecond());
        assertThat(summary.p50Millis()).isLessThanOrEqualTo(summary.p95Millis());
        assertThat(summary.p95Millis()).isLessThanOrEqualTo(summary.p99Millis());
        assertThat(summary.businessRejectionRate()).isZero();
        assertThat(summary.systemErrorRate()).isZero();
        assertThat(summary.limitations()).isEmpty();
        summaries.put(phase.name(), summary);
      }
      String evidence = System.getProperty("load.vu.evidence");
      if (evidence != null) {
        var file = Path.of(evidence);
        Files.createDirectories(file.toAbsolutePath().getParent());
        json.writerWithDefaultPrettyPrinter()
            .writeValue(
                file.toFile(),
                Map.of(
                    "purpose",
                    "two-VU short wiring smoke; not formal performance",
                    "phases",
                    phases,
                    "summaries",
                    summaries,
                    "resources",
                    resources,
                    "periodicResources",
                    periodicResources,
                    "confirmedOrders",
                    orderIds.size(),
                    "ledgerValid",
                    true));
      }
    } finally {
      users.forEach(user -> user.client.shutdownNow());
    }
  }

  private List<Long> tickets(long event, String phase) {
    var ids = new ArrayList<Long>();
    for (int index = 0; index < 64; index++) {
      ids.add(events.addTicket(event, new TicketPatch(phase + "-" + index, 19900L, 2)).id());
    }
    return List.copyOf(ids);
  }
}
