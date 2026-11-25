package com.pulsepass.agent.llm;
import java.util.List;
import java.util.Map;
public record LlmRequest(List<LlmMessage> messages, int maxOutputTokens, Mode mode,
                         List<Map<String,Object>> tools, com.pulsepass.agent.calling.TrustedToolContinuation continuation) {
    public enum Mode { TEXT_ONLY, TOOL_CALLING, TOOL_RESULT }
    public LlmRequest { messages = List.copyOf(messages); tools = List.copyOf(tools); }
    public LlmRequest(List<LlmMessage> messages, int maxOutputTokens) { this(messages,maxOutputTokens,Mode.TEXT_ONLY,List.of(),null); }
    @Override public String toString() { return "LlmRequest[messages=REDACTED, maxOutputTokens=" + maxOutputTokens + "]"; }
}
