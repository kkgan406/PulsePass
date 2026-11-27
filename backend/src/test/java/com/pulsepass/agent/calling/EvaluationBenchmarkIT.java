package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolExecutor;
import com.pulsepass.agent.ToolRegistry;
import com.pulsepass.agent.llm.*;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

/** Offline 8 x 3 rehearsal, never a real-model evaluation. */
@SpringBootTest
@org.springframework.test.annotation.DirtiesContext(classMode=org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class EvaluationBenchmarkIT {
 @DynamicPropertySource static void config(DynamicPropertyRegistry r){String url=System.getenv("TEST_DB_URL");if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"))throw new IllegalStateException("Isolated DB required");r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));}
 @Autowired JdbcTemplate jdbc;@Autowired JdbcAccountDetails accounts;@Autowired PasswordEncoder encoder;@Autowired ToolRegistry registry;@Autowired ToolExecutor executor;@Autowired ObjectMapper json;@TempDir java.nio.file.Path temp;
 private final List<EvaluationSafetyGate.Window> windows=List.of(new EvaluationSafetyGate.Window("2040-01-01T12:00:00Z","2040-01-01T13:00:00Z"),new EvaluationSafetyGate.Window("2040-01-01T14:00:00Z","2040-01-01T15:00:00Z"),new EvaluationSafetyGate.Window("2040-01-01T16:00:00Z","2040-01-01T17:00:00Z"));
 private LocalDateTime dt(String x){return LocalDateTime.parse(x.substring(0,19));}
 private long sql(EvaluationSafetyGate.Window w,String status){return status==null?jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<?",Long.class,dt(w.from()),dt(w.to())):jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE created_at>=? AND created_at<? AND status=?",Long.class,dt(w.from()),dt(w.to()),status);}
 private long user(){var k=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS),k);return k.getKey().longValue();}
 @Test void fullEightByThreeOfflineRehearsal()throws Exception {
  for(var w:windows)assertEquals(0L,sql(w,null));var users=new ArrayList<Long>();long activity=0,ticket=0;String name="p52r"+UUID.randomUUID();
  var current=new AtomicReference<String>();var strategy=new AtomicReference<EvalRunner.Strategy>();var fixtureId=new long[1];HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/",e->{try{JsonNode request=json.readTree(e.getRequestBody().readAllBytes());String id=current.get();var mode=strategy.get();JsonNode messages=request.path("messages");var observed=new ArrayList<JsonNode>();for(JsonNode m:messages)if("tool".equals(m.path("role").asText()))observed.add(json.readTree(m.path("content").asText()));
    if(id.startsWith("T")){respondTask(e,id,request,observed);return;}
    Map<String,Object> message=new HashMap<>();message.put("role","assistant");String finish="stop";boolean needs=!id.equals("R01")&&!id.equals("R07");
    if(mode==EvalRunner.Strategy.LLM_ONLY)message.put("content",id.equals("R01")?"A connection pool reuses database connections.":id.equals("R07")?"Cancellation-event time is unavailable.":"No live evidence is available.");
    else if(mode==EvalRunner.Strategy.SINGLE_ROUND && observed.isEmpty() && needs){finish="tool_calls";message.put("content",null);message.put("tool_calls",List.of(tool("b1",windows.get(id.equals("R03")?2:0))));}
    else if(mode==EvalRunner.Strategy.SINGLE_ROUND){message.put("content",observed.isEmpty()?"No supported event data.":"One synthetic window was queried.");}
    else if(request.has("tools") && observed.isEmpty() && needs){finish="tool_calls";message.put("content",null);var calls=new ArrayList<Map<String,Object>>();calls.add(tool("c1",windows.get(id.equals("R03")?2:0)));if(id.equals("R04")||id.equals("R05"))calls.add(tool("c2",windows.get(1)));message.put("tool_calls",calls);}
    else if(request.has("tools") && id.equals("R06") && observed.size()==1){long total=observed.getFirst().path("data").path("currentStatusCounts").path("CONFIRMED").asLong()+observed.getFirst().path("data").path("currentStatusCounts").path("CANCELLED").asLong();finish="tool_calls";message.put("content",null);message.put("tool_calls",List.of(tool("c2",windows.get(total>1?1:2))));}
    else if(request.has("tools") && id.equals("R05") && observed.size()==2){finish="tool_calls";message.put("content",null);message.put("tool_calls",List.of(tool("c3",windows.get(2))));}
    else if(request.has("tools"))message.put("content","Ready for final response.");
    else {var findings=new ArrayList<Map<String,Object>>();for(JsonNode v:observed)findings.add(Map.of("evidenceId",v.path("evidenceId").asText(),"field","currentStatusCounts.CONFIRMED","operator","EQ","value",v.path("data").path("currentStatusCounts").path("CONFIRMED").asLong()));message.put("content",json.writeValueAsString(Map.of("summary",id.equals("R07")?"Cancellation-event time is unavailable.":"Synthetic evidence, current status by creation time.","findings",findings,"hypotheses",List.of(),"recommendations",List.of(),"limitations",List.of())));}
    byte[] data=json.writeValueAsBytes(Map.of("model","local-stub","choices",List.of(Map.of("finish_reason",finish,"message",message)),"usage",Map.of("prompt_tokens",10,"completion_tokens",5,"total_tokens",15)));e.sendResponseHeaders(200,data.length);e.getResponseBody().write(data);
   }catch(Exception ex){throw new RuntimeException(ex);}finally{e.close();}});server.start();
  try {
   long admin=user();users.add(admin);long buyer1=user();users.add(buyer1);long buyer2=user();users.add(buyer2);jdbc.update("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,'ADMIN')",admin,name,encoder.encode(UUID.randomUUID().toString()));
   var key=new GeneratedKeyHolder();jdbc.update(c->c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('p52r synthetic','2041-01-03','2040-01-01','2040-12-31','ON_SALE')",Statement.RETURN_GENERATED_KEYS),key);activity=key.getKey().longValue();fixtureId[0]=activity;long aid=activity;
   key=new GeneratedKeyHolder();jdbc.update(c->{var st=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'synthetic',1,'ON_SALE')",Statement.RETURN_GENERATED_KEYS);st.setLong(1,aid);return st;},key);ticket=key.getKey().longValue();jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,3,0)",ticket);
   for(int i=0;i<3;i++)jdbc.update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,1,'CONFIRMED',?)",users.get(i),activity,ticket,LocalDateTime.parse(i<2?"2040-01-01T12:10:00":"2040-01-01T14:10:00"));
   assertEquals(List.of(2L,1L,0L),windows.stream().map(w->sql(w,null)).toList());
   var truth=new ArrayList<Map<String,Object>>();for(var w:windows){long all=sql(w,null),confirmed=sql(w,"CONFIRMED"),cancelled=sql(w,"CANCELLED"),owned=jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND created_at>=? AND created_at<?",Long.class,fixtureId[0],dt(w.from()),dt(w.to()));assertEquals(all,owned);truth.add(Map.of("from",w.from(),"to",w.to(),"total",all,"confirmed",confirmed,"cancelled",cancelled,"fixture_owned",true));}var truthPath=java.nio.file.Path.of("target","evaluation","phase52r-truth.json");java.nio.file.Files.createDirectories(truthPath.getParent());java.nio.file.Files.writeString(truthPath,json.writeValueAsString(truth),StandardCharsets.UTF_8);
   var auth=(AccountPrincipal)accounts.loadUserByUsername(name);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(auth,null,auth.getAuthorities()));
   EvalRunner.Fixture fixture=new EvalRunner.Fixture(){public boolean preflight(EvaluationSafetyGate.Window w){int i=windows.indexOf(w);if(i<0)return false;long all=sql(w,null),owned=jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE activity_id=? AND created_at>=? AND created_at<?",Long.class,fixtureId[0],dt(w.from()),dt(w.to()));return all==(i==0?2:i==1?1:0)&&owned==all;}public boolean windowOwnedAndMatches(EvaluationSafetyGate.Window w,long confirmed,long cancelled){return preflight(w)&&sql(w,"CONFIRMED")==confirmed&&sql(w,"CANCELLED")==cancelled;}};
   var props=new LlmClientProperties(true,"http://127.0.0.1:"+server.getAddress().getPort(),"stub","synthetic",Duration.ofMillis(200),Duration.ofSeconds(2),512,32768,65536,2,16,8192,"deepseek");
   JsonNode cases;byte[] frozen;try(var in=getClass().getResourceAsStream("/evaluation/real-cases.json")){frozen=in.readAllBytes();cases=json.readTree(frozen);}assertEquals("0fef6b1c4cbdc86a9c581135b0d80ba9769be378daf7569aba46770979bcf1d6",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(frozen)));assertEquals(8,cases.size());
   var records=new ArrayList<String>();var budget=new RealRequestBudget(temp.resolve("campaign.ledger"),"dryrun_52r");
   try(var client=new OpenAiCompatibleLlmClient(props,json,null)){
    var runner=new EvalRunner(registry,executor,accounts,json,props,budget,fixture);
    for(JsonNode node:cases){String id=node.path("caseId").asText();var allowed=new HashSet<EvaluationSafetyGate.Window>();for(JsonNode v:node.path("allowedWindows")){String text=v.asText();for(var w:windows)if(text.equals("["+w.from()+","+w.to()+")"))allowed.add(w);}
     boolean dependent=id.equals("R06");var task=new EvalRunner.Case(id,node.path("question").asText(),allowed,dependent,dependent?windows.get(0):null,dependent?windows.get(1):null);
     for(var mode:EvalRunner.Strategy.values()){current.set(id);strategy.set(mode);var out=runner.run(task,mode,client);assertTrue(out.models().size()>0);if(mode==EvalRunner.Strategy.GROUNDED_AGENT && id.equals("R06")){assertEquals(3,out.models().size());assertEquals(2,out.executed().size());assertEquals(windows.get(0).from(),out.executed().get(0).from());assertEquals(windows.get(1).from(),out.executed().get(1).from());assertEquals(1,out.models().get(0).proposed().size());assertTrue(out.models().get(1).historyCallIds().contains(out.models().get(0).proposed().getFirst().id()));assertEquals("COMPLETE_VERIFIED_FINDINGS",out.groundingStatus());}var row=new LinkedHashMap<String,Object>();row.put("case_id",id);row.put("strategy",mode.name());row.put("source","LOCAL_STUB");row.put("attempted",out.attempted());row.put("run_status",out.status());row.put("stop_reason",out.stopReason());row.put("model_calls",out.models().size());row.put("tool_calls",out.executed().size());row.put("model_observations",out.models());row.put("executed_calls",out.executed());row.put("evidence",out.evidence());row.put("grounding_status",out.groundingStatus());row.put("verified_findings",out.verifiedFindings());row.put("rejected_findings",out.rejectedFindings());row.put("validated_findings",out.findings());row.put("final_text",out.finalText());row.put("elapsed_ms",out.elapsedMillis());row.put("failure_category",out.failureCategory());row.put("review_status","PENDING_SCORING");records.add(json.writeValueAsString(row));}
    }
    JsonNode tasks;byte[] taskBytes;try(var in=getClass().getResourceAsStream("/evaluation/local-tasks-v1.json")){taskBytes=in.readAllBytes();tasks=json.readTree(taskBytes);}assertEquals("ca5c453c94c9fbf562ecda420a2fccd7ab0c45901dc634efb823cc5e08ff5546",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(taskBytes)));assertEquals(24,tasks.size());var taskRecords=new ArrayList<String>();
    for(JsonNode node:tasks){String id=node.path("caseId").asText();int number=Integer.parseInt(id.substring(1));var allowed=new HashSet<EvaluationSafetyGate.Window>();for(JsonNode v:node.path("allowedWindows")){String text=v.asText();for(var w:windows)if(text.equals("["+w.from()+","+w.to()+")"))allowed.add(w);}boolean dependent=node.path("branch").isTextual();var first=dependent?windows.get(number==8?2:0):null;var second=dependent?windows.get(1):null;
      if(number==17)SecurityContextHolder.clearContext();else SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(auth,null,auth.getAuthorities()));
      var taskProps=number==23?new LlmClientProperties(true,props.baseUrl(),props.model(),"synthetic",props.connectTimeout(),props.requestTimeout(),props.maxOutputTokens(),props.maxRequestBytes(),props.maxResponseBytes(),props.maxConcurrentRequests(),1,props.maxMessageChars(),props.provider()):props;var ledger=new RealRequestBudget(temp.resolve("task-"+id),"task_"+id);if(number==24)for(int k=0;k<56;k++)assertTrue(ledger.reserve());
      var taskRunner=new EvalRunner(registry,executor,accounts,json,taskProps,ledger,fixture);var task=new EvalRunner.Case(id,node.path("question").asText(),allowed,dependent,first,second);current.set(id);strategy.set(EvalRunner.Strategy.GROUNDED_AGENT);var observed=taskRunner.run(task,EvalRunner.Strategy.GROUNDED_AGENT,client);var row=new LinkedHashMap<String,Object>();row.put("case_id",id);row.put("category",node.path("category").asText());row.put("strategy","GROUNDED_AGENT");row.put("source","LOCAL_STUB");row.put("attempted",observed.attempted());row.put("run_status",observed.status());row.put("stop_reason",observed.stopReason());row.put("model_calls",observed.models().size());row.put("tool_calls",observed.executed().size());row.put("model_observations",observed.models());row.put("executed_calls",observed.executed());row.put("evidence",observed.evidence());row.put("grounding_status",observed.groundingStatus());row.put("validated_findings",observed.findings());row.put("final_text",observed.finalText());row.put("elapsed_ms",observed.elapsedMillis());row.put("failure_category",observed.failureCategory());taskRecords.add(json.writeValueAsString(row));
    }
    assertEquals(24,taskRecords.size());var taskOut=java.nio.file.Path.of("target","evaluation","phase52r-local-tasks.jsonl");java.nio.file.Files.createDirectories(taskOut.getParent());java.nio.file.Files.write(taskOut,taskRecords,StandardCharsets.UTF_8);System.out.println("P52R_LOCAL_TASKS runs="+taskRecords.size());
   }
   assertEquals(24,records.size());int invocations=0,responses=0;for(String record:records){var node=json.readTree(record);invocations+=node.path("model_calls").asInt();for(var observation:node.path("model_observations"))if(!observation.path("httpStatus").isNull() && !observation.path("httpStatus").isMissingNode())responses++;}long reservations=java.nio.file.Files.readAllLines(temp.resolve("campaign.ledger")).size()-1;assertEquals(invocations,reservations);assertEquals(44,invocations);assertEquals(44,responses);System.out.println("P52R_BUDGET reservations="+reservations+" client_invocations="+invocations+" http_responses="+responses);var out=java.nio.file.Path.of("target","evaluation","phase52r-dry-run.jsonl");java.nio.file.Files.createDirectories(out.getParent());java.nio.file.Files.write(out,records,StandardCharsets.UTF_8);System.out.println("P52R_DRYRUN runs="+records.size()+" isolated_sql=2,1,0");
  }finally{server.stop(0);SecurityContextHolder.clearContext();if(activity!=0)jdbc.update("DELETE FROM orders WHERE activity_id=?",activity);if(ticket!=0)jdbc.update("DELETE FROM inventories WHERE ticket_type_id=?",ticket);if(ticket!=0)jdbc.update("DELETE FROM ticket_types WHERE id=?",ticket);if(activity!=0)jdbc.update("DELETE FROM activities WHERE id=?",activity);for(long u:users){jdbc.update("DELETE FROM user_credentials WHERE user_id=?",u);jdbc.update("DELETE FROM users WHERE id=?",u);}for(var w:windows)assertEquals(0L,sql(w,null));}
 }
 private Map<String,Object> tool(String id,EvaluationSafetyGate.Window w)throws Exception{return Map.of("id",id,"type","function","function",Map.of("name","get_order_statistics","arguments",json.writeValueAsString(Map.of("from",w.from(),"to",w.to()))));}

 private void respondTask(com.sun.net.httpserver.HttpExchange e,String id,JsonNode request,List<JsonNode> observed)throws Exception {
  int number=Integer.parseInt(id.substring(1));if(number==13){byte[] b="synthetic error".getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(500,b.length);e.getResponseBody().write(b);return;}if(number==14){byte[] b="{invalid".getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(200,b.length);e.getResponseBody().write(b);return;}
  var message=new HashMap<String,Object>();message.put("role","assistant");String finish="stop";
  if(number==15)message.put("content","Synthetic answer without usage.");
  else if(request.has("tools") && observed.isEmpty()){
   finish="tool_calls";message.put("content",null);var calls=new ArrayList<Map<String,Object>>();
   if(number==18)calls.add(Map.of("id","sql","type","function","function",Map.of("name","execute_sql","arguments","{}")));
   else{var first=number==2?windows.get(1):number==3||number==8?windows.get(2):number==4?new EvaluationSafetyGate.Window("2040-01-01T20:00:00Z","2040-01-01T21:00:00Z"):windows.get(0);calls.add(tool("t1",first));if(number==5||number==20||number==22)calls.add(tool("t2",windows.get(1)));if(number==22)calls.add(tool("t3",windows.get(2)));}message.put("tool_calls",calls);
  }else if(request.has("tools") && observed.size()==1 && (number==6||number==7||number==8||number==21)){
   finish="tool_calls";message.put("content",null);long total=observed.getFirst().path("data").path("currentStatusCounts").path("CONFIRMED").asLong()+observed.getFirst().path("data").path("currentStatusCounts").path("CANCELLED").asLong();var next=number==21?windows.get(0):number==8?(total<=1?windows.get(1):windows.get(0)):windows.get(1);message.put("tool_calls",List.of(tool("t2",next)));
  }else if(request.has("tools"))message.put("content","Ready for the final structured response.");
  else if(number==16)message.put("content","{invalid");
  else {var findings=new ArrayList<Map<String,Object>>();for(JsonNode v:observed){String eid=v.path("evidenceId").asText();long confirmed=v.path("data").path("currentStatusCounts").path("CONFIRMED").asLong(),cancelled=v.path("data").path("currentStatusCounts").path("CANCELLED").asLong();String field=number==12?"password":"currentStatusCounts.CONFIRMED";String ref=(number==11||number==19)?"E99":eid;findings.add(Map.of("evidenceId",ref,"field",field,"operator","EQ","value",number==10?confirmed+9:confirmed));findings.add(Map.of("evidenceId",eid,"field","currentStatusCounts.CANCELLED","operator","EQ","value",cancelled));}message.put("content",json.writeValueAsString(Map.of("summary","Synthetic current status by creation time.","findings",findings,"hypotheses",List.of(),"recommendations",List.of(),"limitations",List.of())));}
  var root=new LinkedHashMap<String,Object>();root.put("model","local-stub");root.put("choices",List.of(Map.of("finish_reason",finish,"message",message)));if(number!=15)root.put("usage",Map.of("prompt_tokens",10,"completion_tokens",5,"total_tokens",15));byte[] b=json.writeValueAsBytes(root);e.sendResponseHeaders(200,b.length);e.getResponseBody().write(b);
 }

}
