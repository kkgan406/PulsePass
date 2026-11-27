package com.pulsepass.agent.calling;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class EvaluationGroundingTest {
 @Test void sameSyntheticClaimsBeforeAndAfterValidation(){
  var evidence=new AgentRunResult.Evidence(UUID.randomUUID(),"get_purchase_metrics",ToolStatus.PARTIAL,Instant.now(),"synthetic","process cumulative","{\"data\":{\"created\":1,\"replay\":null}}",List.of("synthetic"));
  String content="{\"summary\":\"Unverified synthetic explanation\",\"findings\":[{\"evidenceId\":\"E01\",\"field\":\"created\",\"operator\":\"EQ\",\"value\":1},{\"evidenceId\":\"E01\",\"field\":\"created\",\"operator\":\"EQ\",\"value\":9},{\"evidenceId\":\"E99\",\"field\":\"created\",\"operator\":\"EQ\",\"value\":1},{\"evidenceId\":\"E01\",\"field\":\"secret\",\"operator\":\"EQ\",\"value\":1},{\"evidenceId\":\"E01\",\"field\":\"replay\",\"operator\":\"EQ\",\"value\":0}],\"hypotheses\":[{\"description\":\"unverified root cause\",\"evidenceIds\":[\"E01\"],\"verified\":false}],\"recommendations\":[],\"limitations\":[]}";
  var result=new GroundedResponseValidator(new ObjectMapper()).validate(content,List.of(evidence));assertEquals(List.of("VERIFIED","VALUE_MISMATCH","UNKNOWN_EVIDENCE","INVALID_FIELD","MISSING_VALUE"),result.findings().stream().map(GroundedResponseValidator.Finding::status).toList());assertFalse(result.summaryVerified());assertFalse(result.hypotheses().getFirst().verified());
  System.out.println("P52_GROUNDING synthetic_claims=5 correct_retained=1 invalid_rejected=4 hypothesis_verified=false");
 }
}
