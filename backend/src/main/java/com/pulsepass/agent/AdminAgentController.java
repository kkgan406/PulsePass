package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.calling.AgentOrchestrator;
import com.pulsepass.agent.calling.GroundedResponseValidator;
import com.pulsepass.agent.llm.LlmClientProperties;
import com.pulsepass.security.JdbcAccountDetails;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP boundary for the existing grounded agent; external egress is not enabled. */
@RestController
public final class AdminAgentController {
    private static final int REQUEST_LIMIT=8192, RESPONSE_LIMIT=65536;
    private final AgentOrchestrator agent;
    private final JdbcAccountDetails accounts;
    private final ObjectMapper json;
    private final boolean enabled;
    private final String mode, databaseUrl;
    private final LlmClientProperties llm;

    record QueryRequest(String question) { }
    record EvidenceDto(String evidenceId,String tool,ToolStatus status,java.time.Instant observedAt,com.fasterxml.jackson.databind.JsonNode observation) { }
    record UsageDto(Long inputTokens,Long outputTokens,Long totalTokens,boolean complete) { }
    record QueryResponse(java.util.UUID runId,String status,String stopReason,String groundingStatus,String generatedSummary,
                         boolean summaryVerified,List<GroundedResponseValidator.Finding> verifiedFindings,Long rejectedFindingCount,
                         List<GroundedResponseValidator.Hypothesis> hypotheses,List<GroundedResponseValidator.Recommendation> recommendations,
                         List<EvidenceDto> evidence,int modelCalls,int toolCalls,UsageDto usage,long elapsedMillis,List<String> limitations,String errorCode) { }
    public AdminAgentController(AgentOrchestrator agent,JdbcAccountDetails accounts,ObjectMapper mapper,
            LlmClientProperties llm,@Value("${pulsepass.agent.api.enabled:false}") boolean enabled,
            @Value("${pulsepass.agent.api.mode:DISABLED}") String mode,
            @Value("${spring.datasource.url:}") String databaseUrl) {
        this.agent=agent;this.accounts=accounts;this.llm=llm;this.enabled=enabled;this.mode=mode;this.databaseUrl=databaseUrl;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }
    private boolean localAllowed() {
        try {
            URI uri=URI.create(llm.baseUrl());
            return enabled && "LOCAL_DEMO".equals(mode) && llm.enabled()
                    && "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                    && "jdbc:mysql://127.0.0.1:3308/pulsepass_test".equals(databaseUrl)
                    && java.net.ProxySelector.getDefault()!=null
                    && java.net.ProxySelector.getDefault().select(uri).equals(List.of(java.net.Proxy.NO_PROXY));
        } catch(RuntimeException e) { return false; }
    }
    @PostMapping(value="/api/admin/agent/query",consumes=MediaType.APPLICATION_JSON_VALUE,produces=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> query(HttpServletRequest request)throws IOException {
        if(!AgentToolConfiguration.authorized(accounts))return response(403,Map.of("errorCode","FORBIDDEN"));
        if(!localAllowed())return response(503,Map.of("errorCode","AGENT_API_DISABLED"));
        byte[] body=request.getInputStream().readNBytes(REQUEST_LIMIT+1);
        if(body.length>REQUEST_LIMIT)return response(413,Map.of("errorCode","REQUEST_TOO_LARGE"));
        final QueryRequest query;
        try {
            var node=json.readTree(body);
            if(node==null || !node.isObject() || node.size()!=1 || !node.path("question").isTextual())throw new IllegalArgumentException();
            query=new QueryRequest(node.path("question").textValue());
            if(query==null || query.question()==null || query.question().isBlank() || query.question().length()>2000
                    || query.question().getBytes(StandardCharsets.UTF_8).length>8000)throw new IllegalArgumentException();
        } catch(IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
            return response(400,Map.of("errorCode","INVALID_ARGUMENT"));
        }
        var result=agent.runGrounded(query.question());
        if(!AgentToolConfiguration.authorized(accounts) || "FORBIDDEN".equals(result.run().stopReason()))return response(403,Map.of("errorCode","FORBIDDEN"));
        if("BUSY".equals(result.run().stopReason()))return response(429,Map.of("errorCode","BUSY"));
        return response(200,map(result));
    }
    private QueryResponse map(AgentOrchestrator.GroundedRun grounded)throws IOException {
        var run=grounded.run();var validation=grounded.grounding();
        List<GroundedResponseValidator.Finding> findings=validation==null?List.of():validation.findings();
        var verified=findings.stream().filter(f->"VERIFIED".equals(f.status())).toList();
        var evidence=new ArrayList<EvidenceDto>();
        for(var item:grounded.evidence()) {
            var e=item.evidence();evidence.add(new EvidenceDto(item.evidenceId(),e.tool(),e.status(),e.observedAt(),json.readTree(e.safeJson())));
        }
        return new QueryResponse(run.runId(),run.status(),run.stopReason(),validation==null?null:validation.status(),validation==null?null:validation.summary(),false,
                verified,validation==null?null:(long)findings.size()-verified.size(),validation==null?List.of():validation.hypotheses(),validation==null?List.of():validation.recommendations(),
                List.copyOf(evidence),run.modelCalls(),run.toolCalls(),new UsageDto(grounded.inputTokens(),grounded.outputTokens(),grounded.totalTokens(),grounded.usageComplete()),run.elapsedMillis(),run.limitations(),run.errorCode());
    }
    private ResponseEntity<byte[]> response(int status,Object value)throws IOException {
        byte[] bytes=json.writeValueAsBytes(value);
        if(value instanceof QueryResponse && llm.apiKey()!=null && !llm.apiKey().isEmpty()) {
            String encoded=json.writeValueAsString(llm.apiKey());String secret=encoded.substring(1,encoded.length()-1);
            if(new String(bytes,StandardCharsets.UTF_8).contains(secret)){status=500;bytes=json.writeValueAsBytes(Map.of("errorCode","RESPONSE_REJECTED"));}
        }
        if(bytes.length>RESPONSE_LIMIT){status=500;bytes=json.writeValueAsBytes(Map.of("errorCode","RESPONSE_TOO_LARGE"));}
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(bytes);
    }
}
