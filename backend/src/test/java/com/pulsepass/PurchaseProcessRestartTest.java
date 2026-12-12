package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.support.ApplicationChild;
import com.pulsepass.support.LedgerProbe;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class PurchaseProcessRestartTest extends SecurityHttpTestSupport {
  @Test
  @Timeout(120)
  void i04ForcedExitAndNewJvmRestoreOriginalSessionAndSuccessfulReceipt() throws Exception {
    json = new ObjectMapper().findAndRegisterModules();
    var main =
        Path.of(
            PulsePassApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    var evidence = main.getParent().resolve("m3.4-process").resolve("run-" + UUID.randomUUID());
    var password = "synthetic-process-" + UUID.randomUUID();
    var dataSource =
        new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    var jdbc = new JdbcTemplate(dataSource);
    var ledger = new LedgerProbe(jdbc, new DataSourceTransactionManager(dataSource));
    Browser original = null;
    Browser restored = null;
    JsonNode receipt;
    long ticket;
    long firstPid;
    try {
      try (var first =
          ApplicationChild.start(
              evidence,
              "first",
              MYSQL.getJdbcUrl(),
              MYSQL.getUsername(),
              MYSQL.getPassword(),
              password,
              true)) {
        firstPid = first.pid();
        original = new Browser(first.port());
        assertThat(
                original
                    .form(
                        "/api/auth/login",
                        Map.of("username", "demo-user-1", "password", password),
                        true)
                    .statusCode())
            .isEqualTo(200);
        ticket = jdbc.queryForObject("SELECT MIN(id) FROM ticket_type", Long.class);
        var response =
            original.sendJson(
                "POST",
                "/api/orders",
                Map.of("ticketTypeId", ticket),
                true,
                Map.of("Idempotency-Key", "i04-original"));
        assertThat(response.statusCode()).isEqualTo(201);
        receipt = body(response);
        assertThat(receipt.path("ticketTypeId").asLong()).isEqualTo(ticket);
        assertThat(receipt.path("amountCent").asLong()).isEqualTo(19900);
        assertThat(receipt.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
            .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
            .isEqualTo("SUCCEEDED");
        first.crash();
        assertThat(first.alive()).isFalse();
      }
      var committed = ledger.read();
      committed.assertValid();
      assertThat(committed.ticket(ticket).available()).isEqualTo(49);
      try (var second =
          ApplicationChild.start(
              evidence,
              "second",
              MYSQL.getJdbcUrl(),
              MYSQL.getUsername(),
              MYSQL.getPassword(),
              password,
              false)) {
        assertThat(second.pid()).isNotEqualTo(firstPid);
        assertThat(ProcessHandle.of(firstPid).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        restored = new Browser(second.port());
        for (var cookie : original.cookies.getCookieStore().getCookies())
          restored.cookies.getCookieStore().add(URI.create("http://127.0.0.1"), cookie);
        var current = restored.get("/api/auth/me");
        assertThat(current.statusCode()).isEqualTo(200);
        assertThat(body(current).path("username").asText()).isEqualTo("demo-user-1");
        assertThat(body(current).path("role").asText()).isEqualTo("USER");
        assertThat(body(current).path("id").asLong())
            .isEqualTo(jdbc.queryForObject("SELECT user_id FROM purchase_order", Long.class));
        var replay =
            restored.sendJson(
                "POST",
                "/api/orders",
                Map.of("ticketTypeId", ticket),
                true,
                Map.of("Idempotency-Key", "i04-original"));
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.headers().firstValue("Idempotency-Replayed")).contains("true");
        assertThat(body(replay)).isEqualTo(receipt);
        var conflict =
            restored.sendJson(
                "POST",
                "/api/orders",
                Map.of("ticketTypeId", Long.MAX_VALUE),
                true,
                Map.of("Idempotency-Key", "i04-original"));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(body(conflict).path("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(ledger.read()).isEqualTo(committed);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
            .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT order_id FROM purchase_order", String.class))
            .isEqualTo(receipt.path("orderId").asText());
        assertThat(
                json.readTree(
                    jdbc.queryForObject(
                        "SELECT success_body FROM idempotency_request", String.class)))
            .isEqualTo(receipt);
        Files.writeString(
            evidence.resolve("result.json"),
            json.writeValueAsString(
                Map.of(
                    "scenario",
                    "I04",
                    "firstPid",
                    firstPid,
                    "secondPid",
                    second.pid(),
                    "oldProcessStopped",
                    true,
                    "restoredStatus",
                    200,
                    "conflictStatus",
                    409,
                    "available",
                    49,
                    "orderRows",
                    1)));
        System.out.printf(
            "I04 verified: firstPid=%d secondPid=%d oldProcessStopped=1 restoredStatus=200 conflictStatus=409 available=49 orderRows=1%n",
            firstPid, second.pid());
      }
    } finally {
      if (original != null) original.client.shutdownNow();
      if (restored != null) restored.client.shutdownNow();
    }
  }
}
