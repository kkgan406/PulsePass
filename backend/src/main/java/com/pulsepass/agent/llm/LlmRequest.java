package com.pulsepass.agent.llm;
import java.util.List;
import java.util.Map;
public record LlmRequest(List<LlmMessage> messages, int maxOutputTokens, Mode mode,
                         List<Map<String,Object>> tools, com.pulsepass.agent.calling.TrustedToolContinuation continuation,
                         com.pulsepass.agent.calling.TrustedConversation conversation) {
    public enum Mode { TEXT_ONLY, TOOL_CALLING, TOOL_RESULT, MULTI_ROUND, MULTI_FINAL, AGENT_BATCH, GROUNDED_SELECT, GROUNDED_FINAL }
    public LlmRequest { messages = List.copyOf(messages); tools = List.copyOf(tools); }
    public LlmRequest(List<LlmMessage> messages, int maxOutputTokens) { this(messages,maxOutputTokens,Mode.TEXT_ONLY,List.of(),null,null); }
    public LlmRequest(List<LlmMessage> messages, int maxOutputTokens, Mode mode, List<Map<String,Object>> tools, com.pulsepass.agent.calling.TrustedToolContinuation continuation) { this(messages,maxOutputTokens,mode,tools,continuation,null); }
    @Override public String toString() { return "LlmRequest[messages=REDACTED, maxOutputTokens=" + maxOutputTokens + "]"; }
}
