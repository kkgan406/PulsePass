package com.pulsepass.agent.calling;
import com.pulsepass.agent.llm.LlmUsage;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TokenBudgetTrackerTest {
    @Test void knownUsageAccumulatesAndReservesFinal(){var t=new TokenBudgetTracker(100);assertEquals(20,t.outputLimit(false,20,30));t.record(new LlmUsage(30L,10L,40L));assertEquals(40,t.total());assertEquals(20,t.outputLimit(false,20,30));assertEquals(50,t.outputLimit(true,50,30));t.record(new LlmUsage(40L,21L,61L));assertEquals(0,t.outputLimit(true,50,30));}
    @Test void missingOrOverflowStopsFurtherCalls(){var t=new TokenBudgetTracker(100);t.record(new LlmUsage(1L,null,1L));assertFalse(t.complete());assertEquals(0,t.outputLimit(true,10,10));var u=new TokenBudgetTracker(Long.MAX_VALUE);u.record(new LlmUsage(Long.MAX_VALUE,0L,Long.MAX_VALUE));u.record(new LlmUsage(1L,1L,1L));assertFalse(u.complete());assertEquals(0,u.outputLimit(true,10,10));}
}

