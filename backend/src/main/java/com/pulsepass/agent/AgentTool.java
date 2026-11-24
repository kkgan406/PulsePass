package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;

/** Implementations must check the context immediately before external work. */
public interface AgentTool<A> {
    ToolDefinition definition();
    A parseArguments(JsonNode arguments) throws IllegalArgumentException;
    ToolResult execute(A arguments, ToolContext context);
}
