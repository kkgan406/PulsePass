package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ToolFrameworkTest {
    private final ObjectMapper json = new ObjectMapper();
    private final JsonNode empty = json.createObjectNode();
    private AgentTool<Void> fake(String name, Duration timeout, Runnable task) {
        return new AgentTool<>() {
            public ToolDefinition definition() { return new ToolDefinition(name, "test", Map.of("type", "object"), timeout, true); }
            public Void parseArguments(JsonNode n) { ToolArgumentValidator.empty(n); return null; }
            public ToolResult execute(Void unused, ToolContext c) {
                task.run();
                return new ToolResult(c.executionId(), name, ToolStatus.OK, Instant.now(), "fake", "test", null, List.of(), null);
            }
        };
    }
    @Test void registryRejectsDuplicatesAndUnknown() {
        var t = fake("get_system_health", Duration.ofSeconds(1), () -> {});
        assertThrows(IllegalArgumentException.class, () -> new ToolRegistry(List.of(t, t)));
        assertThrows(IllegalArgumentException.class, () -> new ToolRegistry(List.of(fake("shell", Duration.ofSeconds(1), () -> {}))));
        assertThrows(IllegalArgumentException.class, () -> new ToolDefinition("x", "x", Map.of(), Duration.ofSeconds(1), false));
    }
    @Test void authorizationAndValidationPrecedeExecution() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var registry = new ToolRegistry(List.of(fake("get_system_health", Duration.ofSeconds(1), calls::incrementAndGet)));
        try (var denied = new ToolExecutor(registry, () -> false, 1, 1)) {
            assertEquals(ToolStatus.FORBIDDEN, denied.execute("get_system_health", empty, null).status());
        }
        try (var allowed = new ToolExecutor(registry, () -> true, 1, 1)) {
            assertEquals(ToolStatus.NOT_FOUND, allowed.execute("arbitrary", empty, null).status());
            assertEquals(ToolStatus.INVALID_ARGUMENT, allowed.execute("get_system_health", json.readTree("{\"sql\":\"select 1\"}"), null).status());
            assertEquals(ToolStatus.OK, allowed.execute("get_system_health", empty, null).status());
        }
        assertEquals(1, calls.get());
    }
    @Test void windowsAreStrictAndBounded() throws Exception {
        assertEquals(Duration.ofHours(24), Duration.between(ToolArgumentValidator.window(json.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-02T00:00:00Z\"}")).from(), Instant.parse("2026-01-02T00:00:00Z")));
        assertThrows(IllegalArgumentException.class, () -> ToolArgumentValidator.window(json.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-02T00:00:01Z\"}")));
        assertThrows(IllegalArgumentException.class, () -> ToolArgumentValidator.window(json.readTree("{\"from\":1,\"to\":\"2026-01-02T00:00:00Z\"}")));
    }
    @Test void saturationAndTimeoutAreBounded() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        var t = fake("get_system_health", Duration.ofMillis(300), () -> {
            entered.countDown();
            try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        try (var executor = new ToolExecutor(new ToolRegistry(List.of(t)), () -> true, 1, 1)) {
            Thread first = new Thread(() -> executor.execute("get_system_health", empty, null)); first.start();
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            Thread second = new Thread(() -> executor.execute("get_system_health", empty, null)); second.start();
            Thread.sleep(50);
            assertEquals(ToolStatus.BUSY, executor.execute("get_system_health", empty, null).status());
            first.join(1000); second.join(1000);
            assertFalse(first.isAlive()); assertFalse(second.isAlive());
            release.countDown();
        }
    }
}
