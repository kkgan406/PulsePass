package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.pulsepass.diagnostics.PurchaseMetrics;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DiagnosticsHttpTest extends OrderHttpTestSupport {
  @Autowired PurchaseMetrics metrics;
  @Autowired HikariDataSource source;
  @MockitoSpyBean RuntimeDiagnostics runtime;

  @Test
  void administratorSeesRealHealthPoolAndPurchaseCountersWithoutLedgerMutation() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var admin = login("demo-admin");
    var before = metrics.snapshot();
    assertThat(buy(user, ticket, "diagnostics-order").statusCode()).isEqualTo(201);
    assertThat(buy(user, ticket, "diagnostics-order").statusCode()).isEqualTo(200);
    error(buy(user, ticket, "diagnostics-limit"), 409, "LIMIT_REACHED");
    awaitCompleted(before.requests() + 3);

    var response = admin.get("/api/admin/diagnostics");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    var data = body(response);
    assertThat(data.path("health").path("status").asText()).isEqualTo("UP");
    assertThat(data.path("health").path("service").asText()).isEqualTo("UP");
    assertThat(data.path("health").path("database").asText()).isEqualTo("UP");
    assertThat(Instant.parse(data.path("health").path("observedAt").asText()))
        .isBeforeOrEqualTo(Instant.now());
    assertThat(data.path("pool").path("available").asBoolean()).isTrue();
    assertThat(data.path("pool").path("max").asInt()).isEqualTo(source.getMaximumPoolSize());
    assertThat(data.path("pool").path("active").asInt()).isGreaterThanOrEqualTo(0);
    assertThat(data.path("pool").path("waiting").asInt()).isGreaterThanOrEqualTo(0);
    assertThat(data.path("purchase").path("requests").asLong()).isEqualTo(before.requests() + 3);
    assertThat(data.path("purchase").path("newOrders").asLong()).isEqualTo(before.newOrders() + 1);
    assertThat(data.path("purchase").path("replays").asLong()).isEqualTo(before.replays() + 1);
    assertThat(data.path("purchase").path("businessRejections").asLong())
        .isEqualTo(before.businessRejections() + 1);
    assertThat(data.path("purchaseWindow").asText()).isEqualTo("SINCE_COLLECTOR_START");
    assertThat(data.path("latencyUnit").asText()).isEqualTo("MILLISECONDS");
    assertThat(data.path("successRateIncludesReplay").asBoolean()).isTrue();
    assertThat(data.path("p95Available").asBoolean(true)).isFalse();
    assertThat(response.body())
        .doesNotContain(
            "jdbc:", "synthetic-event-password", "diagnostics-order", "SESSION=", "stackTrace");
    assertThat(metrics.snapshot().requests()).isEqualTo(before.requests() + 3);
    invariant(ticket, 2, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void securityRejectsBeforeAnyRuntimeProbeAndActuatorRemainsPrivate() throws Exception {
    assertThat(browser().get("/api/admin/diagnostics").statusCode()).isEqualTo(401);
    assertThat(login("demo-user-1").get("/api/admin/diagnostics?role=ADMIN&userId=1").statusCode())
        .isEqualTo(403);
    assertThat(login("demo-admin").get("/actuator/env").statusCode()).isEqualTo(403);
    verify(runtime, never()).health();
    verify(runtime, never()).pool();
  }

  @Test
  void unavailableProbeResultsRemainExplicitNullsInAdministratorResponse() throws Exception {
    // Serialization boundary only: real exhausted/closed pool checks use private pools separately.
    doReturn(new RuntimeDiagnostics.Health("DOWN", "UP", "DOWN", Instant.now()))
        .when(runtime)
        .health();
    doReturn(
            new RuntimeDiagnostics.Pool(
                false, Instant.now(), null, null, null, null, "POOL_CLOSED"))
        .when(runtime)
        .pool();
    var response = login("demo-admin").get("/api/admin/diagnostics");
    assertThat(response.statusCode()).isEqualTo(200);
    var data = body(response);
    assertThat(data.path("health").path("status").asText()).isEqualTo("DOWN");
    assertThat(data.path("pool").path("available").asBoolean(true)).isFalse();
    for (var field : new String[] {"active", "idle", "max", "waiting"}) {
      assertThat(data.path("pool").has(field)).isTrue();
      assertThat(data.path("pool").path(field).isNull()).isTrue();
    }
    assertThat(data.path("pool").path("unavailableReason").asText()).isEqualTo("POOL_CLOSED");
  }

  private void awaitCompleted(long requests) {
    long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    while ((metrics.snapshot().requests() != requests || metrics.snapshot().inFlight() != 0)
        && System.nanoTime() < deadline) {
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
    }
    assertThat(metrics.snapshot().requests()).isEqualTo(requests);
    assertThat(metrics.snapshot().inFlight()).isZero();
  }
}
