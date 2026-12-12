package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.Statistics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContainerResourceProbeTest {
  private final String id = "a".repeat(64);
  private final Instant now = Instant.parse("2026-12-12T10:10:03Z");
  private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
  private final String stats =
      """
      {"read":"2026-12-12T10:10:02Z","preread":"2026-12-12T10:10:01Z",
       "cpu_stats":{"cpu_usage":{"total_usage":3000000000},"system_cpu_usage":10000000000,"online_cpus":4},
       "precpu_stats":{"cpu_usage":{"total_usage":1000000000},"system_cpu_usage":6000000000},
       "memory_stats":{"usage":4096,"limit":8192}}
      """;

  private ContainerResourceProbe.Sample sample(String json) throws Exception {
    var value = new ObjectMapper().readValue(json, Statistics.class);
    return new ContainerResourceProbe(
            id,
            budget -> {
              assertThat(budget).isEqualTo(Duration.ofSeconds(3));
              return value;
            },
            clock)
        .sample();
  }

  @Test
  void cpuPercentUsesDockerDeltasAndCanExceedOneHundredOnMultipleCores() throws Exception {
    var result = sample(stats);
    assertThat(result.available()).isTrue();
    assertThat(result.containerId()).isEqualTo(id);
    assertThat(result.observedAt()).isEqualTo(now);
    assertThat(result.cpuPercent()).isEqualByComparingTo("200");
    assertThat(result.cpuUsageNanos()).isEqualTo(3000000000L);
    assertThat(result.previousSystemCpuUsageNanos()).isEqualTo(6000000000L);
    assertThat(result.memoryUsageBytes()).isEqualTo(4096);
    assertThat(result.memoryLimitBytes()).isEqualTo(8192);
    assertThat(result.unavailable()).isEmpty();
  }

  @Test
  void actualZeroCpuDeltaAndMemoryUsageRemainMeasuredZero() throws Exception {
    var result =
        sample(stats.replace("3000000000", "1000000000").replace("\"usage\":4096", "\"usage\":0"));
    assertThat(result.cpuPercent()).isZero();
    assertThat(result.memoryUsageBytes()).isZero();
  }

  @Test
  void missingStatsArePartialUnknownRatherThanFakeZero() throws Exception {
    var result = sample("{}");
    assertThat(result.available()).isTrue();
    assertThat(result.cpuPercent()).isNull();
    assertThat(result.memoryUsageBytes()).isNull();
    assertThat(result.memoryLimitBytes()).isNull();
    assertThat(result.unavailable())
        .contains(
            "CPU_INTERVAL_UNAVAILABLE", "MEMORY_USAGE_UNAVAILABLE", "MEMORY_LIMIT_UNAVAILABLE");
  }

  @Test
  void counterResetDoesNotBecomeNegativeOrHealthyCpuPercentage() throws Exception {
    var result = sample(stats.replace("3000000000", "0"));
    assertThat(result.cpuUsageNanos()).isZero();
    assertThat(result.cpuPercent()).isNull();
    assertThat(result.unavailable()).contains("CPU_INTERVAL_UNAVAILABLE");
    assertThat(result.memoryUsageBytes()).isEqualTo(4096);
  }

  @Test
  void zeroSystemDeltaHasNoDivisionOrInventedPercentage() throws Exception {
    assertThat(sample(stats.replace("10000000000", "6000000000")).cpuPercent()).isNull();
  }

  @ParameterizedTest
  @ValueSource(longs = {0, -1})
  void absentCpuCapacityCannotProduceAPercentage(long cpus) throws Exception {
    var result = sample(stats.replace("\"online_cpus\":4", "\"online_cpus\":" + cpus));
    assertThat(result.onlineCpus()).isNull();
    assertThat(result.cpuPercent()).isNull();
  }

  @Test
  void unsupportedCountersAndMalformedProviderTimeAreNotExposedAsValues() throws Exception {
    var result =
        sample(
            stats
                .replace("3000000000", "-1")
                .replace("4096", "-1")
                .replace("2026-12-12T10:10:02Z", "SYNTHETIC_SECRET"));
    assertThat(result.cpuUsageNanos()).isNull();
    assertThat(result.memoryUsageBytes()).isNull();
    assertThat(result.readAt()).isNull();
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET");
  }

  @Test
  void timeoutIsExplicitAndContainsNoPlaceholderMeasurements() {
    var result =
        new ContainerResourceProbe(
                id,
                budget -> {
                  throw new TimeoutException("SYNTHETIC_SECRET");
                },
                clock)
            .sample();
    assertThat(result.available()).isFalse();
    assertThat(result.cpuPercent()).isNull();
    assertThat(result.memoryUsageBytes()).isNull();
    assertThat(result.unavailable()).containsExactly("CONTAINER_STATS_TIMEOUT");
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET");
  }

  @Test
  void dockerFailureDoesNotLeakItsRawMessage() {
    var result =
        new ContainerResourceProbe(
                id,
                budget -> {
                  throw new IllegalStateException("jdbc:SYNTHETIC_SECRET");
                },
                clock)
            .sample();
    assertThat(result.available()).isFalse();
    assertThat(result.unavailable()).containsExactly("CONTAINER_STATS_FAILED");
    assertThat(result.toString()).doesNotContain("SYNTHETIC_SECRET", "jdbc:");
  }

  @Test
  void interruptedReadPreservesCallerInterruption() {
    try {
      var result =
          new ContainerResourceProbe(
                  id,
                  budget -> {
                    throw new InterruptedException();
                  },
                  clock)
              .sample();
      assertThat(result.available()).isFalse();
      assertThat(result.unavailable()).containsExactly("CONTAINER_STATS_INTERRUPTED");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "mysql", "../../personal", "abc123"})
  void invalidContainerIdentifierFailsBeforeAnyDockerRead(String value) {
    assertThatThrownBy(() -> new ContainerResourceProbe(value, budget -> null, clock))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
