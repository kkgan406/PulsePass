package com.pulsepass.agent.llm;

import java.util.UUID;
public record LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason,
                          LlmUsage usage, long elapsedMillis, String errorCode, Integer httpStatus) {
    public LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason, LlmUsage usage, long elapsedMillis, String errorCode) {
        this(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,null);
    }
    LlmResponse withHttpStatus(int code) { return new LlmResponse(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,code); }
    @Override public String toString() { return "LlmResponse[requestId="+requestId+", status="+status+", content=REDACTED, elapsedMillis="+elapsedMillis+"]"; }
}
