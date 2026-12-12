package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderCancellationHttpTest extends OrderHttpTestSupport {
  @Test
  void cancellationCommitsStatusAndOneStockReturnAndLaterRepeatKeepsOriginalResult()
      throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var id = purchased(user, ticket, "cancel").path("orderId").asText();

    var first = cancel(user, id);

    assertThat(first.statusCode()).isEqualTo(200);
    var result = body(first);
    assertThat(result.path("orderId").asText()).isEqualTo(id);
    assertThat(result.path("status").asText()).isEqualTo("CANCELLED");
    assertThat(result.path("amountCent").asLong()).isEqualTo(19900);
    assertThat(Instant.parse(result.path("cancelledAt").asText()))
        .isAfterOrEqualTo(Instant.parse(result.path("createdAt").asText()));
    invariant(ticket, 3, 0);
    startEventInFixture();
    var retry = cancel(user, id);
    assertThat(retry.statusCode()).isEqualTo(200);
    assertThat(body(retry)).isEqualTo(result);
    assertThat(body(user.get("/api/orders/" + id))).isEqualTo(result);
    assertThat(body(user.get("/api/orders")).path("items").get(0)).isEqualTo(result);
    invariant(ticket, 3, 0);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void closedEventAndEndedSalesDoNotPreventCancellationBeforeEventStarts() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var id = purchased(user, ticket, "closed").path("orderId").asText();
    long event =
        jdbc.queryForObject("SELECT event_id FROM ticket_type WHERE id = ?", Long.class, ticket);
    events.close(event);
    jdbc.update("UPDATE activity_event SET sale_ends_at = UTC_TIMESTAMP(6) WHERE id = ?", event);
    assertThat(cancel(user, id).statusCode()).isEqualTo(200);
    invariant(ticket, 3, 0);
  }

  @Test
  void eventAlreadyStartedRejectsFirstCancellationWithoutChangingAnything() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var id = purchased(user, ticket, "late").path("orderId").asText();
    startEventInFixture();
    error(cancel(user, id), 409, "CANCELLATION_DEADLINE_PASSED");
    var current = body(user.get("/api/orders/" + id));
    assertThat(current.path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(current.path("cancelledAt").isNull()).isTrue();
    invariant(ticket, 3, 1);
  }

  @Test
  void otherUserCannotCancelAndSpoofedIdentityCannotChangeOwnership() throws Exception {
    long ticket = ticket(3);
    var id = purchased(login("demo-user-1"), ticket, "private").path("orderId").asText();
    var other = login("demo-user-2");
    var response =
        other.sendJson(
            "POST",
            "/api/orders/" + id + "/cancel",
            Map.of(
                "userId",
                jdbc.queryForObject("SELECT user_id FROM purchase_order", Long.class),
                "role",
                "ADMIN"),
            true);
    error(response, 404, "ORDER_NOT_FOUND");
    error(cancel(other, "ORD-missing"), 404, "ORDER_NOT_FOUND");
    invariant(ticket, 3, 1);
  }

  @Test
  void userRoleSessionAndCsrfAreRequiredForCancellation() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var id = purchased(user, ticket, "secure").path("orderId").asText();
    assertThat(cancel(browser(), id).statusCode()).isEqualTo(401);
    assertThat(cancel(login("demo-admin"), id).statusCode()).isEqualTo(403);
    assertThat(user.sendJson("POST", "/api/orders/" + id + "/cancel", Map.of(), false).statusCode())
        .isEqualTo(403);
    invariant(ticket, 3, 1);
  }

  @Test
  void repeatedCancelAndRepurchasePreserveHistoryAndOldSuccessKeys() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var original = purchased(user, ticket, "old");
    assertThat(cancel(user, original.path("orderId").asText()).statusCode()).isEqualTo(200);
    var oldReplay = buy(user, ticket, "old");
    assertThat(oldReplay.statusCode()).isEqualTo(200);
    assertThat(body(oldReplay)).isEqualTo(original);
    invariant(ticket, 3, 0);
    var second = purchased(user, ticket, "new");
    assertThat(second.path("orderId")).isNotEqualTo(original.path("orderId"));
    assertThat(cancel(user, second.path("orderId").asText()).statusCode()).isEqualTo(200);
    purchased(user, ticket, "third");
    invariant(ticket, 3, 1);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM purchase_order WHERE status = 'CANCELLED'", Integer.class))
        .isEqualTo(2);
    var page = body(user.get("/api/orders"));
    assertThat(page.path("totalElements").asInt()).isEqualTo(3);
    assertThat(page.path("items")).hasSize(3);
  }

  private HttpResponse<String> cancel(Browser user, String orderId) throws Exception {
    return user.sendJson("POST", "/api/orders/" + orderId + "/cancel", Map.of(), true);
  }

  private void startEventInFixture() {
    jdbc.update(
        "UPDATE activity_event SET sale_starts_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 3 HOUR), sale_ends_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 2 HOUR), event_starts_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 HOUR)");
  }
}
