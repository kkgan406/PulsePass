package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsepass.event.EventRepository;
import com.pulsepass.event.EventService;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import com.pulsepass.support.LedgerProbe;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

abstract class ConcurrentScenarioSupport extends EventHttpTestSupport {
  private final List<HttpClient> clients = new ArrayList<>();
  @Autowired private EventService events;
  @Autowired private EventRepository eventRepository;
  @Autowired private DemoAccountSeeder accountSeeder;
  @Autowired private PlatformTransactionManager transactions;

  protected Scenario scenario(String name, int stock, int secondStock) {
    var now = eventRepository.now();
    var event =
        events.create(
            new EventPatch(
                name,
                "Synthetic concurrency fixture",
                "Test venue",
                now.plusSeconds(7200),
                now.minusSeconds(3600),
                now.plusSeconds(3600)));
    long primary = events.addTicket(event.id(), new TicketPatch("Standard", 19900L, stock)).id();
    long secondary = events.addTicket(event.id(), new TicketPatch("VIP", 39900L, secondStock)).id();
    events.publish(event.id());
    return new Scenario(event.id(), primary, secondary);
  }

  protected void seedLoadUsers(int count) {
    accountSeeder.seed(new SeedOptions("synthetic-event-password", count));
  }

  protected PreparedUser readyUser(String username) throws Exception {
    var client = login(username);
    clients.add(client.client);
    var csrfResponse = client.get("/api/auth/csrf");
    assertThat(csrfResponse.statusCode()).isEqualTo(200);
    var csrf = body(csrfResponse);
    assertThat(csrf.path("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
    assertThat(csrf.path("token").asText()).isNotBlank();
    var me = client.get("/api/auth/me");
    assertThat(me.statusCode()).isEqualTo(200);
    long id = body(me).path("id").asLong();
    assertThat(id).isPositive();
    return new PreparedUser(client, id, csrf.path("token").asText());
  }

  @AfterEach
  void releasePreparedClients() {
    clients.forEach(HttpClient::shutdownNow);
    clients.clear();
  }

  protected LedgerProbe ledger() {
    return new LedgerProbe(jdbc, transactions);
  }

  protected record Scenario(long eventId, long primaryTicket, long secondaryTicket) {}

  protected final class PreparedUser {
    private final Browser client;
    private final long userId;
    private final String csrf;

    private PreparedUser(Browser client, long userId, String csrf) {
      this.client = client;
      this.userId = userId;
      this.csrf = csrf;
    }

    long userId() {
      return userId;
    }

    Callable<Reply> purchase(long ticketId, String key) {
      var headers = new HashMap<>(Map.of("X-CSRF-TOKEN", csrf));
      headers.put("Idempotency-Key", key);
      var immutableHeaders = Map.copyOf(headers);
      return () ->
          reply(
              client.sendJson(
                  "POST",
                  "/api/orders",
                  Map.of("ticketTypeId", ticketId),
                  false,
                  immutableHeaders));
    }

    Callable<Reply> cancel(String orderId) {
      return () ->
          reply(
              client.sendJson(
                  "POST",
                  "/api/orders/" + orderId + "/cancel",
                  Map.of(),
                  false,
                  Map.of("X-CSRF-TOKEN", csrf)));
    }
  }

  private Reply reply(HttpResponse<String> response) throws Exception {
    var data = body(response);
    assertThat(data.isObject()).as("HTTP response must be structured JSON").isTrue();
    if (response.statusCode() >= 400) {
      assertThat(data.path("code").asText()).isNotBlank();
      assertThat(data.path("requestId").asText()).isNotBlank();
      assertThat(response.headers().firstValue("X-Request-Id"))
          .contains(data.path("requestId").asText());
    }
    return new Reply(response.statusCode(), data);
  }

  protected record Reply(int status, JsonNode body) {
    String code() {
      return body.path("code").asText("SUCCESS");
    }

    String orderId() {
      return body.path("orderId").asText();
    }
  }
}
