package com.pulsepass.agent;

import java.util.UUID;

/** Execution context is created by a trusted entry point, never from request JSON. */
public record ToolContext(UUID executionId, String correlationId, long deadlineNanos) {
    public boolean expired() { return System.nanoTime() - deadlineNanos >= 0; }
    public long remainingNanos() { return Math.max(0, deadlineNanos - System.nanoTime()); }
    public void requireTimeRemaining() {
        if (expired() || Thread.currentThread().isInterrupted()) throw new ToolDeadlineException();
    }
}
