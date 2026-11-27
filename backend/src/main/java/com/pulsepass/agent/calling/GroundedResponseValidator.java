package com.pulsepass.agent.calling;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validates a deliberately small language against sanitized, current-run observations only. */
public final class GroundedResponseValidator {
    public record Finding(String evidenceId,String field,String operator,String status,String actualValue,String renderedFact) { }
    public record Hypothesis(String description,List<String> evidenceIds,boolean verified) { public Hypothesis { evidenceIds=List.copyOf(evidenceIds); } }
    public record Recommendation(String description,List<String> evidenceIds,boolean executable) { public Recommendation { evidenceIds=List.copyOf(evidenceIds); } }
    public record Result(String status,String summary,boolean summaryVerified,List<Finding> findings,List<Hypothesis> hypotheses,List<Recommendation> recommendations,List<String> limitations) {
        public Result { findings=List.copyOf(findings);hypotheses=List.copyOf(hypotheses);recommendations=List.copyOf(recommendations);limitations=List.copyOf(limitations); }
        @Override public String toString(){return "GroundedResult[status="+status+", content=REDACTED]";}
    }
    private static final Map<String,Set<String>> FIELDS=Map.of(
        "get_purchase_metrics",Set.of("created","replay","sold_out","active_order","key_conflict","unknown","recovered"),
        "get_database_pool_metrics",Set.of("active","idle","pending","max","total"),
        "get_order_statistics",Set.of("currentStatusCounts.CONFIRMED","currentStatusCounts.CANCELLED"),
        "get_system_health",Set.of("application","mysql"));
    private final ObjectMapper json;
    GroundedResponseValidator(ObjectMapper json){this.json=json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);}
    Result validate(String text,List<AgentRunResult.Evidence> evidence) {
        try {
            if(text==null || text.getBytes(StandardCharsets.UTF_8).length>16384 || evidence.size()>3)throw new IllegalArgumentException();
            var root=json.readTree(text);exact(root,Set.of("summary","findings","hypotheses","recommendations","limitations"));
            String summary=string(root.path("summary"),2048);var findings=new ArrayList<Finding>();
            var arr=array(root.path("findings"),20);for(var node:arr){
                exact(node,Set.of("evidenceId","field","operator","value"));String id=string(node.path("evidenceId"),8),field=string(node.path("field"),64),op=string(node.path("operator"),8);
                var value=node.path("value");if(!value.isNumber() && !value.isTextual())throw new IllegalArgumentException();if(value.isTextual())string(value,128);
                findings.add(check(id,field,op,value,evidence));
            }
            var hypotheses=new ArrayList<Hypothesis>();for(var item:array(root.path("hypotheses"),10)){
                exact(item,Set.of("description","evidenceIds","verified"));if(!item.path("verified").isBoolean() || item.path("verified").booleanValue())throw new IllegalArgumentException();
                hypotheses.add(new Hypothesis(string(item.path("description"),512),refs(item.path("evidenceIds"),evidence.size()),false));
            }
            var recommendations=new ArrayList<Recommendation>();for(var item:array(root.path("recommendations"),10)){
                exact(item,Set.of("description","evidenceIds"));recommendations.add(new Recommendation(string(item.path("description"),512),refs(item.path("evidenceIds"),evidence.size()),false));
            }
            var limits=new ArrayList<String>();for(var item:array(root.path("limitations"),10))limits.add(string(item,512));
            long verified=findings.stream().filter(f->f.status().equals("VERIFIED")).count();
            String status=findings.isEmpty()?"GROUNDING_VALIDATION_FAILED":verified==findings.size()?"COMPLETE_VERIFIED_FINDINGS":verified>0?"PARTIAL_VERIFIED_FINDINGS":"GROUNDING_VALIDATION_FAILED";
            return new Result(status,summary,false,findings,hypotheses,recommendations,limits);
        }catch(Exception e){return new Result("INVALID_STRUCTURED_RESPONSE",null,false,List.of(),List.of(),List.of(),List.of());}
    }
    private Finding check(String id,String field,String op,JsonNode expected,List<AgentRunResult.Evidence> evidence)throws Exception {
        int index=id.matches("E0[1-3]")?id.charAt(2)-'1':-1;
        if(index<0 || index>=evidence.size())return finding(id,field,op,"UNKNOWN_EVIDENCE",null);
        var e=evidence.get(index);if(!FIELDS.getOrDefault(e.tool(),Set.of()).contains(field))return finding(id,field,op,"INVALID_FIELD",null);
        if(!Set.of("EQ","GT","GTE","LT","LTE").contains(op))return finding(id,field,op,"UNSUPPORTED_OPERATOR",null);
        if(e.status()!=ToolStatus.OK && e.status()!=ToolStatus.PARTIAL)return finding(id,field,op,"INSUFFICIENT_EVIDENCE",null);
        var actual=json.readTree(e.safeJson()).path("data");for(String part:field.split("\\."))actual=actual.path(part);
        if(actual.isMissingNode() || actual.isNull())return finding(id,field,op,"MISSING_VALUE",null);
        int cmp;if(actual.isNumber() && expected.isNumber()) { BigDecimal left=actual.decimalValue(),right=expected.decimalValue();cmp=left.compareTo(right); }
        else if(actual.isTextual() && expected.isTextual() && op.equals("EQ"))cmp=actual.textValue().equals(expected.textValue())?0:1;
        else return finding(id,field,op,"TYPE_MISMATCH",null);
        boolean match=switch(op){case "EQ"->cmp==0;case "GT"->cmp>0;case "GTE"->cmp>=0;case "LT"->cmp<0;case "LTE"->cmp<=0;default->false;};
        return finding(id,field,op,match?"VERIFIED":"VALUE_MISMATCH",actual.asText());
    }
    private Finding finding(String id,String field,String op,String status,String actual){return new Finding(id,field,op,status,actual,"VERIFIED".equals(status)?id+" "+field+" = "+actual:null);}
    private List<String> refs(JsonNode node,int count){var result=new ArrayList<String>();for(var n:array(node,3)){String id=string(n,8);if(!id.matches("E0[1-3]") || id.charAt(2)-'1'>=count)throw new IllegalArgumentException();result.add(id);}return List.copyOf(result);}
    private JsonNode array(JsonNode n,int max){if(!n.isArray() || n.size()>max)throw new IllegalArgumentException();return n;}
    private String string(JsonNode n,int max){if(!n.isTextual() || n.textValue().isBlank() || n.textValue().length()>max)throw new IllegalArgumentException();return n.textValue();}
    private void exact(JsonNode n,Set<String> fields){if(!n.isObject() || n.size()!=fields.size())throw new IllegalArgumentException();var names=n.fieldNames();while(names.hasNext())if(!fields.contains(names.next()))throw new IllegalArgumentException();}
}
