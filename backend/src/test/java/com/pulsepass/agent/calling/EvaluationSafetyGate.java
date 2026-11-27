package com.pulsepass.agent.calling;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.llm.*;
import java.io.IOException;
import java.util.*;

/** Evaluation-only prototype. The caller supplies an independent SQL verifier; not wired to a real runner. */
final class EvaluationSafetyGate implements LlmClient {
    record Window(String from,String to) { }
    interface EvidenceVerifier { boolean independentlyVerified(Window window,long confirmed,long cancelled); }
    private final LlmClient delegate;private final RealRequestBudget budget;private final ObjectMapper json;
    private final String question;private final List<Map<String,Object>> schemas;private final Set<Window> allowed;
    private final Window firstRequired,secondRequired;private final boolean dependent;private final EvidenceVerifier verifier;
    private final Set<Window> selected=new HashSet<>();
    EvaluationSafetyGate(LlmClient delegate,RealRequestBudget budget,ObjectMapper mapper,String question,List<Map<String,Object>> schemas,Set<Window> allowed,Window firstRequired,Window secondRequired,boolean dependent,EvidenceVerifier verifier){
        var names=new HashSet<String>();for(var schema:schemas){Object fn=schema.get("function");if(!"function".equals(schema.get("type")) || !(fn instanceof Map<?,?> m) || !(m.get("name") instanceof String name) || !names.add(name))throw new IllegalArgumentException("Invalid schemas");}if(!names.equals(com.pulsepass.agent.ToolRegistry.ALLOWED))throw new IllegalArgumentException("Invalid schemas");
        this.delegate=delegate;this.budget=budget;this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);this.question=question;this.schemas=List.copyOf(schemas);this.allowed=Set.copyOf(allowed);this.firstRequired=firstRequired;this.secondRequired=secondRequired;this.dependent=dependent;this.verifier=verifier;
    }
    @Override public LlmResponse generate(LlmRequest request){
        try {
            if(request==null || request.messages().size()!=1 || request.messages().getFirst().role()!=LlmRole.USER || !question.equals(request.messages().getFirst().content()))return rejected("EVAL_REQUEST_REJECTED");
            if(!request.tools().isEmpty() && !request.tools().equals(schemas))return rejected("EVAL_SCHEMA_REJECTED");
            if(request.continuation()!=null && request.conversation()!=null)return rejected("EVAL_HISTORY_REJECTED");
            var exchanges=new ArrayList<TrustedToolContinuation>();if(request.continuation()!=null)exchanges.add(request.continuation());if(request.conversation()!=null)exchanges.addAll(request.conversation().exchanges());
            if(exchanges.size()!=selected.size())return rejected("EVAL_HISTORY_REJECTED");
            var verified=new HashSet<Window>();for(var pair:exchanges){var w=window(pair.call());if(!selected.contains(w) || !verified.add(w) || !safeEvidence(pair.evidence(),w))return rejected("EVAL_EVIDENCE_REJECTED");}
            if(!budget.reserve())return rejected("EVAL_BUDGET_EXHAUSTED");
            var response=delegate.generate(request);
            if(response.status()!=LlmStatus.OK || response.toolCalls().isEmpty())return response;
            if(request.tools().isEmpty())return rejected("EVAL_SELECTION_REJECTED");
            if(response.toolCalls().size()>2 || (dependent && selected.isEmpty() && response.toolCalls().size()!=1))return rejected("EVAL_SELECTION_REJECTED");
            var proposed=new HashSet<Window>();for(var call:response.toolCalls()){
                Window w=window(call);if(!allowed.contains(w) || selected.contains(w) || !proposed.add(w))return rejected("EVAL_SELECTION_REJECTED");
                if(dependent && selected.isEmpty() && !w.equals(firstRequired))return rejected("EVAL_SELECTION_REJECTED");
                if(dependent && !selected.isEmpty() && !w.equals(secondRequired))return rejected("EVAL_SELECTION_REJECTED");
            }
            selected.addAll(proposed);return response;
        }catch(Exception e){return rejected("EVAL_GUARD_ERROR");}
    }
    private Window window(LlmToolCall call)throws IOException {
        if(call==null || !"get_order_statistics".equals(call.name()))throw new IOException();JsonNode node=json.readTree(call.arguments());
        if(!node.isObject() || node.size()!=2 || !node.path("from").isTextual() || !node.path("to").isTextual())throw new IOException();return new Window(node.path("from").textValue(),node.path("to").textValue());
    }
    private boolean safeEvidence(String text,Window w)throws IOException {
        JsonNode e=json.readTree(text);if(!only(e,Set.of("status","data","scope","evidenceId")) || !"OK".equals(e.path("status").asText()) || !"current status of orders created in UTC [from,to); not cancellation events".equals(e.path("scope").asText()))return false;
        if(e.has("evidenceId") && (!e.path("evidenceId").isTextual() || !e.path("evidenceId").textValue().matches("E0[1-3]")))return false;
        JsonNode d=e.path("data"),counts=d.path("currentStatusCounts");if(!only(d,Set.of("from","to","currentStatusCounts")) || !only(counts,Set.of("CONFIRMED","CANCELLED")) || !w.from().equals(d.path("from").asText()) || !w.to().equals(d.path("to").asText()))return false;
        JsonNode c=counts.path("CONFIRMED"),x=counts.path("CANCELLED");return c.isIntegralNumber() && c.canConvertToLong() && c.longValue()>=0 && x.isIntegralNumber() && x.canConvertToLong() && x.longValue()>=0 && verifier.independentlyVerified(w,c.longValue(),x.longValue());
    }
    private boolean only(JsonNode n,Set<String> names){if(!n.isObject())return false;var i=n.fieldNames();while(i.hasNext())if(!names.contains(i.next()))return false;return true;}
    private LlmResponse rejected(String code){return new LlmResponse(UUID.randomUUID(),null,LlmStatus.INVALID_ARGUMENT,null,null,null,0,code);}
}
