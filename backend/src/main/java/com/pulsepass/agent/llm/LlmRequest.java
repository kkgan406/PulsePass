package com.pulsepass.agent.llm;

import java.util.List;
public record LlmRequest(List<LlmMessage> messages, int maxOutputTokens) {
    public LlmRequest { messages = List.copyOf(messages); }
    @Override public String toString() { return "LlmRequest[messages=REDACTED, maxOutputTokens=" + maxOutputTokens + "]"; }
}
