package com.pulsepass.agent;

import java.util.UUID;

/** Execution context is created by a trusted entry point, never from request JSON. */
public final class ToolContext {
    private final UUID executionId;
    private final String correlationId;
    private final long deadlineNanos;
    private volatile ToolResult evidenceSnapshot;
    public ToolContext(UUID executionId, String correlationId, long deadlineNanos) {
        this.executionId = executionId; this.correlationId = correlationId; this.deadlineNanos = deadlineNanos;
    }
    public UUID executionId() { return executionId; }
    public String correlationId() { return correlationId; }
    public long deadlineNanos() { return deadlineNanos; }
    public void publishEvidence(ToolResult snapshot) { evidenceSnapshot = snapshot; }
    public ToolResult evidenceSnapshot() { return evidenceSnapshot; }
    public boolean expired() { return System.nanoTime() - deadlineNanos >= 0; }
    public long remainingNanos() { return Math.max(0, deadlineNanos - System.nanoTime()); }
    public void requireTimeRemaining() {
        if (expired() || Thread.currentThread().isInterrupted()) throw new ToolDeadlineException();
    }
}
