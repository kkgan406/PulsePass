package com.pulsepass.agent.calling;

import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.LlmUsage;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ToolCallingResult(UUID requestId, String status, String text, int modelCalls, int toolCalls,
        String tool, String modelToolCallId, UUID executionId, ToolStatus toolStatus, Map<String,Object> evidence,
        List<LlmUsage> usage, long elapsedMillis, String errorCode, String limitation) {
    public ToolCallingResult { usage=java.util.Collections.unmodifiableList(new java.util.ArrayList<>(usage)); }
    @Override public String toString() { return "ToolCallingResult[requestId="+requestId+", status="+status+", text=REDACTED]"; }
}
