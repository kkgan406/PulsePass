package com.pulsepass.agent.llm;

import java.util.Objects;
public record LlmMessage(LlmRole role, String content) {
    public LlmMessage { Objects.requireNonNull(role); Objects.requireNonNull(content); }
    @Override public String toString() { return "LlmMessage[role=" + role + ", content=REDACTED]"; }
}
