package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.pulsepass.agent.AgentConversation;
import com.pulsepass.agent.ModelAdapter;
import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.diagnostics.OrderStatisticsService;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AgentConversationHttpTest.Probes.class)
class AgentConversationHttpTest extends OrderHttpTestSupport {
  @MockitoBean ModelAdapter model;
  @MockitoSpyBean RuntimeDiagnostics runtime;
  @MockitoSpyBean OrderStatisticsService statistics;

  @Test
  void anonymousUserAndForgedAdminBodyCannotStartModelOrToolExecution() throws Exception {
    var payload = Map.of("question", "查询库存", "role", "ADMIN", "userId", "1");
    assertThat(browser().sendJson("POST", "/api/conversation-probe", payload, true).statusCode())
        .isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .sendJson("POST", "/api/conversation-probe", payload, true)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            login("demo-admin")
                .sendJson("POST", "/api/conversation-probe", payload, false)
                .statusCode())
        .isEqualTo(403);
    verifyNoInteractions(model);
    verify(runtime, never()).health();
    verify(runtime, never()).pool();
    verify(statistics, never()).read(any());
  }

  @Test
  void realAdminSessionDrivesThreeModelRoundsWithMysqlResultsAndNoLedgerWrites() throws Exception {
    long ticket = ticket(3);
    purchased(login("demo-user-1"), ticket, "conversation-order");
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    var rounds = new AtomicInteger();
    when(model.complete(anyList(), any()))
        .thenAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              var principal =
                  (AccountPrincipal)
                      SecurityContextHolder.getContext().getAuthentication().getPrincipal();
              assertThat(principal.role()).isEqualTo("ADMIN");
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              int round = rounds.incrementAndGet();
              if (round == 1)
                return new ModelAdapter.Turn(
                    null,
                    List.of(
                        new ModelAdapter.ToolCall(
                            "sales", "get_order_statistics", "{\"ticketTypeId\":" + ticket + "}")));
              if (round == 2) {
                var result = json.readTree(history.get(3).content());
                assertThat(result.path("status").asText()).isEqualTo("SUCCESS");
                assertThat(result.path("evidenceId").asText()).matches("E[0-9a-f]{32}");
                assertThat(result.path("callId").asText()).isEqualTo("sales");
                assertThat(result.path("arguments").path("ticketTypeId").asLong())
                    .isEqualTo(ticket);
                assertThat(result.path("data").path("totals").path("confirmedOrders").asLong())
                    .isEqualTo(1);
                assertThat(result.path("data").path("totals").path("availableStock").asLong())
                    .isEqualTo(2);
                return new ModelAdapter.Turn(
                    null,
                    List.of(
                        new ModelAdapter.ToolCall("health", "get_system_health", "{}"),
                        new ModelAdapter.ToolCall("pool", "get_database_pool_metrics", "{}")));
              }
              assertThat(round).isEqualTo(3);
              assertThat(
                      json.readTree(history.get(5).content())
                          .path("data")
                          .path("database")
                          .asText())
                  .isEqualTo("UP");
              assertThat(
                      json.readTree(history.get(6).content())
                          .path("data")
                          .path("available")
                          .asBoolean())
                  .isTrue();
              return new ModelAdapter.Turn("不可信供应商原文 [E999] 密码假说", List.of());
            });
    var response =
        login("demo-admin")
            .sendJson("POST", "/api/conversation-probe", Map.of("question", "查销售及健康"), true);
    assertThat(response.statusCode()).isEqualTo(200);
    var data = body(response);
    assertThat(data.path("modelMode").asText()).isEqualTo("MOCK");
    assertThat(data.path("modelRounds").asInt()).isEqualTo(3);
    assertThat(data.path("stopReason").asText()).isEqualTo("MODEL_FINISHED");
    assertThat(data.path("steps")).hasSize(3);
    assertThat(data.path("evidence")).hasSize(3);
    var evidenceIds = new java.util.HashSet<String>();
    for (var evidence : data.path("evidence")) {
      assertThat(evidence.path("executionId").asText())
          .isEqualTo(data.path("executionId").asText());
      assertThat(evidence.path("evidenceId").asText()).matches("E[0-9a-f]{32}");
      assertThat(evidenceIds.add(evidence.path("evidenceId").asText())).isTrue();
      assertThat(evidence.path("status").asText()).isEqualTo("SUCCESS");
      assertThat(java.time.Instant.parse(evidence.path("observedAt").asText()))
          .isEqualTo(java.time.Instant.parse(evidence.path("data").path("observedAt").asText()));
    }
    assertThat(data.path("evidence").get(0).path("arguments").path("ticketTypeId").asLong())
        .isEqualTo(ticket);
    assertThat(
            data.path("evidence")
                .get(0)
                .path("data")
                .path("totals")
                .path("confirmedOrders")
                .asLong())
        .isEqualTo(1);
    assertThat(data.path("evidence").get(0).path("data").path("items").get(0).has("eventName"))
        .isFalse();
    assertThat(response.body())
        .doesNotContain("E999", "密码假说", "untrustedModelText", "conversation-order", "jdbc:");
    invariant(ticket, 3, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    verify(model, times(3)).complete(anyList(), any());
  }

  // This route exists only in tests; Draft is not a trusted Agent answer or product API.
  @TestConfiguration(proxyBeanMethods = false)
  static class Probes {
    @Bean
    Probe conversationProbe(AgentConversation conversation) {
      return new Probe(conversation);
    }
  }

  @RestController
  @TestComponent
  static class Probe {
    private final AgentConversation conversation;

    Probe(AgentConversation conversation) {
      this.conversation = conversation;
    }

    @PostMapping("/api/conversation-probe")
    AgentConversation.Draft run(@RequestBody Map<String, String> request) {
      return conversation.run(request.get("question"));
    }
  }
}
