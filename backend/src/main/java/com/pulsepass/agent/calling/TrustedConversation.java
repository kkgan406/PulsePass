package com.pulsepass.agent.calling;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Server-created immutable batches of paired assistant calls and tool results. */
public final class TrustedConversation {
    private final List<List<TrustedToolContinuation>> batches;
    private final List<TrustedToolContinuation> exchanges;
    TrustedConversation(List<TrustedToolContinuation> exchanges) {
        this(exchanges.stream().map(List::of).toList(), true);
    }
    static TrustedConversation fromBatches(List<List<TrustedToolContinuation>> batches) {
        return new TrustedConversation(batches,true);
    }
    private TrustedConversation(List<List<TrustedToolContinuation>> batches,boolean ignored) {
        var ids=new HashSet<String>();var flat=new ArrayList<TrustedToolContinuation>();var copied=new ArrayList<List<TrustedToolContinuation>>();
        for(var input:batches) {
            var batch=List.copyOf(input);
            if(batch.isEmpty() || batch.size()>2)throw new IllegalArgumentException("Invalid batch");
            for(var exchange:batch) {
                if(exchange==null || exchange.call()==null || exchange.call().id()==null || exchange.evidence()==null || !ids.add(exchange.call().id()))throw new IllegalArgumentException("Invalid conversation");
                if(!java.util.Objects.equals(batch.getFirst().call().assistantContent(),exchange.call().assistantContent()))throw new IllegalArgumentException("Invalid assistant message");
                flat.add(exchange);
            }
            copied.add(batch);
        }
        this.batches=List.copyOf(copied);this.exchanges=List.copyOf(flat);
    }
    public List<TrustedToolContinuation> exchanges(){return exchanges;}
    public List<List<TrustedToolContinuation>> batches(){return batches;}
    @Override public String toString(){return "TrustedConversation[REDACTED]";}
}
