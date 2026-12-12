package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RoleAuthorizationHttpTest.Probes.class)
class RoleAuthorizationHttpTest extends SecurityHttpTestSupport {
  private static final String PASSWORD = "synthetic-role-password";
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;
  @Autowired private ProbeController probes;

  @BeforeEach
  void prepareIsolatedAccountsAndCounters() {
    jdbc.update("DELETE FROM app_user");
    seeder.seed(new SeedOptions(PASSWORD, 0));
    probes.adminCalls.set(0);
    probes.agentCalls.set(0);
    probes.orderCalls.set(0);
  }

  @Test
  void userCannotReadAdministratorRoute() throws Exception {
    var response = login("demo-user-1").get("/api/admin/security-probe");

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(body(response).path("code").asText()).isEqualTo("FORBIDDEN");
    assertThat(probes.adminCalls.get()).isZero();
  }

  @Test
  void userCannotInvokeAgentHandlerEvenWithValidCsrfAndForgedRole() throws Exception {
    var response =
        login("demo-user-1")
            .form("/api/admin/security-probe/agent", Map.of("role", "ADMIN", "userId", "1"), true);

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(body(response).path("code").asText()).isEqualTo("FORBIDDEN");
    assertThat(probes.agentCalls.get()).isZero();
  }

  @Test
  void adminCanReachAdministratorRoute() throws Exception {
    var response = login("demo-admin").get("/api/admin/security-probe");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(probes.adminCalls.get()).isEqualTo(1);
  }

  @Test
  void adminCannotPurchaseUnderAssignmentRoleRules() throws Exception {
    var response = login("demo-admin").form("/api/orders/security-probe", Map.of(), true);

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(probes.orderCalls.get()).isZero();
  }

  @Test
  void userCanReachOwnOrderRoute() throws Exception {
    var response = login("demo-user-1").form("/api/orders/security-probe", Map.of(), true);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(probes.orderCalls.get()).isEqualTo(1);
  }

  @Test
  void visitorCanReachPublicEventReadRoute() throws Exception {
    assertThat(browser().get("/api/events/security-probe").statusCode()).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"/api/auth/me", "/api/orders/security-probe", "/api/admin/security-probe"})
  void visitorCannotReachProtectedReadRoutes(String path) throws Exception {
    assertThat(browser().get(path).statusCode()).isEqualTo(401);
  }

  @Test
  void actuatorEndpointsRemainBlockedForAdministrator() throws Exception {
    assertThat(login("demo-admin").get("/actuator/security-probe").statusCode()).isEqualTo(403);
  }

  private Browser login(String username) throws Exception {
    var browser = browser();
    assertThat(
            browser
                .form("/api/auth/login", Map.of("username", username, "password", PASSWORD), true)
                .statusCode())
        .isEqualTo(200);
    return browser;
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Probes {
    @Bean
    ProbeController securityProbeController() {
      return new ProbeController();
    }
  }

  @RestController
  @TestComponent
  static class ProbeController {
    final AtomicInteger adminCalls = new AtomicInteger();
    final AtomicInteger agentCalls = new AtomicInteger();
    final AtomicInteger orderCalls = new AtomicInteger();

    @GetMapping("/api/admin/security-probe")
    Map<String, String> admin() {
      adminCalls.incrementAndGet();
      return Map.of("status", "TEST_ONLY_HANDLER");
    }

    @PostMapping("/api/admin/security-probe/agent")
    Map<String, String> agent() {
      agentCalls.incrementAndGet();
      return Map.of("status", "TEST_ONLY_HANDLER");
    }

    @PostMapping("/api/orders/security-probe")
    Map<String, String> purchase() {
      orderCalls.incrementAndGet();
      return Map.of("status", "TEST_ONLY_HANDLER");
    }

    @GetMapping({"/api/orders/security-probe", "/api/events/security-probe"})
    Map<String, String> read() {
      return Map.of("status", "TEST_ONLY_HANDLER");
    }
  }
}
