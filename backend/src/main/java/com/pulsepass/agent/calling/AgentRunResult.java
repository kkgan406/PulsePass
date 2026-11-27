package com.pulsepass.agent.calling;

import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.LlmUsage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AgentRunResult(UUID runId,String status,String stopReason,String finalText,int modelCalls,int toolCalls,
        List<Evidence> evidence,List<LlmUsage> modelUsage,long elapsedMillis,String errorCode,List<String> limitations) {
    public record Evidence(UUID executionId,String tool,ToolStatus status,Instant observedAt,String source,String scope,String safeJson,List<String> limitations) {
        public Evidence { limitations=List.copyOf(limitations); }
    }
    public AgentRunResult {
        evidence=List.copyOf(evidence);modelUsage=java.util.Collections.unmodifiableList(new java.util.ArrayList<>(modelUsage));limitations=List.copyOf(limitations);
    }
    @Override public String toString(){return "AgentRunResult[runId="+runId+",status="+status+",text=REDACTED,evidence=REDACTED]";}
}
