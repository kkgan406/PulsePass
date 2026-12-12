package com.pulsepass.diagnostics;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.stereotype.Service;

@Service
public class RuntimeDiagnostics implements AutoCloseable {
  private final DataSource dataSource;
  private final ApplicationAvailability availability;
  private final long probeTimeoutMillis;
  private final ThreadPoolExecutor probes;

  @Autowired
  public RuntimeDiagnostics(DataSource dataSource, ApplicationAvailability availability) {
    this(dataSource, availability, Duration.ofMillis(1500));
  }

  RuntimeDiagnostics(
      DataSource dataSource, ApplicationAvailability availability, Duration probeTimeout) {
    this.dataSource = dataSource;
    this.availability = availability;
    this.probeTimeoutMillis = probeTimeout.toMillis();
    this.probes =
        new ThreadPoolExecutor(
            1,
            1,
            30,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),
            Thread.ofVirtual().name("pulsepass-diagnostics-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    this.probes.allowCoreThreadTimeOut(true);
  }

  @Override
  @PreDestroy
  public void close() {
    for (var queued : probes.shutdownNow()) {
      if (queued instanceof Future<?> future) future.cancel(true);
    }
  }

  public Health health() {
    var liveness = availability.getLivenessState();
    String service =
        liveness == null ? "UNKNOWN" : liveness == LivenessState.CORRECT ? "UP" : "DOWN";
    String database = databaseAvailable() ? "UP" : "DOWN";
    String status = "DOWN".equals(service) || "DOWN".equals(database) ? "DOWN" : service;
    return new Health(status, service, database, Instant.now());
  }

  private boolean validateConnection() {
    try (var connection = dataSource.getConnection()) {
      return connection.isValid(1);
    } catch (SQLException | RuntimeException failure) {
      return false;
    }
  }

  private boolean databaseAvailable() {
    Future<Boolean> probe;
    try {
      probe = probes.submit(this::validateConnection);
    } catch (RejectedExecutionException busyOrClosed) {
      return false;
    }
    try {
      return probe.get(probeTimeoutMillis, TimeUnit.MILLISECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    } catch (ExecutionException | TimeoutException failure) {
      return false;
    } finally {
      if (!probe.isDone()) probe.cancel(true);
      if (probe.isCancelled()) probes.remove((Runnable) probe);
    }
  }

  public Pool pool() {
    if (!(dataSource instanceof HikariDataSource hikari)) return unavailable("POOL_NOT_SUPPORTED");
    try {
      if (hikari.isClosed()) return unavailable("POOL_CLOSED");
      var bean = hikari.getHikariPoolMXBean();
      if (bean == null) return unavailable("POOL_NOT_STARTED");
      return new Pool(
          true,
          Instant.now(),
          bean.getActiveConnections(),
          bean.getIdleConnections(),
          hikari.getMaximumPoolSize(),
          bean.getThreadsAwaitingConnection(),
          null);
    } catch (RuntimeException failure) {
      return unavailable("POOL_METRICS_UNAVAILABLE");
    }
  }

  private Pool unavailable(String reason) {
    return new Pool(false, Instant.now(), null, null, null, null, reason);
  }

  public record Health(String status, String service, String database, Instant observedAt) {}

  public record Pool(
      boolean available,
      Instant observedAt,
      Integer active,
      Integer idle,
      Integer max,
      Integer waiting,
      String unavailableReason) {}
}
