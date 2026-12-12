package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.diagnostics.RuntimeDiagnostics;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RuntimeDiagnosticsIntegrationTest extends MySqlIntegrationTest {
  @Autowired RuntimeDiagnostics diagnostics;
  @Autowired HikariDataSource source;
  @Autowired ApplicationAvailability availability;

  @Test
  void healthAndPoolReadRealMySqlAndBorrowedConnections() throws Exception {
    assertThat(diagnostics.health().status()).isEqualTo("UP");
    assertThat(diagnostics.health().database()).isEqualTo("UP");
    try (var held = source.getConnection()) {
      var snapshot = diagnostics.pool();
      assertThat(held.isValid(1)).isTrue();
      assertThat(snapshot.available()).isTrue();
      assertThat(snapshot.active()).isGreaterThanOrEqualTo(1);
      assertThat(snapshot.idle()).isGreaterThanOrEqualTo(0);
      assertThat(snapshot.max()).isEqualTo(source.getMaximumPoolSize());
      assertThat(snapshot.waiting()).isZero();
    }
  }

  @Test
  void exhaustedAndClosedPrivatePoolAreUnavailableWithoutStoppingDatabase() throws Exception {
    try (var local = privatePool(250)) {
      var collector = new RuntimeDiagnostics(local, availability);
      try (var held = local.getConnection()) {
        long started = System.nanoTime();
        assertThat(collector.health().database()).isEqualTo("DOWN");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(held.isValid(1)).isTrue();
        assertThat(collector.pool().active()).isEqualTo(1);
        assertThat(collector.pool().available()).isTrue();
      }
      local.close();
      assertThat(collector.pool().available()).isFalse();
      assertThat(collector.pool().active()).isNull();
      assertThat(collector.pool().unavailableReason()).isEqualTo("POOL_CLOSED");
      assertThat(collector.health().database()).isEqualTo("DOWN");
    }
    assertThat(diagnostics.health().database()).isEqualTo("UP");
  }

  @Test
  void poolWaitingCountReflectsARealPendingBorrowAndConvergesAfterRelease() throws Exception {
    try (var local = privatePool(2000);
        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var collector = new RuntimeDiagnostics(local, availability);
      var held = local.getConnection();
      try {
        var future =
            executor.submit(
                () -> {
                  try (var borrowed = local.getConnection()) {
                    return borrowed.isValid(1);
                  }
                });
        long deadline = System.nanoTime() + Duration.ofMillis(1500).toNanos();
        while (collector.pool().waiting() != 1 && System.nanoTime() < deadline) {
          LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
        assertThat(collector.pool().waiting()).isEqualTo(1);
        assertThat(collector.pool().active()).isEqualTo(1);
        held.close();
        assertThat(future.get(3, TimeUnit.SECONDS)).isTrue();
        assertThat(collector.pool().waiting()).isZero();
        assertThat(collector.pool().active()).isZero();
      } finally {
        held.close();
      }
    }
  }

  @Test
  void diagnosticsDoesNotShortenSharedTransactionPoolBudgets() {
    assertThat(source.getConnectionTimeout()).isEqualTo(30000);
    assertThat(source.getValidationTimeout()).isEqualTo(5000);
  }

  @Test
  void longAcquisitionTimeoutCannotExtendDiagnosticDeadline() throws Exception {
    try (var local = privatePool(5000);
        var collector = new RuntimeDiagnostics(local, availability);
        var held = local.getConnection()) {
      long started = System.nanoTime();
      assertThat(collector.health().database()).isEqualTo("DOWN");
      assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
      assertThat(held.isValid(1)).isTrue();
    }
  }

  private HikariDataSource privatePool(long timeoutMillis) {
    var config = new HikariConfig();
    config.setJdbcUrl(MYSQL.getJdbcUrl());
    config.setUsername(MYSQL.getUsername());
    config.setPassword(MYSQL.getPassword());
    config.setMaximumPoolSize(1);
    config.setMinimumIdle(0);
    config.setConnectionTimeout(timeoutMillis);
    config.setValidationTimeout(250);
    return new HikariDataSource(config);
  }
}
