package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.*;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;

/** Fixed-budget sequential orchestration over the existing authorized read-only executor. */
public final class AgentOrchestrator {
    public record Budget(int maxModelCalls,int maxToolCalls,Duration totalTimeout,int maxConcurrentRuns) {
        public Budget {
            if(maxModelCalls<1 || maxModelCalls>4 || maxToolCalls<0 || maxToolCalls>3 || totalTimeout==null
                    || totalTimeout.isNegative() || totalTimeout.isZero() || totalTimeout.compareTo(Duration.ofSeconds(120))>0
                    || maxConcurrentRuns<1 || maxConcurrentRuns>2)throw new IllegalArgumentException("Invalid budget");
        }
        public static Budget defaults(){return new Budget(4,3,Duration.ofSeconds(90),2);}
    }
    private static final Logger LOG=LoggerFactory.getLogger(AgentOrchestrator.class);
    private final LlmClient client;private final ToolRegistry registry;private final ToolExecutor executor;
    private final JdbcAccountDetails accounts;private final ObjectMapper json;private final LlmClientProperties llm;
    private final Budget budget;private final Semaphore permits;private final MeterRegistry meters;
    public AgentOrchestrator(LlmClient client,ToolRegistry registry,ToolExecutor executor,JdbcAccountDetails accounts,ObjectMapper json,LlmClientProperties llm,Budget budget,MeterRegistry meters) {
        this.client=client;this.registry=registry;this.executor=executor;this.accounts=accounts;this.json=json;this.llm=llm;this.budget=budget;this.meters=meters;this.permits=new Semaphore(budget.maxConcurrentRuns());
    }
    public record NumberedEvidence(String evidenceId,AgentRunResult.Evidence evidence) { }
    public record GroundedRun(AgentRunResult run,List<NumberedEvidence> evidence,GroundedResponseValidator.Result grounding,Long inputTokens,Long outputTokens,Long totalTokens,boolean usageComplete) {
        public GroundedRun { evidence=List.copyOf(evidence); }
        @Override public String toString(){return "GroundedRun[content=REDACTED]";}
    }
    public AgentRunResult run(String question) {return runInternal(question,false,null);}
    public GroundedRun runGrounded(String question) {
        var tracker=new TokenBudgetTracker(8192);var principal=principal();var result=runInternal(question,true,tracker);
        var verified=result.finalText()==null?null:new GroundedResponseValidator(json).validate(result.finalText(),result.evidence());
        if(principal!=null && !current(principal)) result=new AgentRunResult(result.runId(),"FORBIDDEN","FORBIDDEN",null,result.modelCalls(),result.toolCalls(),List.of(),result.modelUsage(),result.elapsedMillis(),"FORBIDDEN",result.limitations());
        if("FORBIDDEN".equals(result.stopReason()))verified=null;
        var numbered=new ArrayList<NumberedEvidence>();for(int i=0;i<result.evidence().size();i++)numbered.add(new NumberedEvidence(String.format(java.util.Locale.ROOT,"E%02d",i+1),result.evidence().get(i)));
        return new GroundedRun(result,numbered,verified,tracker.knownInput(),tracker.knownOutput(),tracker.knownTotal(),tracker.complete());
    }
    private AgentRunResult runInternal(String question,boolean grounded,TokenBudgetTracker tracker) {
        var run=new Run();var principal=principal();
        if(principal==null || !current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
        if(question==null || question.isBlank() || question.length()>4096)return finish(run,principal,"INVALID_ARGUMENT",null,"INVALID_QUESTION",true);
        if(!permits.tryAcquire())return finish(run,principal,"BUSY",null,"BUSY",true);
        try { return execute(run,principal,question,grounded,tracker); }
        finally { permits.release(); }
    }
    private AgentRunResult execute(Run run,AccountPrincipal principal,String question,boolean grounded,TokenBudgetTracker tracker) {
        boolean requestFinal=false;
        try {
            var messages=List.of(new LlmMessage(LlmRole.USER,question));var tools=new ToolSchemaAdapter(registry).definitions();
            if(json.writeValueAsBytes(tools).length>16384)return finish(run,principal,"LIMIT",null,"SCHEMA_TOO_LARGE",true);
            while(true) {
                if(!current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
                if(run.models>=budget.maxModelCalls())return finish(run,principal,"MODEL_BUDGET",null,"MODEL_BUDGET",true);
                if(remaining(run)<llm.requestTimeout().plusMillis(250).toNanos())return finish(run,principal,"TIME_BUDGET",null,"TIME_BUDGET",true);
                if(grounded && 1+run.history.stream().mapToInt(batch->1+batch.size()).sum()>llm.maxMessages())return finish(run,principal,"CONTEXT_BUDGET_EXHAUSTED",null,"CONTEXT_BUDGET_EXHAUSTED",true);
                boolean finalOnly=run.tools>=budget.maxToolCalls() || (grounded && requestFinal);
                int limit=Math.min(512,llm.maxOutputTokens());
                if(grounded) {
                    int finalMax=Math.min(1024,llm.maxOutputTokens());
                    if(!finalOnly && tracker.outputLimit(false,Math.min(256,llm.maxOutputTokens()),finalMax)==0)finalOnly=true;
                    limit=tracker.outputLimit(finalOnly,finalOnly?finalMax:Math.min(256,llm.maxOutputTokens()),finalMax);
                    if(limit<=0)return finish(run,principal,"TOKEN_BUDGET_EXHAUSTED",null,"TOKEN_BUDGET_EXHAUSTED",true);
                }
                LlmRequest request;
                if(grounded)request=new LlmRequest(messages,limit,finalOnly?LlmRequest.Mode.GROUNDED_FINAL:LlmRequest.Mode.GROUNDED_SELECT,finalOnly?List.of():tools,null,run.history.isEmpty()?null:TrustedConversation.fromBatches(run.history));
                else if(run.history.isEmpty() && !finalOnly)request=new LlmRequest(messages,limit,LlmRequest.Mode.AGENT_BATCH,tools,null);
                else if(run.history.isEmpty())request=new LlmRequest(messages,limit);
                else request=new LlmRequest(messages,limit,finalOnly?LlmRequest.Mode.MULTI_FINAL:LlmRequest.Mode.AGENT_BATCH,finalOnly?List.of():tools,null,TrustedConversation.fromBatches(run.history));
                run.models++;var response=client.generate(request);run.usage.add(response.usage());if(grounded)tracker.record(response.usage());
                if(!current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
                if(response.status()!=LlmStatus.OK) {
                    if(grounded && "REQUEST_TOO_LARGE".equals(response.errorCode()))return finish(run,principal,"CONTEXT_BUDGET_EXHAUSTED",null,"CONTEXT_BUDGET_EXHAUSTED",true);
                    if(finalOnly && response.status()==LlmStatus.UNSUPPORTED_RESPONSE && "UNSUPPORTED_TOOL_CALL".equals(response.errorCode()))return finish(run,principal,"TOOL_BUDGET",null,"TOOL_BUDGET",true);
                    return finish(run,principal,"MODEL_ERROR",null,response.errorCode(),true);
                }
                if(grounded && !tracker.complete() && !(finalOnly && response.toolCall()==null))return finish(run,principal,"TOKEN_BUDGET_EXHAUSTED",null,"USAGE_UNAVAILABLE",true);
                if(response.toolCall()==null) {
                    if(grounded && !finalOnly){requestFinal=true;continue;}
                    if(!"stop".equals(response.finishReason()) || response.content()==null || response.content().isBlank())return finish(run,principal,"MODEL_ERROR",null,"INVALID_RESPONSE",true);
                    String stop=run.evidence.isEmpty()?"NO_TOOL_EVIDENCE":run.evidence.stream().allMatch(e->e.status()==ToolStatus.OK)?"COMPLETE":"PARTIAL_EVIDENCE";
                    return finish(run,principal,stop,response.content(),null,true);
                }
                if(finalOnly)return finish(run,principal,"TOOL_BUDGET",null,"TOOL_BUDGET",true);
                if(!"tool_calls".equals(response.finishReason()))return finish(run,principal,"INVALID_CALL",null,"INVALID_RESPONSE",true);
                if(run.models>=budget.maxModelCalls())return finish(run,principal,"MODEL_BUDGET",null,"MODEL_BUDGET",true);
                var intents=response.toolCalls();
                if(intents.isEmpty() || intents.size()>2)return finish(run,principal,"INVALID_CALL",null,"INVALID_BATCH",true);
                if(intents.size()>budget.maxToolCalls()-run.tools)return finish(run,principal,"TOOL_BUDGET",null,"TOOL_BUDGET",true);
                var ids=new HashSet<>(run.callIds);var fingerprints=new HashSet<>(run.fingerprints);var calls=new ArrayList<ToolCallParser.Call>();
                for(var intent:intents) {
                    if(intent==null || !Objects.equals(intents.getFirst().assistantContent(),intent.assistantContent()))return finish(run,principal,"INVALID_CALL",null,"INVALID_BATCH",true);
                    var body=json.writeValueAsBytes(Map.of("choices",List.of(Map.of("finish_reason","tool_calls","message",Map.of("role","assistant","tool_calls",List.of(Map.of("id",intent.id(),"type","function","function",Map.of("name",intent.name(),"arguments",intent.arguments()))))))));
                    var call=new ToolCallParser(json,registry).parseResponse(body);
                    if(!ids.add(call.id()))return finish(run,principal,"DUPLICATE_ID",null,"DUPLICATE_ID",true);
                    Object parsed=registry.find(call.name()).parseArguments(call.arguments());
                    String fingerprint;
                    if(parsed==null)fingerprint=call.name()+"|empty";
                    else if(parsed instanceof ToolArgumentValidator.Window window)fingerprint=call.name()+"|"+window.from()+"|"+window.to();
                    else return finish(run,principal,"INVALID_CALL",null,"UNSUPPORTED_ARGUMENTS",true);
                    if(!fingerprints.add(fingerprint))return finish(run,principal,"DUPLICATE_CALL",null,"DUPLICATE_CALL",true);
                    calls.add(call);
                }
                if(!current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
                run.callIds.addAll(ids);run.fingerprints.addAll(fingerprints);
                var batch=new ArrayList<TrustedToolContinuation>();
                for(int i=0;i<calls.size();i++) {
                    var call=calls.get(i);var intent=intents.get(i);
                    if(!current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
                    if(run.tools>=budget.maxToolCalls())return finish(run,principal,"TOOL_BUDGET",null,"TOOL_BUDGET",true);
                    if(remaining(run)<registry.find(call.name()).definition().timeout().toNanos())return finish(run,principal,"TIME_BUDGET",null,"TIME_BUDGET",true);
                    run.tools++;ToolResult result=executor.execute(call.name(),call.arguments(),run.id.toString());
                    if(result.status()==ToolStatus.FORBIDDEN || !current(principal))return finish(run,null,"FORBIDDEN",null,"FORBIDDEN",false);
                    var safe=new ModelEvidenceSanitizer().sanitize(result);String safeJson=json.writeValueAsString(safe);
                    if(safeJson.getBytes(StandardCharsets.UTF_8).length>8192)return finish(run,principal,"LIMIT",null,"EVIDENCE_TOO_LARGE",true);
                    run.evidence.add(new AgentRunResult.Evidence(result.executionId(),call.name(),result.status(),result.observedAt(),"registered_readonly_tool",String.valueOf(safe.getOrDefault("scope","unavailable")),safeJson,List.of("Sanitized observation; not a cross-tool atomic snapshot.")));
                    String modelEvidence=safeJson;
                    if(grounded) { var tagged=new LinkedHashMap<String,Object>(safe);tagged.put("evidenceId",String.format(java.util.Locale.ROOT,"E%02d",run.evidence.size()));modelEvidence=json.writeValueAsString(tagged);if(modelEvidence.getBytes(StandardCharsets.UTF_8).length>8192)return finish(run,principal,"LIMIT",null,"EVIDENCE_TOO_LARGE",true); }
                    batch.add(new TrustedToolContinuation(intent,modelEvidence));
                    if(result.status()==ToolStatus.BUSY || result.status()==ToolStatus.TIMEOUT || result.status()==ToolStatus.ERROR)return finish(run,principal,"TOOL_ERROR",null,result.status().name(),true);
                }
                run.history.add(List.copyOf(batch));
            }
        } catch(IllegalArgumentException e){return finish(run,principal,"INVALID_CALL",null,"INVALID_CALL",true);}
        catch(Exception e){return finish(run,principal,"ERROR",null,"EXECUTION_ERROR",true);}
    }
    private AccountPrincipal principal(){var auth=SecurityContextHolder.getContext().getAuthentication();return auth!=null && auth.isAuthenticated() && auth.getPrincipal() instanceof AccountPrincipal p && p.isEnabled() && "ADMIN".equals(p.role())?p:null;}
    private boolean current(AccountPrincipal p){try{var active=principal();return active!=null && active.userId()==p.userId() && active.version()==p.version() && accounts.stillCurrent(p);}catch(RuntimeException e){return false;}}
    private long remaining(Run run){return budget.totalTimeout().toNanos()-(System.nanoTime()-run.start);}
    private AgentRunResult finish(Run run,AccountPrincipal principal,String stop,String text,String error,boolean check) {
        if(check && (principal==null || !current(principal))){stop="FORBIDDEN";text=null;error="FORBIDDEN";run.evidence.clear();}
        if("FORBIDDEN".equals(stop)){text=null;run.evidence.clear();}
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-run.start);
        String status=switch(stop){case "COMPLETE"->"OK";case "PARTIAL_EVIDENCE"->"PARTIAL";case "NO_TOOL_EVIDENCE"->"NO_TOOL_EVIDENCE";case "FORBIDDEN"->"FORBIDDEN";default->"STOPPED";};
        try{if(meters!=null){meters.counter("pulsepass.agent.runs","status",status,"stop_reason",stop).increment();meters.timer("pulsepass.agent.run.duration","status",status).record(elapsed,TimeUnit.MILLISECONDS);}LOG.info("event=agent_run run_id={} status={} stop_reason={} model_calls={} tool_calls={} usage={} elapsed_ms={} error_code={}",run.id,status,stop,run.models,run.tools,run.usage,elapsed,error);}catch(RuntimeException ignored){}
        return new AgentRunResult(run.id,status,stop,text,run.models,run.tools,run.evidence,run.usage,elapsed,error,List.of("Model-generated text is not independently verified.","Evidence is not an atomic cross-tool snapshot.","Authentication and external dependencies do not have a strict end-to-end SLA."));
    }
    private static final class Run {final UUID id=UUID.randomUUID();final long start=System.nanoTime();int models,tools;final List<List<TrustedToolContinuation>> history=new ArrayList<>();final List<AgentRunResult.Evidence> evidence=new ArrayList<>();final List<LlmUsage> usage=new ArrayList<>();final Set<String> callIds=new HashSet<>(),fingerprints=new HashSet<>();}
}
