package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Internal framework; the supplied authorization must check the calling thread's trusted identity. */
public final class ToolExecutor implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(ToolExecutor.class);
    private final ToolRegistry registry;
    private final Supplier<BooleanSupplier> authorizeAndCapture;
    private final ThreadPoolExecutor workers;
    private final MeterRegistry meters;

    ToolExecutor(ToolRegistry registry, BooleanSupplier authorized, int workerCount, int queueCapacity) {
        this(registry, authorized, workerCount, queueCapacity, null);
    }
    ToolExecutor(ToolRegistry registry, BooleanSupplier authorized, int workerCount, int queueCapacity, MeterRegistry meters) {
        this(registry, () -> authorized.getAsBoolean() ? authorized : null, workerCount, queueCapacity, meters);
    }
    ToolExecutor(ToolRegistry registry, Supplier<BooleanSupplier> authorizeAndCapture, int workerCount, int queueCapacity, MeterRegistry meters) {
        if (workerCount < 1 || queueCapacity < 1) throw new IllegalArgumentException("Invalid capacity");
        this.registry = registry;
        this.authorizeAndCapture = authorizeAndCapture;
        this.meters = meters;
        this.workers = new ThreadPoolExecutor(workerCount, workerCount, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), new ThreadPoolExecutor.AbortPolicy());
    }

    public ToolResult execute(String name, JsonNode arguments, String correlationId) {
        if (correlationId != null && !correlationId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")) correlationId = null;
        long started = System.nanoTime();
        ToolResult result = executeInternal(name, arguments, correlationId, started);
        long elapsed = System.nanoTime() - started;
        String safeName = ToolRegistry.ALLOWED.contains(result.tool()) ? result.tool() : "unknown";
        try {
            if (meters != null) {
                meters.counter("pulsepass.agent.tool.executions", "tool", safeName, "status", result.status().name()).increment();
                meters.timer("pulsepass.agent.tool.duration", "tool", safeName).record(elapsed, TimeUnit.NANOSECONDS);
            }
            LOG.info("event=agent_tool execution_id={} correlation_id={} tool={} status={} elapsed_ms={} error_code={}",
                    result.executionId(), correlationId, safeName, result.status(), TimeUnit.NANOSECONDS.toMillis(elapsed), result.errorCode());
        } catch (RuntimeException ignored) { /* Observability must not change execution. */ }
        return result;
    }
    private ToolResult executeInternal(String name, JsonNode arguments, String correlationId, long started) {
        UUID id = UUID.randomUUID();
        BooleanSupplier reauthorize;
        try { reauthorize = authorizeAndCapture.get(); }
        catch (RuntimeException e) { reauthorize = null; }
        if (reauthorize == null) return ToolResult.error(id, "unknown", ToolStatus.FORBIDDEN, "FORBIDDEN");
        AgentTool<?> tool = registry.find(name);
        if (tool == null) return ToolResult.error(id, "unknown", ToolStatus.NOT_FOUND, "NOT_FOUND");
        Object parsed;
        try { parsed = tool.parseArguments(arguments); }
        catch (IllegalArgumentException e) { return ToolResult.error(id, name, ToolStatus.INVALID_ARGUMENT, "INVALID_ARGUMENT"); }
        Duration timeout = tool.definition().timeout();
        long deadline = started + timeout.toNanos();
        ToolContext context = new ToolContext(id, correlationId, deadline);
        if (context.expired()) return ToolResult.error(id, name, ToolStatus.TIMEOUT, "TIMEOUT");
        Future<ToolResult> future;
        BooleanSupplier executionAuthorization = reauthorize;
        try {
            future = workers.submit(() -> {
                if (correlationId != null) MDC.put("correlation_id", correlationId);
                try {
                    context.requireTimeRemaining();
                    boolean current;
                    try { current = executionAuthorization.getAsBoolean(); } catch (RuntimeException e) { current = false; }
                    context.requireTimeRemaining();
                    if (!current) return ToolResult.error(id, name, ToolStatus.FORBIDDEN, "FORBIDDEN");
                    return invoke(tool, parsed, context);
                }
                finally { MDC.remove("correlation_id"); }
            });
        } catch (RejectedExecutionException e) { return ToolResult.error(id, name, ToolStatus.BUSY, "BUSY"); }
        try {
            return future.get(context.remainingNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            workers.remove((Runnable) future);
            ToolResult snapshot = context.evidenceSnapshot();
            if (snapshot != null && name.equals("get_operational_diagnostics")) return new ToolResult(id, name, snapshot.status(),
                    snapshot.observedAt(), snapshot.source(), snapshot.scope(), snapshot.data(), snapshot.limitations(), "TIMEOUT");
            return ToolResult.error(id, name, ToolStatus.TIMEOUT, "TIMEOUT");
        } catch (InterruptedException e) {
            future.cancel(true); workers.remove((Runnable) future); Thread.currentThread().interrupt();
            return ToolResult.error(id, name, ToolStatus.ERROR, "INTERRUPTED");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ToolDeadlineException) {
                ToolResult snapshot = context.evidenceSnapshot();
                if (snapshot != null && name.equals("get_operational_diagnostics")) return new ToolResult(id, name, snapshot.status(),
                        snapshot.observedAt(), snapshot.source(), snapshot.scope(), snapshot.data(), snapshot.limitations(), "TIMEOUT");
                return ToolResult.error(id, name, ToolStatus.TIMEOUT, "TIMEOUT");
            }
            ToolResult snapshot = context.evidenceSnapshot();
            if (snapshot != null && name.equals("get_operational_diagnostics")) return new ToolResult(id, name, snapshot.status(),
                    snapshot.observedAt(), snapshot.source(), snapshot.scope(), snapshot.data(), snapshot.limitations(), "EXECUTION_ERROR");
            return ToolResult.error(id, name, ToolStatus.ERROR, "EXECUTION_ERROR");
        }
    }
    @SuppressWarnings("unchecked")
    private static <A> ToolResult invoke(AgentTool<A> tool, Object argument, ToolContext context) {
        return tool.execute((A) argument, context);
    }
    int queuedTasks() { return workers.getQueue().size(); }
    int activeWorkers() { return workers.getActiveCount(); }
    @Override public void close() { workers.shutdownNow(); }
}
