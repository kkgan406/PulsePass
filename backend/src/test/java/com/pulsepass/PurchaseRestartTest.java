package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.diagnostics.PurchaseMetrics;
import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.DemoEventSeeder;
import com.pulsepass.seed.SeedOptions;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

class PurchaseRestartTest extends SecurityHttpTestSupport {
  @Test
  void stoppedApplicationCanRestoreSessionBindingAndSuccessfulPurchaseInNewContext()
      throws Exception {
    Browser original;
    JsonNode receipt;
    long ticket;
    PurchaseMetrics firstMetrics;
    PurchaseMetrics restartedMetrics;
    try (var first = start()) {
      firstMetrics = first.getBean(PurchaseMetrics.class);
      assertThat(firstMetrics.snapshot().requests()).isZero();
      json = first.getBean(ObjectMapper.class);
      first.getBean(DemoAccountSeeder.class).seed(new SeedOptions("synthetic-purchase-restart", 0));
      long event = first.getBean(DemoEventSeeder.class).seed();
      ticket =
          first
              .getBean(JdbcTemplate.class)
              .queryForObject(
                  "SELECT MIN(id) FROM ticket_type WHERE event_id = ?", Long.class, event);
      original = new Browser(first.getWebServer().getPort());
      assertThat(
              original
                  .form(
                      "/api/auth/login",
                      Map.of("username", "demo-user-1", "password", "synthetic-purchase-restart"),
                      true)
                  .statusCode())
          .isEqualTo(200);
      var response =
          original.sendJson(
              "POST",
              "/api/orders",
              Map.of("ticketTypeId", ticket),
              true,
              Map.of("Idempotency-Key", "restart"));
      assertThat(response.statusCode()).isEqualTo(201);
      receipt = body(response);
    }

    assertThat(firstMetrics.snapshot().newOrders()).isEqualTo(1);
    assertThat(firstMetrics.snapshot().requests()).isEqualTo(1);

    try (var restarted = start()) {
      restartedMetrics = restarted.getBean(PurchaseMetrics.class);
      assertThat(restartedMetrics.snapshot().requests()).isZero();
      assertThat(restartedMetrics.snapshot().newOrders()).isZero();
      assertThat(restartedMetrics.snapshot().successRate()).isNull();
      assertThat(restartedMetrics.snapshot().startedAt())
          .isAfter(firstMetrics.snapshot().startedAt());
      json = restarted.getBean(ObjectMapper.class);
      var restored = new Browser(restarted.getWebServer().getPort());
      for (var cookie : original.cookies.getCookieStore().getCookies()) {
        restored.cookies.getCookieStore().add(URI.create("http://127.0.0.1"), cookie);
      }
      var replay =
          restored.sendJson(
              "POST",
              "/api/orders",
              Map.of("ticketTypeId", ticket),
              true,
              Map.of("Idempotency-Key", "restart"));
      assertThat(replay.statusCode()).isEqualTo(200);
      assertThat(body(replay)).isEqualTo(receipt);
      assertThat(replay.headers().firstValue("Idempotency-Replayed")).contains("true");
      var jdbc = restarted.getBean(JdbcTemplate.class);
      assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
          .isEqualTo(1);
      assertThat(
              jdbc.queryForObject(
                  "SELECT available_stock FROM ticket_type WHERE id = ?", Integer.class, ticket))
          .isEqualTo(49);
      var conflict =
          restored.sendJson(
              "POST",
              "/api/orders",
              Map.of("ticketTypeId", Long.MAX_VALUE),
              true,
              Map.of("Idempotency-Key", "restart"));
      assertThat(conflict.statusCode()).isEqualTo(409);
      assertThat(body(conflict).path("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
    }
    assertThat(restartedMetrics.snapshot().requests()).isEqualTo(2);
    assertThat(restartedMetrics.snapshot().newOrders()).isZero();
    assertThat(restartedMetrics.snapshot().replays()).isEqualTo(1);
    assertThat(restartedMetrics.snapshot().businessRejections()).isEqualTo(1);
  }

  private ServletWebServerApplicationContext start() {
    return (ServletWebServerApplicationContext)
        new SpringApplicationBuilder(PulsePassApplication.class)
            .web(WebApplicationType.SERVLET)
            .properties(
                "DB_URL=" + MYSQL.getJdbcUrl(),
                "DB_USERNAME=" + MYSQL.getUsername(),
                "DB_PASSWORD=" + MYSQL.getPassword(),
                "spring.main.banner-mode=off")
            .run("--server.port=0");
  }
}
