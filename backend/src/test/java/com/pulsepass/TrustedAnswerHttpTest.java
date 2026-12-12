package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.pulsepass.agent.AgentChat;
import com.pulsepass.agent.ModelAdapter;
import com.pulsepass.agent.TrustedAnswerAssembler;
import com.pulsepass.diagnostics.OrderStatisticsService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TrustedAnswerHttpTest.Probes.class)
class TrustedAnswerHttpTest extends OrderHttpTestSupport {
  @MockitoBean ModelAdapter model;
  @MockitoSpyBean OrderStatisticsService statistics;

  @Test
  void trustedAnswerEntryStillRequiresServerAdminAndCsrfBeforeModelOrTools() throws Exception {
    var payload = Map.of("question", "销售情况", "role", "ADMIN", "userId", "1");
    assertThat(browser().sendJson("POST", "/api/trusted-answer-probe", payload, true).statusCode())
        .isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .sendJson("POST", "/api/trusted-answer-probe", payload, true)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            login("demo-admin")
                .sendJson("POST", "/api/trusted-answer-probe", payload, false)
                .statusCode())
        .isEqualTo(403);
    verifyNoInteractions(model);
    verify(statistics, never()).read(any());
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void finalFactsMatchMysqlAndFalseModelClaimsAreReplacedByDeterministicEvidence(boolean valid)
      throws Exception {
    long ticket = ticket(3);
    purchased(login("demo-user-1"), ticket, "trusted-answer-order");
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(model.complete(anyList(), any()))
        .thenReturn(
            new ModelAdapter.Turn(
                null,
                List.of(
                    new ModelAdapter.ToolCall(
                        "sales", "get_order_statistics", "{\"ticketTypeId\":" + ticket + "}"))))
        .thenAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              List<ModelAdapter.Message> history = invocation.getArgument(0);
              var evidence = json.readTree(history.get(3).content());
              assertThat(evidence.path("data").path("totals").path("confirmedOrders").asLong())
                  .isEqualTo(1);
              var content = json.createObjectNode();
              var claims = content.putArray("claims");
              claims
                  .addObject()
                  .put("evidenceId", evidence.path("evidenceId").asText())
                  .put("field", "/totals/confirmedOrders")
                  .put("value", valid ? 1 : 99999);
              claims
                  .addObject()
                  .put("evidenceId", evidence.path("evidenceId").asText())
                  .put("field", "/totals/availableStock")
                  .put("value", 2);
              return new ModelAdapter.Turn(content.toString(), List.of());
            });
    var response =
        login("demo-admin")
            .sendJson("POST", "/api/trusted-answer-probe", Map.of("question", "这个票种卖了多少"), true);
    assertThat(response.statusCode()).isEqualTo(200);
    var answer = body(response);
    assertThat(answer.path("status").asText()).isEqualTo(valid ? "COMPLETE" : "INCOMPLETE");
    assertThat(answer.path("answerMode").asText())
        .isEqualTo(valid ? "VERIFIED_CLAIMS" : "DETERMINISTIC");
    assertThat(answer.path("modelMode").asText()).isEqualTo("MOCK");
    assertThat(answer.path("answer").asText())
        .contains("当前确认订单", "可售库存", "票种 #" + ticket, "：1", "：2");
    assertThat(response.body())
        .doesNotContain("99999", "untrustedModelText", "trusted-answer-order", "jdbc:");
    assertThat(answer.path("evidence")).hasSize(1);
    var evidence = answer.path("evidence").get(0);
    for (var fact : answer.path("facts")) {
      assertThat(fact.path("evidenceId").asText()).isEqualTo(evidence.path("evidenceId").asText());
      assertThat(fact.path("arguments").path("ticketTypeId").asLong()).isEqualTo(ticket);
      assertThat(fact.path("value"))
          .isEqualTo(evidence.path("data").at(fact.path("field").asText()));
    }
    invariant(ticket, 3, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    verify(model, times(2)).complete(anyList(), any());
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Probes {
    @Bean
    Probe trustedAnswerProbe(AgentChat chat) {
      return new Probe(chat);
    }
  }

  // Test-only route; production chat HTTP and UI remain M4.5 work.
  @RestController
  @TestComponent
  static class Probe {
    private final AgentChat chat;

    Probe(AgentChat chat) {
      this.chat = chat;
    }

    @PostMapping("/api/trusted-answer-probe")
    TrustedAnswerAssembler.Answer ask(@RequestBody Map<String, String> request) {
      return chat.ask(request.get("question"));
    }
  }
}
