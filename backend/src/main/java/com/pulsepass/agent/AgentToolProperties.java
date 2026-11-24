package com.pulsepass.agent;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Validated limits for the tool subsystem, independent of the transaction pool. */
@ConfigurationProperties("pulsepass.agent")
public record AgentToolProperties(
        @DefaultValue("2") int workers,
        @DefaultValue("8") int queueCapacity,
        @DefaultValue("2s") Duration basicTimeout,
        @DefaultValue("5s") Duration diagnosticsTimeout,
        @DefaultValue("8192") int maxRequestBytes,
        @DefaultValue("16384") int maxResponseBytes,
        @DefaultValue("24h") Duration orderMaxWindow,
        @DefaultValue("1s") Duration sqlTimeout,
        @DefaultValue("2") int readonlyMaxPoolSize) {
    public AgentToolProperties {
        if (workers < 1 || workers > 8 || queueCapacity < 1 || queueCapacity > 128
                || !between(basicTimeout, Duration.ofMillis(250), Duration.ofSeconds(30))
                || !between(diagnosticsTimeout, basicTimeout, Duration.ofSeconds(60))
                || maxRequestBytes < 256 || maxRequestBytes > 65536
                || maxResponseBytes < 1024 || maxResponseBytes > 131072
                || !between(orderMaxWindow, Duration.ofSeconds(1), Duration.ofHours(24))
                || !between(sqlTimeout, Duration.ofSeconds(1), basicTimeout)
                || basicTimeout.minus(sqlTimeout).compareTo(Duration.ofMillis(250)) < 0
                || sqlTimeout.toMillis() % 1000 != 0
                || readonlyMaxPoolSize < 1 || readonlyMaxPoolSize > 4) {
            throw new IllegalArgumentException("Invalid agent resource limits");
        }
    }
    private static boolean between(Duration value, Duration min, Duration max) {
        return value != null && min != null && max != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }
}
