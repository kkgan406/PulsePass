package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsepass.event.EventService;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;

abstract class OrderHttpTestSupport extends EventHttpTestSupport {
  @Autowired protected EventService events;

  protected long ticket(int stock) {
    var now = Instant.now();
    long event =
        events
            .create(
                new EventPatch(
                    "Order test",
                    "Synthetic",
                    "Venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    long ticket = events.addTicket(event, new TicketPatch("Ticket", 19900L, stock)).id();
    events.publish(event);
    return ticket;
  }

  protected HttpResponse<String> buy(Browser user, long ticket, String key) throws Exception {
    return user.sendJson(
        "POST",
        "/api/orders",
        Map.of("ticketTypeId", ticket),
        true,
        Map.of("Idempotency-Key", key));
  }

  protected JsonNode purchased(Browser user, long ticket, String key) throws Exception {
    var response = buy(user, ticket, key);
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response);
  }

  protected void error(HttpResponse<String> response, int status, String code) throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(body(response).path("code").asText()).isEqualTo(code);
    assertThat(response.headers().firstValue("X-Request-Id"))
        .contains(body(response).path("requestId").asText());
    assertThat(response.body()).doesNotContain("jdbc:", "stackTrace", "SQLException");
  }

  protected void invariant(long ticket, int total, int confirmed) {
    var row =
        jdbc.queryForMap(
            "SELECT total_stock, available_stock, (SELECT COUNT(*) FROM purchase_order WHERE ticket_type_id = t.id AND status = 'CONFIRMED') confirmed FROM ticket_type t WHERE id = ?",
            ticket);
    assertThat(((Number) row.get("total_stock")).intValue()).isEqualTo(total);
    assertThat(((Number) row.get("available_stock")).intValue())
        .isEqualTo(total - confirmed)
        .isBetween(0, total);
    assertThat(((Number) row.get("confirmed")).intValue()).isEqualTo(confirmed);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT user_id, ticket_type_id FROM purchase_order WHERE status = 'CONFIRMED' GROUP BY user_id, ticket_type_id HAVING COUNT(*) > 1) duplicates",
                Integer.class))
        .isZero();
  }
}
