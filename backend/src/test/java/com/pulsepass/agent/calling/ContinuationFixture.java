package com.pulsepass.agent.calling;

import com.pulsepass.agent.llm.LlmToolCall;

/** Test-only protocol fixture; production callers cannot construct a continuation. */
public final class ContinuationFixture {
    public static TrustedToolContinuation create(LlmToolCall call, String evidence) { return new TrustedToolContinuation(call, evidence); }
}
