package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.calling.AgentOrchestrator;
import com.pulsepass.agent.llm.LlmClientProperties;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminAgentBoundaryTest {
 @AfterEach void clear(){SecurityContextHolder.clearContext();}
 @Test void disabledAndExternalConfigurationsNeverInvokeAgent()throws Exception {
  var accounts=mock(JdbcAccountDetails.class);var agent=mock(AgentOrchestrator.class);
  var principal=new AccountPrincipal(1,"synthetic","unused","ADMIN",true,1);
  when(accounts.stillCurrent(principal)).thenReturn(true);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));
  var local=properties("http://127.0.0.1:12345");var remote=properties("https://api.deepseek.com");var disabled=new LlmClientProperties(false,"","","",Duration.ofSeconds(1),Duration.ofSeconds(2),128,32768,65536,2,16,8192);
  for(var controller:java.util.List.of(new AdminAgentController(agent,accounts,new ObjectMapper(),disabled,false,"DISABLED","jdbc:mysql://127.0.0.1:3308/pulsepass_test"),new AdminAgentController(agent,accounts,new ObjectMapper(),local,false,"DISABLED","jdbc:mysql://127.0.0.1:3308/pulsepass_test"),new AdminAgentController(agent,accounts,new ObjectMapper(),local,true,"EXTERNAL_APPROVED","jdbc:mysql://127.0.0.1:3308/pulsepass_test"),new AdminAgentController(agent,accounts,new ObjectMapper(),remote,true,"LOCAL_DEMO","jdbc:mysql://127.0.0.1:3308/pulsepass_test"),new AdminAgentController(agent,accounts,new ObjectMapper(),local,true,"LOCAL_DEMO","jdbc:mysql://127.0.0.1:3306/production"))) {
   var request=new MockHttpServletRequest();request.setContent("{\"question\":\"synthetic\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));assertEquals(503,controller.query(request).getStatusCode().value());
  }
  verifyNoInteractions(agent);
 }
 private LlmClientProperties properties(String url){return new LlmClientProperties(true,url,"stub","synthetic",Duration.ofSeconds(1),Duration.ofSeconds(2),128,32768,65536,2,16,8192);}
 @Test void stoppedRunsPreserveStatusAndMissingUsageAndBusyIs429()throws Exception {
  var accounts=mock(JdbcAccountDetails.class);var agent=mock(AgentOrchestrator.class);var principal=new AccountPrincipal(2,"synthetic","unused","ADMIN",true,1);
  when(accounts.stillCurrent(principal)).thenReturn(true);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));
  var controller=new AdminAgentController(agent,accounts,new ObjectMapper(),properties("http://127.0.0.1:12345"),true,"LOCAL_DEMO","jdbc:mysql://127.0.0.1:3308/pulsepass_test");
  var id=java.util.UUID.randomUUID();var failed=new com.pulsepass.agent.calling.AgentRunResult(id,"STOPPED","MODEL_ERROR",null,1,0,java.util.List.of(),java.util.Collections.singletonList(null),3,"UPSTREAM_ERROR",java.util.List.of());
  var busy=new com.pulsepass.agent.calling.AgentRunResult(id,"STOPPED","BUSY",null,0,0,java.util.List.of(),java.util.List.of(),1,"BUSY",java.util.List.of());
  var budget=new com.pulsepass.agent.calling.AgentRunResult(id,"STOPPED","MODEL_BUDGET",null,4,0,java.util.List.of(),java.util.List.of(),5,"MODEL_BUDGET",java.util.List.of());
  when(agent.runGrounded("synthetic")).thenReturn(new AgentOrchestrator.GroundedRun(failed,java.util.List.of(),null,null,null,null,false),new AgentOrchestrator.GroundedRun(busy,java.util.List.of(),null,null,null,null,false),new AgentOrchestrator.GroundedRun(budget,java.util.List.of(),null,null,null,null,false));
  var request=new MockHttpServletRequest();request.setContent("{\"question\":\"synthetic\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));var result=controller.query(request);assertEquals(200,result.getStatusCode().value());var value=new ObjectMapper().readTree(result.getBody());assertEquals("MODEL_ERROR",value.path("stopReason").asText());assertEquals("UPSTREAM_ERROR",value.path("errorCode").asText());assertTrue(value.path("usage").path("totalTokens").isNull());assertFalse(value.path("usage").path("complete").asBoolean());
  request=new MockHttpServletRequest();request.setContent("{\"question\":\"synthetic\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));assertEquals(429,controller.query(request).getStatusCode().value());
  request=new MockHttpServletRequest();request.setContent("{\"question\":\"synthetic\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));var budgetResult=controller.query(request);assertEquals(200,budgetResult.getStatusCode().value());assertEquals("MODEL_BUDGET",new ObjectMapper().readTree(budgetResult.getBody()).path("stopReason").asText());
 }
}
