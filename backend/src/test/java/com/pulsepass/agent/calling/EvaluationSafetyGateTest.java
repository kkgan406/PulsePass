package com.pulsepass.agent.calling;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.llm.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class EvaluationSafetyGateTest {
 @TempDir Path dir;
 private final ObjectMapper json=new ObjectMapper();
 private final EvaluationSafetyGate.Window a=new EvaluationSafetyGate.Window("2040-01-01T12:00:00Z","2040-01-01T13:00:00Z"),b=new EvaluationSafetyGate.Window("2040-01-01T14:00:00Z","2040-01-01T15:00:00Z");
 private LlmToolCall call(String id,EvaluationSafetyGate.Window w){return new LlmToolCall(id,"get_order_statistics","{\"from\":\""+w.from()+"\",\"to\":\""+w.to()+"\"}");}
 private LlmResponse response(LlmToolCall...calls){return new LlmResponse(UUID.randomUUID(),"stub",LlmStatus.OK,null,"tool_calls",new LlmUsage(1L,1L,2L),1,null,200,calls[0],List.of(calls));}
 private LlmRequest request(List<Map<String,Object>> schemas){return new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.AGENT_BATCH,schemas,null);}
 @Test void dependentBatchAndUnexpectedToolsAreRejectedBeforeExecutor()throws Exception {
  var schemas=com.pulsepass.agent.ToolRegistry.ALLOWED.stream().sorted().map(n->Map.<String,Object>of("type","function","function",Map.of("name",n))).toList();var hits=new AtomicInteger();LlmClient client=q->{hits.incrementAndGet();return response(call("a",a),call("b",b));};var gate=new EvaluationSafetyGate(client,new RealRequestBudget(dir.resolve("budget")),json,"synthetic",schemas,Set.of(a,b),a,b,true,(w,c,x)->true);
  assertEquals("EVAL_SELECTION_REJECTED",gate.generate(request(schemas)).errorCode());assertEquals(1,hits.get());
  var other=new EvaluationSafetyGate(q->response(new LlmToolCall("x","get_system_health","{}")),new RealRequestBudget(dir.resolve("other")),json,"synthetic",schemas,Set.of(a,b),a,b,true,(w,c,x)->true);assertEquals(LlmStatus.INVALID_ARGUMENT,other.generate(request(schemas)).status());
 }
 @Test void evidenceMustPassAllowlistAndIndependentVerifierBeforeNextRequest()throws Exception {
  var schemas=com.pulsepass.agent.ToolRegistry.ALLOWED.stream().sorted().map(n->Map.<String,Object>of("type","function","function",Map.of("name",n))).toList();var hits=new AtomicInteger();LlmClient client=q->hits.incrementAndGet()==1?response(call("a",a)):response(call("b",b));var path=dir.resolve("budget");var gate=new EvaluationSafetyGate(client,new RealRequestBudget(path),json,"synthetic",schemas,Set.of(a,b),a,b,true,(w,c,x)->w.equals(a)&&c==2&&x==0);
  assertEquals(LlmStatus.OK,gate.generate(request(schemas)).status());String safe="{\"status\":\"OK\",\"data\":{\"currentStatusCounts\":{\"CONFIRMED\":2,\"CANCELLED\":0},\"from\":\""+a.from()+"\",\"to\":\""+a.to()+"\"},\"scope\":\"current status of orders created in UTC [from,to); not cancellation events\"}";
  var bad=new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.TOOL_RESULT,List.of(),new TrustedToolContinuation(call("a",a),safe.replace("\"CONFIRMED\":2","\"CONFIRMED\":9")));assertEquals("EVAL_EVIDENCE_REJECTED",gate.generate(bad).errorCode());assertEquals(1,hits.get());
  var good=new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.AGENT_BATCH,schemas,null,new TrustedConversation(List.of(new TrustedToolContinuation(call("a",a),safe))));assertEquals(LlmStatus.OK,gate.generate(good).status());assertEquals(2,hits.get());assertTrue(java.nio.file.Files.readString(path).endsWith("1\n1\n"));
 }

 @Test void conditionalLowCountPermitsOnlyTheCBranchAfterVerifiedA()throws Exception {
  var c=new EvaluationSafetyGate.Window("2040-01-01T16:00:00Z","2040-01-01T17:00:00Z");var schemas=com.pulsepass.agent.ToolRegistry.ALLOWED.stream().sorted().map(n->Map.<String,Object>of("type","function","function",Map.of("name",n))).toList();var hits=new AtomicInteger();LlmClient client=q->hits.incrementAndGet()==1?response(call("a",a)):response(call("c",c));
  var gate=new EvaluationSafetyGate(client,new RealRequestBudget(dir.resolve("low")),json,"synthetic",schemas,Set.of(a,b,c),a,c,true,(w,confirmed,cancelled)->w.equals(a)&&confirmed==1&&cancelled==0);
  assertEquals(LlmStatus.OK,gate.generate(request(schemas)).status());String evidence="{\"status\":\"OK\",\"data\":{\"currentStatusCounts\":{\"CONFIRMED\":1,\"CANCELLED\":0},\"from\":\""+a.from()+"\",\"to\":\""+a.to()+"\"},\"scope\":\"current status of orders created in UTC [from,to); not cancellation events\"}";
  var next=new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.AGENT_BATCH,schemas,null,new TrustedConversation(List.of(new TrustedToolContinuation(call("a",a),evidence))));var result=gate.generate(next);assertEquals(LlmStatus.OK,result.status());assertEquals("c",result.toolCall().id());assertEquals(2,hits.get());
 }


 @Test void localHttpLowBranchHasThreePairedRequests()throws Exception {
  var c=new EvaluationSafetyGate.Window("2040-01-01T16:00:00Z","2040-01-01T17:00:00Z");var schemas=com.pulsepass.agent.ToolRegistry.ALLOWED.stream().sorted().map(n->Map.<String,Object>of("type","function","function",Map.of("name",n))).toList();var hits=new AtomicInteger();var requests=new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
  var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);server.createContext("/",e->{try{int n=hits.incrementAndGet();requests.add(json.readTree(e.getRequestBody().readAllBytes()));var message=new HashMap<String,Object>();message.put("role","assistant");String finish="stop";if(n<3){finish="tool_calls";message.put("content",null);var t=n==1?call("a",a):call("c",c);message.put("tool_calls",List.of(Map.of("id",t.id(),"type","function","function",Map.of("name",t.name(),"arguments",t.arguments()))));}else message.put("content","Synthetic final comparison.");byte[] bytes=json.writeValueAsBytes(Map.of("model","stub","choices",List.of(Map.of("finish_reason",finish,"message",message)),"usage",Map.of("prompt_tokens",1,"completion_tokens",1,"total_tokens",2)));e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);}catch(Exception ex){throw new RuntimeException(ex);}finally{e.close();}});server.start();
  try{var p=new LlmClientProperties(true,"http://127.0.0.1:"+server.getAddress().getPort(),"stub","synthetic",java.time.Duration.ofMillis(200),java.time.Duration.ofSeconds(2),128,32768,65536,1,16,8192,"deepseek");try(var client=new OpenAiCompatibleLlmClient(p,json,null)){
   var gate=new EvaluationSafetyGate(client,new RealRequestBudget(dir.resolve("low-http")),json,"synthetic",schemas,Set.of(a,b,c),a,c,true,(w,confirmed,cancelled)->cancelled==0 && ((w.equals(a)&&confirmed==1)||(w.equals(c)&&confirmed==0)));
   var first=gate.generate(request(schemas));assertEquals("a",first.toolCall().id());String scope="current status of orders created in UTC [from,to); not cancellation events";String ea=json.writeValueAsString(Map.of("status","OK","data",Map.of("currentStatusCounts",Map.of("CONFIRMED",1,"CANCELLED",0),"from",a.from(),"to",a.to()),"scope",scope));var pairA=new TrustedToolContinuation(first.toolCall(),ea);
   var second=gate.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.AGENT_BATCH,schemas,null,new TrustedConversation(List.of(pairA))));assertEquals("c",second.toolCall().id());String ec=json.writeValueAsString(Map.of("status","OK","data",Map.of("currentStatusCounts",Map.of("CONFIRMED",0,"CANCELLED",0),"from",c.from(),"to",c.to()),"scope",scope));var pairC=new TrustedToolContinuation(second.toolCall(),ec);
   var finalResult=gate.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic")),64,LlmRequest.Mode.MULTI_FINAL,List.of(),null,new TrustedConversation(List.of(pairA,pairC))));assertEquals(LlmStatus.OK,finalResult.status());assertEquals(3,hits.get());assertEquals("a",requests.get(1).path("messages").get(3).path("tool_call_id").asText());assertFalse(requests.get(2).has("tools"));
  }}finally{server.stop(0);}
 }


 @Test void currentRunnerCannotBeConfiguredForExternalEndpoint(){
  var p=new LlmClientProperties(true,"https://api.deepseek.com","deepseek-flash","synthetic-only",java.time.Duration.ofSeconds(1),java.time.Duration.ofSeconds(2),128,32768,65536,1,16,8192,"deepseek");
  var registry=org.mockito.Mockito.mock(com.pulsepass.agent.ToolRegistry.class);var executor=org.mockito.Mockito.mock(com.pulsepass.agent.ToolExecutor.class);var accounts=org.mockito.Mockito.mock(com.pulsepass.security.JdbcAccountDetails.class);
  assertThrows(IllegalArgumentException.class,()->new EvalRunner(registry,executor,accounts,json,p,new RealRequestBudget(dir.resolve("never")),null));assertFalse(java.nio.file.Files.exists(dir.resolve("never")));org.mockito.Mockito.verifyNoInteractions(executor);
 }

}
