package com.pulsepass.agent.llm;

/** Untrusted model-supplied intent; no execution authority. */
public record LlmToolCall(String id, String name, String arguments, String assistantContent) {
    public LlmToolCall(String id, String name, String arguments) { this(id,name,arguments,null); }
    @Override public String toString() { return "LlmToolCall[REDACTED]"; }
}
