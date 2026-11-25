package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.ToolResult;
import com.pulsepass.agent.ToolStatus;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.context.SecurityContextHolder;

/** One bounded model/tool round. This service never runs on a ToolExecutor worker. */
public final class SingleRoundToolCallingService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(SingleRoundToolCallingService.class);
    private final LlmClient client; private final ToolRegistry registry; private final ToolExecutor executor;
    private final JdbcAccountDetails accounts; private final ObjectMapper json; private final LlmClientProperties properties;
    private final io.micrometer.core.instrument.MeterRegistry meters;
    public SingleRoundToolCallingService(LlmClient client, ToolRegistry registry, ToolExecutor executor,
            JdbcAccountDetails accounts, ObjectMapper json, LlmClientProperties properties) {
        this(client,registry,executor,accounts,json,properties,null);
    }
    public SingleRoundToolCallingService(LlmClient client, ToolRegistry registry, ToolExecutor executor,
            JdbcAccountDetails accounts, ObjectMapper json, LlmClientProperties properties, io.micrometer.core.instrument.MeterRegistry meters) {
        this.client=client;this.registry=registry;this.executor=executor;this.accounts=accounts;this.json=json;this.properties=properties;this.meters=meters;
    }
    public ToolCallingResult run(String question) {
        UUID id=UUID.randomUUID();long start=System.nanoTime();long budget=properties.requestTimeout().multipliedBy(2).plusSeconds(6).toNanos();
        var usage=new ArrayList<LlmUsage>();int modelCalls=0,toolCalls=0;String name=null,modelToolCallId=null;ToolResult tool=null;Map<String,Object> evidence=null;
        AccountPrincipal principal=principal();
        if(principal==null || !current(principal)) return result(id,"FORBIDDEN",null,0,0,null,null,null,null,usage,start,"FORBIDDEN");
        if(question==null || question.isBlank() || question.length()>4096) return result(id,"INVALID_ARGUMENT",null,0,0,null,null,null,null,usage,start,"INVALID_QUESTION");
        try {
            var messages=List.of(new LlmMessage(LlmRole.USER,question));
            var definitions=new ToolSchemaAdapter(registry).definitions();
            if(json.writeValueAsBytes(definitions).length>16384) return result(id,"INVALID_ARGUMENT",null,0,0,null,null,null,null,usage,start,"DEFINITIONS_TOO_LARGE");
            if(budget-(System.nanoTime()-start)<properties.requestTimeout().plusMillis(250).toNanos())
                return result(id,"TIMEOUT",null,0,0,null,null,null,null,usage,start,"BUDGET_EXPIRED");
            modelCalls++;var first=client.generate(new LlmRequest(messages,Math.min(512,properties.maxOutputTokens()),LlmRequest.Mode.TOOL_CALLING,definitions,null));
            usage.add(first.usage());
            if(first.status()!=LlmStatus.OK) return result(id,"MODEL_ERROR",null,modelCalls,0,null,null,null,null,usage,start,first.errorCode());
            if(first.toolCall()==null) {
                if(!"stop".equals(first.finishReason()) || first.content()==null || first.content().isBlank()) return result(id,"INVALID_RESPONSE",null,modelCalls,0,null,null,null,null,usage,start,"INVALID_RESPONSE");
                return result(id,"NO_TOOL_EVIDENCE",first.content(),modelCalls,0,null,null,null,null,usage,start,"UNVERIFIED_MODEL_TEXT");
            }
            if(!"tool_calls".equals(first.finishReason())) return result(id,"INVALID_RESPONSE",null,modelCalls,0,null,null,null,null,usage,start,"INVALID_RESPONSE");
            var intent=first.toolCall();
            var body=json.writeValueAsBytes(Map.of("choices",List.of(Map.of("finish_reason","tool_calls","message",Map.of("role","assistant","tool_calls",List.of(Map.of("id",intent.id(),"type","function","function",Map.of("name",intent.name(),"arguments",intent.arguments()))))))));
            var call=new ToolCallParser(json,registry).parseResponse(body);name=call.name();modelToolCallId=call.id();
            long available=budget-(System.nanoTime()-start);
            if(available < registry.find(name).definition().timeout().plus(properties.requestTimeout()).plusMillis(250).toNanos())
                return result(id,"TIMEOUT",null,modelCalls,0,name,modelToolCallId,null,null,usage,start,"BUDGET_EXPIRED");
            toolCalls++;tool=executor.execute(name,call.arguments(),id.toString());
            if(tool.status()==ToolStatus.FORBIDDEN) return result(id,"FORBIDDEN",null,modelCalls,toolCalls,name,modelToolCallId,tool,null,usage,start,"FORBIDDEN");
            evidence=new ModelEvidenceSanitizer().sanitize(tool);
            if(!current(principal)) return result(id,"FORBIDDEN",null,modelCalls,toolCalls,name,modelToolCallId,tool,null,usage,start,"FORBIDDEN");
            long remaining=budget-(System.nanoTime()-start);
            if(remaining<properties.requestTimeout().plusMillis(250).toNanos()) return result(id,"TIMEOUT",null,modelCalls,toolCalls,name,modelToolCallId,tool,evidence,usage,start,"BUDGET_EXPIRED");
            String safe=json.writeValueAsString(evidence);
            modelCalls++;var second=client.generate(new LlmRequest(messages,Math.min(512,properties.maxOutputTokens()),LlmRequest.Mode.TOOL_RESULT,List.of(),new TrustedToolContinuation(intent,safe)));
            usage.add(second.usage());
            if(second.status()!=LlmStatus.OK || second.toolCall()!=null || !"stop".equals(second.finishReason()) || second.content()==null || second.content().isBlank()) return result(id,"MODEL_ERROR",null,modelCalls,toolCalls,name,modelToolCallId,tool,evidence,usage,start,second.toolCall()!=null?"UNSUPPORTED_TOOL_CALL":second.errorCode()==null?"INVALID_RESPONSE":second.errorCode());
            return result(id,"OK",second.content(),modelCalls,toolCalls,name,modelToolCallId,tool,evidence,usage,start,null);
        } catch(Exception e) { return result(id,"INVALID_RESPONSE",null,modelCalls,toolCalls,name,modelToolCallId,tool,evidence,usage,start,"INVALID_CALL"); }
    }
    private AccountPrincipal principal() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AccountPrincipal p) || !p.isEnabled() || !"ADMIN".equals(p.role()))return null;
        return p;
    }
    private boolean current(AccountPrincipal p) { try { return accounts.stillCurrent(p); } catch(RuntimeException e) { return false; } }
    private ToolCallingResult result(UUID id,String status,String text,int models,int tools,String name,String modelToolCallId,ToolResult tool,Map<String,Object> evidence,List<LlmUsage> usage,long start,String error) {
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
        String safeName=name!=null && ToolRegistry.ALLOWED.contains(name)?name:"unknown";
        try {
            if(meters!=null) { meters.counter("pulsepass.agent.calling.requests","status",status,"tool",safeName).increment();
                meters.timer("pulsepass.agent.calling.duration","tool",safeName).record(elapsed,TimeUnit.MILLISECONDS); }
            LOG.info("event=single_round_complete request_id={} status={} model_calls={} tool_calls={} tool={} execution_id={} tool_status={} elapsed_ms={} error_code={}",
                    id,status,models,tools,safeName,tool==null?null:tool.executionId(),tool==null?null:tool.status(),elapsed,error);
        } catch(RuntimeException ignored) { }
        return new ToolCallingResult(id,status,text,models,tools,name,modelToolCallId,tool==null?null:tool.executionId(),tool==null?null:tool.status(),evidence,usage,elapsed,error,
                "Model-generated explanation; not independently verified or an authoritative diagnosis.");
    }
}
