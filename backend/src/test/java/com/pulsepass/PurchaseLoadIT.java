package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.diagnostics.RuntimeDiagnostics;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import com.pulsepass.support.ClosedVuLoad;
import com.pulsepass.support.ContainerResourceProbe;
import com.pulsepass.support.LedgerProbe;
import com.pulsepass.support.LoadResourceProbe;
import com.pulsepass.support.LoadResourceRecorder;
import com.pulsepass.support.PurchaseLoadOptions;
import com.pulsepass.support.PurchaseLoadPlan;
import com.pulsepass.support.PurchaseLoadResponse;
import com.pulsepass.support.PurchaseLoadSummary;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.DockerClientFactory;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "PULSEPASS_LLM_MODE=MOCK")
class PurchaseLoadIT extends OrderHttpTestSupport {
  @Autowired DemoAccountSeeder accounts;
  @Autowired RuntimeDiagnostics runtime;
  @Autowired PlatformTransactionManager transactions;
  @Autowired DataSource dataSource;

  @Test
  void isolatedConfiguredLoadPersistsEveryReceiptAndArchivesBothPhases() throws Exception {
    var options = PurchaseLoadOptions.read(System.getProperties());
    var runId = UUID.randomUUID();
    var directory =
        Path.of(System.getProperty("load.output", "../.local/evidence/purchase-load"))
            .toAbsolutePath()
            .resolve(runId.toString());
    Files.createDirectories(directory);
    var report = new LinkedHashMap<String, Object>();
    report.put("runId", runId);
    report.put("status", "FAILED");
    report.put("mode", options.mode());
    report.put("vus", options.vus());
    report.put("warmupMillis", options.warmup().toMillis());
    report.put("measuredMillis", options.measured().toMillis());
    report.put("ticketsPerPhase", options.ticketsPerPhase());
    report.put(
        "database",
        Map.of(
            "image",
            MYSQL.getDockerImageName(),
            "containerId",
            MYSQL.getContainerId(),
            "version",
            jdbc.queryForObject("SELECT VERSION()", String.class)));
    report.put(
        "deployment",
        "Single Spring Boot application plus load driver and sampling in the Failsafe JVM; private MySQL container; one hot activity");
    report.put("jvmMaxHeapBytes", Runtime.getRuntime().maxMemory());
    var hostConfig = MYSQL.getContainerInfo().getHostConfig();
    var containerLimits = new LinkedHashMap<String, Object>();
    containerLimits.put("configuredMemoryLimitBytes", hostConfig.getMemory());
    containerLimits.put("configuredNanoCpus", hostConfig.getNanoCPUs());
    containerLimits.put("configuredCpuQuotaMicros", hostConfig.getCpuQuota());
    containerLimits.put("configuredCpuPeriodMicros", hostConfig.getCpuPeriod());
    report.put("containerLimits", containerLimits);
    var hikari = (HikariDataSource) dataSource;
    report.put(
        "poolConfiguration",
        Map.of(
            "maximumPoolSize",
            hikari.getMaximumPoolSize(),
            "minimumIdle",
            hikari.getMinimumIdle(),
            "connectionTimeoutMillis",
            hikari.getConnectionTimeout(),
            "validationTimeoutMillis",
            hikari.getValidationTimeout()));
    var phaseReports = new LinkedHashMap<String, Object>();
    report.put("phases", phaseReports);
    report.put("notRun", List.of("online LLM", "browser"));
    var users = new ArrayList<Browser>();
    try {
      accounts.seed(new SeedOptions("synthetic-event-password", 200));
      assertThat(
              jdbc.queryForObject(
                  "SELECT COUNT(*) FROM app_user WHERE username LIKE 'load-user-%'", Integer.class))
          .isEqualTo(200);
      var names = new ArrayList<String>();
      var headers = new ArrayList<Map<String, String>>();
      for (int vu = 0; vu < options.vus(); vu++) {
        String name = String.format(Locale.ROOT, "load-user-%05d", vu + 1);
        names.add(name);
        var user = login(name);
        users.add(user);
        var csrf = body(user.get("/api/auth/csrf"));
        assertThat(csrf.path("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
        assertThat(csrf.path("token").asText()).isNotBlank();
        headers.add(Map.of("X-CSRF-TOKEN", csrf.path("token").asText()));
      }
      var now = Instant.now();
      long event =
          events
              .create(
                  new EventPatch(
                      "Isolated load " + runId,
                      "Synthetic load data",
                      "Local test venue",
                      now.plusSeconds(7200),
                      now.minusSeconds(3600),
                      now.plusSeconds(3600)))
              .id();
      var warmup = tickets(event, "warmup", options);
      var measured = tickets(event, "measured", options);
      events.publish(event);
      report.put("eventId", event);
      report.put("preparedUsers", 200);
      report.put("ticketCount", warmup.size() + measured.size());
      var plan = new PurchaseLoadPlan(runId, options.vus(), names, warmup, measured);
      var probe = LoadResourceProbe.jvm(runtime::pool);
      var databaseProbe =
          ContainerResourceProbe.forContainer(
              DockerClientFactory.instance().client(), MYSQL.getContainerId());
      var seenOrders = new HashSet<String>();
      for (var phase : PurchaseLoadPlan.Phase.values()) {
        var before = orderIds(event);
        var resourceBefore = probe.sample();
        var databaseBefore = databaseProbe.sample();
        var first = new CountDownLatch(1);
        var recorder =
            LoadResourceRecorder.start(
                () -> {
                  var reading = probe.sample();
                  first.countDown();
                  return reading;
                },
                Duration.ofMillis(500),
                512,
                Duration.ofSeconds(10));
        var firstDatabase = new CountDownLatch(1);
        var databaseRecorder =
            LoadResourceRecorder.start(
                () -> {
                  var reading = databaseProbe.sample();
                  firstDatabase.countDown();
                  return reading;
                },
                Duration.ofMillis(500),
                512,
                Duration.ofSeconds(10));
        ClosedVuLoad.Result load;
        Instant phaseStarted;
        Instant phaseFinished;
        try (recorder;
            databaseRecorder) {
          assertThat(first.await(5, TimeUnit.SECONDS)).isTrue();
          assertThat(firstDatabase.await(5, TimeUnit.SECONDS)).isTrue();
          phaseStarted = Instant.now();
          load =
              ClosedVuLoad.run(
                  options.vus(),
                  phase == PurchaseLoadPlan.Phase.WARMUP ? options.warmup() : options.measured(),
                  Duration.ofSeconds(20),
                  options.ticketsPerPhase(),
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
          phaseFinished = Instant.now();
        }
        var recording = recorder.recording();
        var databaseRecording = databaseRecorder.recording();
        var databaseAfter = databaseProbe.sample();
        var after = orderIds(event);
        after.removeAll(before);
        var ledger = new LedgerProbe(jdbc, transactions).read();
        var summary = PurchaseLoadSummary.summarize(load, after);
        phaseReports.put(
            phase.name(),
            Map.of(
                "startedAt",
                phaseStarted,
                "finishedAt",
                phaseFinished,
                "load",
                load,
                "summary",
                summary,
                "resourcesBefore",
                resourceBefore,
                "resourcesAfter",
                probe.sample(),
                "periodicResources",
                recording,
                "databaseResources",
                Map.of(
                    "before",
                    databaseBefore,
                    "after",
                    databaseAfter,
                    "periodic",
                    databaseRecording),
                "ledger",
                ledger));
        // Preserve the evidence before checking the gate, so an incomplete tier remains reviewable.
        writeReport(directory, report);
        assertThat(load.complete()).isTrue();
        assertThat(summary.measurementComplete()).isTrue();
        assertThat(summary.effectiveTransactionLoad()).isTrue();
        assertThat(recording.capacityReached()).isFalse();
        assertThat(recording.entries())
            .isNotEmpty()
            .allSatisfy(entry -> assertThat(entry.errorCode()).isNull());
        assertThat(databaseBefore.available()).isTrue();
        assertThat(databaseAfter.available()).isTrue();
        assertThat(databaseBefore.memoryUsageBytes()).isNotNull().isNotNegative();
        assertThat(databaseAfter.memoryUsageBytes()).isNotNull().isNotNegative();
        assertThat(databaseRecording.capacityReached()).isFalse();
        assertThat(databaseRecording.entries())
            .isNotEmpty()
            .allSatisfy(
                entry -> {
                  assertThat(entry.errorCode()).isNull();
                  assertThat(entry.data().available()).isTrue();
                  assertThat(entry.data().containerId()).isEqualTo(MYSQL.getContainerId());
                });
        ledger.assertValid();
        if (phase == PurchaseLoadPlan.Phase.WARMUP) {
          var measuredIds = new HashSet<>(measured);
          ledger.balances().stream()
              .filter(balance -> measuredIds.contains(balance.ticketId()))
              .forEach(balance -> assertThat(balance.confirmed()).isZero());
        }
        for (var worker : load.workers()) {
          for (var sample : worker.samples()) {
            if (sample.outcome().kind() != PurchaseLoadResponse.Kind.NEW_ORDER) continue;
            assertThat(seenOrders.add(sample.outcome().orderId())).isTrue();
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
      }
      report.put("status", "PASS");
    } finally {
      users.forEach(user -> user.client.shutdownNow());
      report.put("finishedAt", Instant.now());
      writeReport(directory, report);
    }
  }

  private HashSet<String> orderIds(long event) {
    return new HashSet<>(
        jdbc.queryForList(
            "SELECT order_id FROM purchase_order WHERE ticket_type_id IN (SELECT id FROM ticket_type WHERE event_id = ?)",
            String.class,
            event));
  }

  private List<Long> tickets(long event, String phase, PurchaseLoadOptions options) {
    var ids = new ArrayList<Long>();
    for (int index = 0; index < options.ticketsPerPhase(); index++) {
      ids.add(
          events
              .addTicket(event, new TicketPatch(phase + "-" + index, 19900L, options.vus()))
              .id());
    }
    return List.copyOf(ids);
  }

  private void writeReport(Path directory, Map<String, Object> report) throws IOException {
    json.writerWithDefaultPrettyPrinter()
        .writeValue(directory.resolve("run.json").toFile(), report);
  }
}
