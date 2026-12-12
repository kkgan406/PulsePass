package com.pulsepass.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;

class RuntimeDiagnosticsTest {
  private final ApplicationAvailability availability = mock(ApplicationAvailability.class);
  private final DataSource source = mock(DataSource.class);
  private final RuntimeDiagnostics diagnostics = new RuntimeDiagnostics(source, availability);

  @AfterEach
  void closeCollector() {
    diagnostics.close();
  }

  @Test
  void healthyRequiresActualDatabaseValidationAndLiveApplication() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
    var connection = mock(Connection.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.isValid(1)).thenReturn(true);
    var health = diagnostics.health();
    assertThat(health.status()).isEqualTo("UP");
    assertThat(health.service()).isEqualTo("UP");
    assertThat(health.database()).isEqualTo("UP");
    assertThat(health.observedAt()).isNotNull();
    verify(connection).close();
  }

  @Test
  void failedValidationCannotBePresentedAsHealthy() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
    when(source.getConnection()).thenReturn(mock(Connection.class));
    assertThat(diagnostics.health().database()).isEqualTo("DOWN");
    assertThat(diagnostics.health().status()).isEqualTo("DOWN");
  }

  @Test
  void databaseFailureIsDownAndDoesNotLeakConnectionDetails() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
    when(source.getConnection())
        .thenThrow(new SQLException("jdbc:mysql://private-host/password-secret"));
    var health = diagnostics.health();
    assertThat(health.service()).isEqualTo("UP");
    assertThat(health.database()).isEqualTo("DOWN");
    assertThat(health.status()).isEqualTo("DOWN");
    assertThat(health.toString()).doesNotContain("jdbc:", "private-host", "password-secret");
  }

  @Test
  void brokenLivenessCannotBeHiddenByAHealthyDatabase() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.BROKEN);
    var connection = mock(Connection.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.isValid(1)).thenReturn(true);
    assertThat(diagnostics.health().service()).isEqualTo("DOWN");
    assertThat(diagnostics.health().status()).isEqualTo("DOWN");
  }

  @Test
  void missingLivenessIsUnknownRatherThanInventedUp() throws Exception {
    var connection = mock(Connection.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.isValid(1)).thenReturn(true);
    assertThat(diagnostics.health().service()).isEqualTo("UNKNOWN");
    assertThat(diagnostics.health().status()).isEqualTo("UNKNOWN");
    assertThat(diagnostics.health().database()).isEqualTo("UP");
  }

  @Test
  void probeDeadlineDoesNotWaitForSharedPoolAcquisitionTimeout() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
    var connection = mock(Connection.class);
    when(connection.isValid(1)).thenReturn(true);
    when(source.getConnection())
        .thenAnswer(
            call -> {
              Thread.sleep(500);
              return connection;
            });
    try (var bounded = new RuntimeDiagnostics(source, availability, Duration.ofMillis(50))) {
      long started = System.nanoTime();
      assertThat(bounded.health().database()).isEqualTo("DOWN");
      assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(300));
    }
  }

  @Test
  void driverIgnoringInterruptionCannotAccumulateWorkersOrQueuedProbes() throws Exception {
    when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
    var release = new CountDownLatch(1);
    var attempts = new AtomicInteger();
    var connection = mock(Connection.class);
    when(connection.isValid(1)).thenReturn(true);
    when(source.getConnection())
        .thenAnswer(
            call -> {
              attempts.incrementAndGet();
              long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
              while (release.getCount() != 0 && System.nanoTime() < deadline) {
                try {
                  release.await(5, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                }
              }
              return connection;
            });
    try (var bounded = new RuntimeDiagnostics(source, availability, Duration.ofMillis(50))) {
      try {
        assertThat(bounded.health().database()).isEqualTo("DOWN");
        assertThat(bounded.health().database()).isEqualTo("DOWN");
        assertThat(bounded.health().database()).isEqualTo("DOWN");
        assertThat(attempts.get()).isEqualTo(1);
      } finally {
        release.countDown();
      }
      verify(connection, timeout(1000)).close();
    }
  }

  @Test
  void unsupportedPoolDoesNotReturnInventedZeroMetrics() {
    var pool = diagnostics.pool();
    assertUnavailable(pool, "POOL_NOT_SUPPORTED");
  }

  @Test
  void liveHikariMetricsComeFromTheActualBeanAndConfiguredMaximum() {
    var hikari = mock(HikariDataSource.class);
    var bean = mock(HikariPoolMXBean.class);
    when(hikari.getHikariPoolMXBean()).thenReturn(bean);
    when(hikari.getMaximumPoolSize()).thenReturn(12);
    when(bean.getActiveConnections()).thenReturn(3);
    when(bean.getIdleConnections()).thenReturn(2);
    when(bean.getThreadsAwaitingConnection()).thenReturn(4);
    var pool = new RuntimeDiagnostics(hikari, availability).pool();
    assertThat(pool.available()).isTrue();
    assertThat(pool.active()).isEqualTo(3);
    assertThat(pool.idle()).isEqualTo(2);
    assertThat(pool.max()).isEqualTo(12);
    assertThat(pool.waiting()).isEqualTo(4);
    assertThat(pool.unavailableReason()).isNull();
  }

  @Test
  void closedOrUnstartedPoolIsExplicitlyUnavailable() {
    var hikari = mock(HikariDataSource.class);
    assertUnavailable(new RuntimeDiagnostics(hikari, availability).pool(), "POOL_NOT_STARTED");
    when(hikari.isClosed()).thenReturn(true);
    assertUnavailable(new RuntimeDiagnostics(hikari, availability).pool(), "POOL_CLOSED");
  }

  @Test
  void poolReadFailureCannotBeSilentlyReplacedByZeros() {
    var hikari = mock(HikariDataSource.class);
    when(hikari.getHikariPoolMXBean()).thenThrow(new IllegalStateException("private-pool-secret"));
    var pool = new RuntimeDiagnostics(hikari, availability).pool();
    assertUnavailable(pool, "POOL_METRICS_UNAVAILABLE");
    assertThat(pool.toString()).doesNotContain("private-pool-secret");
  }

  private void assertUnavailable(RuntimeDiagnostics.Pool pool, String reason) {
    assertThat(pool.available()).isFalse();
    assertThat(pool.active()).isNull();
    assertThat(pool.idle()).isNull();
    assertThat(pool.max()).isNull();
    assertThat(pool.waiting()).isNull();
    assertThat(pool.unavailableReason()).isEqualTo(reason);
  }
}
