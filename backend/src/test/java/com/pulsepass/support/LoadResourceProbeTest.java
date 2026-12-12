package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LoadResourceProbeTest {
  private final Instant now = Instant.parse("2026-12-12T07:10:00Z");
  private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
  private final LoadResourceProbe.Cpu cpu = new LoadResourceProbe.Cpu(123L, 0.25);
  private final LoadResourceProbe.Memory memory =
      new LoadResourceProbe.Memory(100L, 200L, 30L, 1000L, 400L);
  private final LoadResourceProbe.Environment environment =
      new LoadResourceProbe.Environment("Synthetic OS", "1", "test", 8, "21-test");
  private final RuntimeDiagnostics.Pool pool =
      new RuntimeDiagnostics.Pool(true, now, 2, 8, 10, 0, null);

  @Test
  void knownValuesAndZeroRemainRealValuesWithExplicitCollectionTime() {
    var probe =
        new LoadResourceProbe(
            () -> new LoadResourceProbe.Cpu(0L, 0.0),
            () -> memory,
            () -> environment,
            () -> pool,
            clock);
    var sample = probe.sample();
    assertThat(sample.sampledAt()).isEqualTo(now);
    assertThat(sample.cpu().processCpuNanos()).isZero();
    assertThat(sample.cpu().processCpuLoad()).isZero();
    assertThat(sample.memory()).isEqualTo(memory);
    assertThat(sample.environment()).isEqualTo(environment);
    assertThat(sample.pool()).isEqualTo(pool);
    assertThat(sample.unavailable()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(doubles = {-1, 1.1, Double.NaN, Double.POSITIVE_INFINITY})
  void unsupportedOrInvalidCpuLoadIsUnknownInsteadOfAHealthyZero(double load) {
    var probe =
        new LoadResourceProbe(
            () -> new LoadResourceProbe.Cpu(-1L, load),
            () -> memory,
            () -> environment,
            () -> pool,
            clock);
    var sample = probe.sample();
    assertThat(sample.cpu().processCpuNanos()).isNull();
    assertThat(sample.cpu().processCpuLoad()).isNull();
    assertThat(sample.unavailable())
        .contains("PROCESS_CPU_TIME_UNAVAILABLE", "PROCESS_CPU_LOAD_UNAVAILABLE");
    assertThat(sample.memory()).isEqualTo(memory);
  }

  @Test
  void unavailableMemoryFieldsDoNotEraseOtherKnownFieldsOrBecomeZero() {
    var probe =
        new LoadResourceProbe(
            () -> cpu,
            () -> new LoadResourceProbe.Memory(0L, 200L, -1L, -1L, -1L),
            () -> environment,
            () -> pool,
            clock);
    var sample = probe.sample();
    assertThat(sample.memory().heapUsedBytes()).isZero();
    assertThat(sample.memory().heapCommittedBytes()).isEqualTo(200);
    assertThat(sample.memory().nonHeapUsedBytes()).isNull();
    assertThat(sample.memory().hostTotalBytes()).isNull();
    assertThat(sample.memory().hostFreeBytes()).isNull();
    assertThat(sample.unavailable())
        .contains("NON_HEAP_USED_UNAVAILABLE", "HOST_TOTAL_UNAVAILABLE", "HOST_FREE_UNAVAILABLE");
  }

  private <T> Supplier<T> failed() {
    return () -> {
      throw new IllegalStateException("jdbc:SYNTHETIC_SECRET");
    };
  }

  @ParameterizedTest
  @ValueSource(strings = {"CPU", "MEMORY", "ENVIRONMENT", "POOL"})
  void oneFailedSourceDoesNotHideOtherReadingsOrExposeItsException(String source) {
    var probe =
        new LoadResourceProbe(
            source.equals("CPU") ? failed() : () -> cpu,
            source.equals("MEMORY") ? failed() : () -> memory,
            source.equals("ENVIRONMENT") ? failed() : () -> environment,
            source.equals("POOL") ? failed() : () -> pool,
            clock);
    var sample = probe.sample();
    assertThat(sample.unavailable()).contains(source + "_READ_FAILED");
    assertThat(sample.toString()).doesNotContain("SYNTHETIC_SECRET", "jdbc:");
    if (source.equals("CPU")) assertThat(sample.cpu()).isNull();
    else assertThat(sample.cpu()).isEqualTo(cpu);
    if (source.equals("MEMORY")) assertThat(sample.memory()).isNull();
    else assertThat(sample.memory()).isEqualTo(memory);
    if (source.equals("ENVIRONMENT")) assertThat(sample.environment()).isNull();
    else assertThat(sample.environment()).isEqualTo(environment);
    if (source.equals("POOL")) assertThat(sample.pool()).isNull();
    else assertThat(sample.pool()).isEqualTo(pool);
  }

  @Test
  void closedPoolStaysExplicitlyUnavailableWithNullCounts() {
    var closed = new RuntimeDiagnostics.Pool(false, now, null, null, null, null, "POOL_CLOSED");
    var sample =
        new LoadResourceProbe(() -> cpu, () -> memory, () -> environment, () -> closed, clock)
            .sample();
    assertThat(sample.pool()).isEqualTo(closed);
    assertThat(sample.unavailable()).contains("POOL_CLOSED");
  }
}
