package com.pulsepass.support;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.CpuStatsConfig;
import com.github.dockerjava.api.model.Statistics;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

public final class ContainerResourceProbe {
  private final String containerId;
  private final Reader reader;
  private final Clock clock;

  @FunctionalInterface
  interface Reader {
    Statistics read(Duration budget) throws Exception;
  }

  public record Sample(
      boolean available,
      String containerId,
      Instant observedAt,
      Instant readAt,
      Instant previousReadAt,
      Long cpuUsageNanos,
      Long previousCpuUsageNanos,
      Long systemCpuUsageNanos,
      Long previousSystemCpuUsageNanos,
      Long onlineCpus,
      BigDecimal cpuPercent,
      Long memoryUsageBytes,
      Long memoryLimitBytes,
      List<String> unavailable) {
    public Sample {
      unavailable = List.copyOf(unavailable);
    }
  }

  ContainerResourceProbe(String containerId, Reader reader, Clock clock) {
    if (containerId == null || !containerId.matches("[0-9a-f]{64}"))
      throw new IllegalArgumentException("Invalid owned container identifier");
    this.containerId = containerId;
    this.reader = Objects.requireNonNull(reader);
    this.clock = Objects.requireNonNull(clock);
  }

  public static ContainerResourceProbe forContainer(DockerClient client, String ownedContainerId) {
    Objects.requireNonNull(client);
    return new ContainerResourceProbe(
        ownedContainerId,
        budget -> {
          var value = new AtomicReference<Statistics>();
          try (var command = client.statsCmd(ownedContainerId).withNoStream(true);
              var callback =
                  new ResultCallback.Adapter<Statistics>() {
                    @Override
                    public void onNext(Statistics stats) {
                      value.compareAndSet(null, stats);
                    }
                  }) {
            command.exec(callback);
            if (!callback.awaitCompletion(budget.toMillis(), TimeUnit.MILLISECONDS))
              throw new TimeoutException();
            return Objects.requireNonNull(value.get());
          }
        },
        Clock.systemUTC());
  }

  public Sample sample() {
    Statistics stats;
    try {
      stats = Objects.requireNonNull(reader.read(Duration.ofSeconds(3)));
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      return unavailable("CONTAINER_STATS_INTERRUPTED");
    } catch (TimeoutException failure) {
      return unavailable("CONTAINER_STATS_TIMEOUT");
    } catch (Exception failure) {
      return unavailable("CONTAINER_STATS_FAILED");
    }
    var missing = new ArrayList<String>();
    Instant readAt = timestamp(stats.getRead(), "READ_TIME", missing);
    Instant previousReadAt = timestamp(stats.getPreread(), "PREVIOUS_READ_TIME", missing);
    var current = stats.getCpuStats();
    var previous = stats.getPreCpuStats();
    Long cpu = number(usage(current), "CPU_USAGE", false, missing);
    Long oldCpu = number(usage(previous), "PREVIOUS_CPU_USAGE", false, missing);
    Long system =
        number(
            current == null ? null : current.getSystemCpuUsage(),
            "SYSTEM_CPU_USAGE",
            false,
            missing);
    Long oldSystem =
        number(
            previous == null ? null : previous.getSystemCpuUsage(),
            "PREVIOUS_SYSTEM_CPU_USAGE",
            false,
            missing);
    Long cpus =
        number(current == null ? null : current.getOnlineCpus(), "ONLINE_CPUS", true, missing);
    BigDecimal percent = null;
    if (cpu != null
        && oldCpu != null
        && system != null
        && oldSystem != null
        && cpus != null
        && cpu >= oldCpu
        && system > oldSystem
        && readAt != null
        && previousReadAt != null
        && previousReadAt.isAfter(Instant.EPOCH)
        && readAt.isAfter(previousReadAt)) {
      percent =
          BigDecimal.valueOf(cpu - oldCpu)
              .multiply(BigDecimal.valueOf(cpus))
              .multiply(BigDecimal.valueOf(100))
              .divide(BigDecimal.valueOf(system - oldSystem), 6, RoundingMode.HALF_EVEN);
    } else missing.add("CPU_INTERVAL_UNAVAILABLE");
    var memory = stats.getMemoryStats();
    Long used = number(memory == null ? null : memory.getUsage(), "MEMORY_USAGE", false, missing);
    Long limit = number(memory == null ? null : memory.getLimit(), "MEMORY_LIMIT", true, missing);
    return new Sample(
        true,
        containerId,
        clock.instant(),
        readAt,
        previousReadAt,
        cpu,
        oldCpu,
        system,
        oldSystem,
        cpus,
        percent,
        used,
        limit,
        missing);
  }

  private Sample unavailable(String reason) {
    return new Sample(
        false,
        containerId,
        clock.instant(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(reason));
  }

  private static Long usage(CpuStatsConfig stats) {
    return stats == null || stats.getCpuUsage() == null
        ? null
        : stats.getCpuUsage().getTotalUsage();
  }

  private static Long number(Long value, String field, boolean positive, List<String> missing) {
    if (value == null || value < 0 || (positive && value == 0)) {
      missing.add(field + "_UNAVAILABLE");
      return null;
    }
    return value;
  }

  private static Instant timestamp(String raw, String field, List<String> missing) {
    try {
      return Instant.parse(raw);
    } catch (RuntimeException failure) {
      missing.add(field + "_UNAVAILABLE");
      return null;
    }
  }
}
