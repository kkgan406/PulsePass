package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.pulsepass.agent.ReadOnlyToolExecutor;
import com.pulsepass.diagnostics.OrderStatisticsService;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ReadOnlyToolHttpTest.ProbeConfiguration.class)
class ReadOnlyToolHttpTest extends OrderHttpTestSupport {
  @MockitoSpyBean RuntimeDiagnostics runtime;
  @MockitoSpyBean OrderStatisticsService statistics;

  @Test
  void realSessionUserCannotElevateIdentityThroughBody() throws Exception {
    var payload =
        Map.of("name", "get_order_statistics", "arguments", "{}", "role", "ADMIN", "userId", "1");
    assertThat(browser().sendJson("POST", "/api/tool-execution-probe", payload, true).statusCode())
        .isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .sendJson("POST", "/api/tool-execution-probe", payload, true)
                .statusCode())
        .isEqualTo(403);
    verify(runtime, never()).health();
    verify(runtime, never()).pool();
    verify(statistics, never()).read(any());
  }

  @Test
  void adminToolsReadRealMysqlAndPreserveLedger() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    purchased(user, ticket, "tool-order");
    var admin = login("demo-admin");
    for (String name :
        new String[] {
          "get_system_health",
          "get_database_pool_metrics",
          "get_purchase_metrics",
          "get_order_statistics",
          "get_operational_diagnostics"
        }) {
      String arguments =
          name.equals("get_order_statistics") ? "{\"ticketTypeId\":" + ticket + "}" : "{}";
      var response =
          admin.sendJson(
              "POST",
              "/api/tool-execution-probe",
              Map.of("name", name, "arguments", arguments),
              true);
      assertThat(response.statusCode()).isEqualTo(200);
      var result = body(response);
      assertThat(result.path("status").asText()).isEqualTo("SUCCESS");
      assertThat(result.path("tool").asText()).isEqualTo(name);
      var data = result.path("data");
      switch (name) {
        case "get_system_health" -> assertThat(data.path("database").asText()).isEqualTo("UP");
        case "get_database_pool_metrics" -> assertThat(data.path("available").asBoolean()).isTrue();
        case "get_purchase_metrics" ->
            assertThat(data.path("purchase").path("newOrders").asLong()).isEqualTo(1);
        case "get_order_statistics" -> {
          assertThat(data.path("totals").path("availableStock").asLong()).isEqualTo(2);
          assertThat(data.path("totals").path("confirmedOrders").asLong()).isEqualTo(1);
          assertThat(data.path("items").get(0).path("ticketTypeId").asLong()).isEqualTo(ticket);
        }
        default -> assertThat(data.path("health").path("database").asText()).isEqualTo("UP");
      }
      assertThat(response.body()).doesNotContain("jdbc:", "password", "SESSION=", "tool-order");
    }
    invariant(ticket, 3, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
  }

  // Test-only authenticated route intentionally lacks /admin to exercise service authorization.
  @TestConfiguration(proxyBeanMethods = false)
  static class ProbeConfiguration {
    @Bean
    Probe toolProbe(ReadOnlyToolExecutor executor) {
      return new Probe(executor);
    }
  }

  @RestController
  @TestComponent
  static class Probe {
    private final ReadOnlyToolExecutor executor;

    Probe(ReadOnlyToolExecutor executor) {
      this.executor = executor;
    }

    @PostMapping("/api/tool-execution-probe")
    ReadOnlyToolExecutor.Result execute(@RequestBody Map<String, String> request) {
      return executor.execute(request.get("name"), request.get("arguments"));
    }
  }
}
