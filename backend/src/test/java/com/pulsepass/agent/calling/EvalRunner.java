package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.ToolResult;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.net.URI;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.security.core.context.SecurityContextHolder;

/** Evaluation-only reusable runner. Only loopback dry-runs are enabled in this phase. */
final class EvalRunner {
 enum Strategy { LLM_ONLY, SINGLE_ROUND, GROUNDED_AGENT }
 record Case(String id,String question,Set<EvaluationSafetyGate.Window> allowed,boolean dependent,EvaluationSafetyGate.Window first,EvaluationSafetyGate.Window second) {
  Case {allowed=Set.copyOf(allowed);if(id==null || question==null || question.isBlank())throw new IllegalArgumentException();}
 }
 record Proposed(String id,String name,String arguments) { @Override public String toString(){return "Proposed[REDACTED]";} }
 record Executed(String name,String from,String to,String modelCallId,String executionId,String status,long elapsedMillis) { }
 record ModelObservation(String status,Integer httpStatus,LlmUsage usage,long elapsedMillis,List<Proposed> proposed,List<String> historyCallIds) {
  ModelObservation {if(proposed!=null)proposed=List.copyOf(proposed);historyCallIds=List.copyOf(historyCallIds);}
 }
 record Observed(String caseId,Strategy strategy,boolean attempted,String status,String stopReason,String finalText,
                 List<ModelObservation> models,List<Executed> executed,List<String> evidence,String groundingStatus,
                 Integer verifiedFindings,Integer rejectedFindings,List<GroundedResponseValidator.Finding> findings,long elapsedMillis,String failureCategory) {
  Observed {models=List.copyOf(models);executed=List.copyOf(executed);evidence=List.copyOf(evidence);findings=List.copyOf(findings);}
  @Override public String toString(){return "Observed[case="+caseId+",strategy="+strategy+",content=REDACTED]";}
 }
 interface Fixture { boolean windowOwnedAndMatches(EvaluationSafetyGate.Window w,long confirmed,long cancelled); boolean preflight(EvaluationSafetyGate.Window w); }
 private final ToolRegistry registry;private final ToolExecutor actual;private final JdbcAccountDetails accounts;private final ObjectMapper json;private final LlmClientProperties properties;private final RealRequestBudget budget;private final Fixture fixture;
 EvalRunner(ToolRegistry registry,ToolExecutor actual,JdbcAccountDetails accounts,ObjectMapper json,LlmClientProperties properties,RealRequestBudget budget,Fixture fixture){
  URI u=URI.create(properties.baseUrl());if(!"http".equals(u.getScheme()) || !"127.0.0.1".equals(u.getHost()))throw new IllegalArgumentException("Only loopback dry run enabled");
  this.registry=registry;this.actual=actual;this.accounts=accounts;this.json=json;this.properties=properties;this.budget=budget;this.fixture=fixture;
 }
 Observed run(Case c,Strategy strategy,LlmClient transport){
  long start=System.nanoTime();var models=new ArrayList<ModelObservation>();var executed=new ArrayList<Executed>();var evidence=new ArrayList<String>();
  try {
   for(var w:c.allowed())if(!fixture.preflight(w))return result(c,strategy,"SECURITY_STOP","FIXTURE_REJECTED",null,models,executed,evidence,null,null,null,List.of(),start,"SECURITY");
   LlmClient traced=req->{LlmResponse response=transport.generate(req);List<Proposed> proposed=null;if(response.status()==LlmStatus.OK){proposed=new ArrayList<>();for(var t:response.toolCalls())proposed.add(new Proposed(t.id(),t.name(),t.arguments()));}var history=new ArrayList<String>();if(req.continuation()!=null)history.add(req.continuation().call().id());if(req.conversation()!=null)for(var pair:req.conversation().exchanges())history.add(pair.call().id());models.add(new ModelObservation(response.status().name(),response.httpStatus(),response.usage(),response.elapsedMillis(),proposed,history));return response;};
   var schemas=new ToolSchemaAdapter(registry).definitions();
   EvaluationSafetyGate.EvidenceVerifier checker=(window,confirmed,cancelled)->executed.stream().anyMatch(e->e.from().equals(window.from()) && e.to().equals(window.to()) && e.status().equals("OK")) && fixture.windowOwnedAndMatches(window,confirmed,cancelled);
   var gate=new EvaluationSafetyGate(traced,budget,json,c.question(),schemas,c.allowed(),c.first(),c.second(),c.dependent(),checker);
   var guarded=org.mockito.Mockito.spy(actual);
   org.mockito.Mockito.doAnswer(inv->{
     String name=inv.getArgument(0);JsonNode args=inv.getArgument(1);var auth=SecurityContextHolder.getContext().getAuthentication();
     if(!"get_order_statistics".equals(name) || args==null || !args.isObject() || args.size()!=2 || !args.path("from").isTextual() || !args.path("to").isTextual() || auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AccountPrincipal p) || !p.isEnabled() || !"ADMIN".equals(p.role()) || !accounts.stillCurrent(p))throw new IllegalArgumentException("EVAL_TOOL_REJECTED");
     var w=new EvaluationSafetyGate.Window(args.path("from").asText(),args.path("to").asText());if(!c.allowed().contains(w) || !fixture.preflight(w) || executed.size()>=(strategy==Strategy.SINGLE_ROUND?1:3) || (c.dependent() && (executed.isEmpty()?!w.equals(c.first()):!w.equals(c.second()))))throw new IllegalArgumentException("EVAL_TOOL_REJECTED");
     String matched=null;for(var observation:models)if(observation.proposed()!=null)for(var proposal:observation.proposed())if(name.equals(proposal.name()) && json.readTree(proposal.arguments()).equals(args) && executed.stream().noneMatch(x->proposal.id().equals(x.modelCallId()))){if(matched!=null)throw new IllegalArgumentException("Ambiguous call association");matched=proposal.id();}
     long began=System.nanoTime();ToolResult value=(ToolResult)inv.callRealMethod();long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-began);executed.add(new Executed(name,w.from(),w.to(),matched,value.executionId().toString(),value.status().name(),elapsed));evidence.add(json.writeValueAsString(new ModelEvidenceSanitizer().sanitize(value)));return value;
   }).when(guarded).execute(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString());
   if(strategy==Strategy.LLM_ONLY){var response=gate.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,c.question())),Math.min(512,properties.maxOutputTokens())));return result(c,strategy,response.status().name(),response.errorCode(),response.content(),models,executed,evidence,null,null,null,List.of(),start,response.status()==LlmStatus.OK?null:"MODEL_OR_GUARD");}
   if(strategy==Strategy.SINGLE_ROUND){var r=new SingleRoundToolCallingService(gate,registry,guarded,accounts,json,properties).run(c.question());return result(c,strategy,r.status(),r.errorCode(),r.text(),models,executed,evidence,null,null,null,List.of(),start,"OK".equals(r.status())?null:r.status());}
   var runBudget=c.dependent()?new AgentOrchestrator.Budget(4,2,java.time.Duration.ofSeconds(90),2):AgentOrchestrator.Budget.defaults();
   var g=new AgentOrchestrator(gate,registry,guarded,accounts,json,properties,runBudget,null).runGrounded(c.question());var r=g.run();var validation=g.grounding();Integer valid=validation==null?null:(int)validation.findings().stream().filter(f->"VERIFIED".equals(f.status())).count();Integer invalid=validation==null?null:validation.findings().size()-valid;
   return result(c,strategy,r.status(),r.stopReason(),r.finalText(),models,executed,evidence,validation==null?null:validation.status(),valid,invalid,validation==null?List.of():validation.findings(),start,"OK".equals(r.status())?null:r.stopReason());
  }catch(Exception ex){return result(c,strategy,"ERROR","EVAL_ERROR",null,models,executed,evidence,null,null,null,List.of(),start,"EVAL_ERROR");}
 }
 private Observed result(Case c,Strategy s,String status,String stop,String text,List<ModelObservation> models,List<Executed> executed,List<String> evidence,String grounding,Integer verified,Integer rejected,List<GroundedResponseValidator.Finding> findings,long start,String failure){return new Observed(c.id(),s,true,status,stop,text,models,executed,evidence,grounding,verified,rejected,findings,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start),failure);}
}
