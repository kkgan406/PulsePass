package com.pulsepass.agent;

import java.time.Duration;
import java.util.Map;

public record ToolDefinition(String name, String description, Map<String, Object> inputSchema,
                             Duration timeout, boolean readOnly) {
    public ToolDefinition {
        if (name == null || name.isBlank() || description == null || description.isBlank()
                || inputSchema == null || timeout == null || timeout.isZero() || timeout.isNegative() || !readOnly) {
            throw new IllegalArgumentException("Invalid tool definition");
        }
        inputSchema = Map.copyOf(inputSchema);
    }
}
