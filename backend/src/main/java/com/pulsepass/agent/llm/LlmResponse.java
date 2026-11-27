package com.pulsepass.agent.llm;
import java.util.UUID;
public record LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason,
                          LlmUsage usage, long elapsedMillis, String errorCode, Integer httpStatus, LlmToolCall toolCall, java.util.List<LlmToolCall> toolCalls) {
    public LlmResponse { toolCalls=toolCalls==null ? (toolCall==null?java.util.List.of():java.util.List.of(toolCall)) : java.util.List.copyOf(toolCalls); if ((toolCall==null) != toolCalls.isEmpty() || (toolCall!=null && !toolCall.equals(toolCalls.getFirst()))) throw new IllegalArgumentException("Inconsistent tool calls"); }
    public LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason, LlmUsage usage, long elapsedMillis, String errorCode, Integer httpStatus, LlmToolCall toolCall) { this(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,httpStatus,toolCall,null); }
    public LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason, LlmUsage usage, long elapsedMillis, String errorCode) {
        this(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,null,null);
    }
    public LlmResponse(UUID requestId, String model, LlmStatus status, String content, String finishReason, LlmUsage usage, long elapsedMillis, String errorCode, Integer httpStatus) {
        this(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,httpStatus,null);
    }
    LlmResponse withHttpStatus(int code) { return new LlmResponse(requestId,model,status,content,finishReason,usage,elapsedMillis,errorCode,code,toolCall,toolCalls); }
    @Override public String toString() { return "LlmResponse[requestId="+requestId+", status="+status+", content=REDACTED, elapsedMillis="+elapsedMillis+"]"; }
}
