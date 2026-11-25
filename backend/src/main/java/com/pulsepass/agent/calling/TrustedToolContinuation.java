package com.pulsepass.agent.calling;

import com.pulsepass.agent.llm.LlmToolCall;

/** Constructible only by the calling package after validation and sanitization. */
public final class TrustedToolContinuation {
    private final LlmToolCall call;
    private final String evidence;
    TrustedToolContinuation(LlmToolCall call, String evidence) { this.call=call;this.evidence=evidence; }
    public LlmToolCall call() { return call; }
    public String evidence() { return evidence; }
    @Override public String toString() { return "TrustedToolContinuation[REDACTED]"; }
}
