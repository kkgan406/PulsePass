package com.pulsepass.support;

import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class LoadResourceProbe {
  private final Supplier<Cpu> cpu;
  private final Supplier<Memory> memory;
  private final Supplier<Environment> environment;
  private final Supplier<RuntimeDiagnostics.Pool> pool;
  private final Clock clock;

  public record Cpu(Long processCpuNanos, Double processCpuLoad) {}

  public record Memory(
      Long heapUsedBytes,
      Long heapCommittedBytes,
      Long nonHeapUsedBytes,
      Long hostTotalBytes,
      Long hostFreeBytes) {}

  public record Environment(
      String osName,
      String osVersion,
      String architecture,
      int availableProcessors,
      String javaVersion) {}

  public record Snapshot(
      Instant sampledAt,
      Cpu cpu,
      Memory memory,
      Environment environment,
      RuntimeDiagnostics.Pool pool,
      List<String> unavailable) {
    public Snapshot {
      unavailable = List.copyOf(unavailable);
    }
  }

  LoadResourceProbe(
      Supplier<Cpu> cpu,
      Supplier<Memory> memory,
      Supplier<Environment> environment,
      Supplier<RuntimeDiagnostics.Pool> pool,
      Clock clock) {
    this.cpu = Objects.requireNonNull(cpu);
    this.memory = Objects.requireNonNull(memory);
    this.environment = Objects.requireNonNull(environment);
    this.pool = Objects.requireNonNull(pool);
    this.clock = Objects.requireNonNull(clock);
  }

  public static LoadResourceProbe jvm(Supplier<RuntimeDiagnostics.Pool> pool) {
    return new LoadResourceProbe(
        () -> {
          var os = ManagementFactory.getOperatingSystemMXBean();
          return os instanceof com.sun.management.OperatingSystemMXBean extended
              ? new Cpu(extended.getProcessCpuTime(), extended.getProcessCpuLoad())
              : new Cpu(null, null);
        },
        () -> {
          var bean = ManagementFactory.getMemoryMXBean();
          var heap = bean.getHeapMemoryUsage();
          var nonHeap = bean.getNonHeapMemoryUsage();
          var os = ManagementFactory.getOperatingSystemMXBean();
          Long total = null;
          Long free = null;
          if (os instanceof com.sun.management.OperatingSystemMXBean extended) {
            total = extended.getTotalMemorySize();
            free = extended.getFreeMemorySize();
          }
          return new Memory(heap.getUsed(), heap.getCommitted(), nonHeap.getUsed(), total, free);
        },
        () -> {
          var os = ManagementFactory.getOperatingSystemMXBean();
          return new Environment(
              os.getName(),
              os.getVersion(),
              os.getArch(),
              os.getAvailableProcessors(),
              System.getProperty("java.version"));
        },
        pool,
        Clock.systemUTC());
  }

  public Snapshot sample() {
    Instant sampledAt = clock.instant();
    var unavailable = new ArrayList<String>();
    var cpuReading = read(cpu, "CPU", unavailable);
    if (cpuReading != null) {
      Long nanos = nonnegative(cpuReading.processCpuNanos(), "PROCESS_CPU_TIME", unavailable);
      Double load = cpuReading.processCpuLoad();
      if (load == null || !Double.isFinite(load) || load < 0 || load > 1) {
        load = null;
        unavailable.add("PROCESS_CPU_LOAD_UNAVAILABLE");
      }
      cpuReading = new Cpu(nanos, load);
    }
    var memoryReading = read(memory, "MEMORY", unavailable);
    if (memoryReading != null) {
      memoryReading =
          new Memory(
              nonnegative(memoryReading.heapUsedBytes(), "HEAP_USED", unavailable),
              nonnegative(memoryReading.heapCommittedBytes(), "HEAP_COMMITTED", unavailable),
              nonnegative(memoryReading.nonHeapUsedBytes(), "NON_HEAP_USED", unavailable),
              nonnegative(memoryReading.hostTotalBytes(), "HOST_TOTAL", unavailable),
              nonnegative(memoryReading.hostFreeBytes(), "HOST_FREE", unavailable));
    }
    var environmentReading = read(environment, "ENVIRONMENT", unavailable);
    var poolReading = read(pool, "POOL", unavailable);
    if (poolReading != null && !poolReading.available())
      unavailable.add(
          poolReading.unavailableReason() == null
              ? "POOL_UNAVAILABLE"
              : poolReading.unavailableReason());
    return new Snapshot(
        sampledAt, cpuReading, memoryReading, environmentReading, poolReading, unavailable);
  }

  private static Long nonnegative(Long value, String field, List<String> unavailable) {
    if (value == null || value < 0) {
      unavailable.add(field + "_UNAVAILABLE");
      return null;
    }
    return value;
  }

  private static <T> T read(Supplier<T> source, String name, List<String> unavailable) {
    try {
      return Objects.requireNonNull(source.get());
    } catch (RuntimeException failure) {
      unavailable.add(name + "_READ_FAILED");
      return null;
    }
  }
}
