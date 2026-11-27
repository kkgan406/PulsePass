package com.pulsepass.agent.calling;
import com.pulsepass.agent.llm.LlmUsage;
/** Actual provider usage only. Missing/invalid/overflow usage stops future requests. */
final class TokenBudgetTracker {
    private final long budget;private long input,output,total;private boolean complete=true,seenInput,seenOutput,seenTotal,overflowInput,overflowOutput,overflowTotal;
    TokenBudgetTracker(long budget){if(budget<=0)throw new IllegalArgumentException();this.budget=budget;}
    void record(LlmUsage u){
        if(u==null){complete=false;return;}
        if(u.inputTokens()!=null && u.outputTokens()!=null && u.totalTokens()!=null && u.inputTokens()>=0 && u.outputTokens()>=0 && u.totalTokens()>=0) {
            try { if(Math.addExact(u.inputTokens(),u.outputTokens())!=u.totalTokens())complete=false; } catch(ArithmeticException e){complete=false;}
        }
        if(u.inputTokens()==null || u.inputTokens()<0)complete=false;else {seenInput=true;try{input=Math.addExact(input,u.inputTokens());}catch(ArithmeticException e){complete=false;overflowInput=true;}}
        if(u.outputTokens()==null || u.outputTokens()<0)complete=false;else {seenOutput=true;try{output=Math.addExact(output,u.outputTokens());}catch(ArithmeticException e){complete=false;overflowOutput=true;}}
        if(u.totalTokens()==null || u.totalTokens()<0)complete=false;else {seenTotal=true;try{total=Math.addExact(total,u.totalTokens());}catch(ArithmeticException e){complete=false;overflowTotal=true;}}
    }
    int outputLimit(boolean finalCall,int max,int reserve){if(!complete || total>=budget)return 0;long remaining=budget-total-(finalCall?0:reserve);return remaining<=0?0:(int)Math.min(max,remaining);}
    boolean complete(){return complete;}long total(){return total;}
    Long knownInput(){return seenInput&&!overflowInput?input:null;}Long knownOutput(){return seenOutput&&!overflowOutput?output:null;}Long knownTotal(){return seenTotal&&!overflowTotal?total:null;}
}
