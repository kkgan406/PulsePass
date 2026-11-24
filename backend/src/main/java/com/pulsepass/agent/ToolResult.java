package com.pulsepass.agent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ToolResult(UUID executionId, String tool, ToolStatus status, Instant observedAt,
                         String source, String scope, Object data, List<String> limitations, String errorCode) {
    public ToolResult {
        limitations = List.copyOf(limitations);
    }
    public static ToolResult error(UUID id, String tool, ToolStatus status, String code) {
        return new ToolResult(id, tool, status, Instant.now(), "tool_executor", "execution", null, List.of(), code);
    }
}
