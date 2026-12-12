package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderQueryHttpTest extends OrderHttpTestSupport {
  @Test
  void ownerCanReadPersistedOrderWithSafeFieldsAndUtcTimestamps() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var receipt = purchased(user, ticket, "detail");
    var response = user.get("/api/orders/" + receipt.path("orderId").asText());
    assertThat(response.statusCode()).isEqualTo(200);
    var detail = body(response);
    assertThat(detail.path("orderId")).isEqualTo(receipt.path("orderId"));
    assertThat(detail.path("ticketTypeId").asLong()).isEqualTo(ticket);
    assertThat(detail.path("amountCent").asLong()).isEqualTo(19900);
    assertThat(detail.path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(detail.path("userId").asLong())
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT id FROM app_user WHERE username = 'demo-user-1'", Long.class));
    assertThat(detail.path("createdAt").asText()).endsWith("Z");
    assertThat(Instant.parse(detail.path("createdAt").asText())).isBeforeOrEqualTo(Instant.now());
    assertThat(detail.has("cancelledAt")).isTrue();
    assertThat(detail.path("cancelledAt").isNull()).isTrue();
    assertThat(response.body())
        .doesNotContain("password", "success_body", "request_key", "active_marker");
  }

  @Test
  void otherUsersAndMissingOrdersShareTheSameNotFoundContract() throws Exception {
    long ticket = ticket(3);
    var receipt = purchased(login("demo-user-1"), ticket, "private");
    var other = login("demo-user-2");
    error(other.get("/api/orders/" + receipt.path("orderId").asText()), 404, "ORDER_NOT_FOUND");
    error(other.get("/api/orders/ORD-missing"), 404, "ORDER_NOT_FOUND");
    invariant(ticket, 3, 1);
  }

  @Test
  void ownPaginationIncludesHistoryButNeverOtherUsersAndHasStableOrdering() throws Exception {
    var owner = login("demo-user-1");
    var older = purchased(owner, ticket(3), "older").path("orderId").asText();
    var newer = purchased(owner, ticket(3), "newer").path("orderId").asText();
    purchased(login("demo-user-2"), ticket(3), "other");
    jdbc.update(
        "UPDATE purchase_order SET created_at = '2026-01-01 00:00:00', status = 'CANCELLED', cancelled_at = '2026-01-02 00:00:00' WHERE order_id = ?",
        older);
    jdbc.update(
        "UPDATE ticket_type SET available_stock = total_stock WHERE id = (SELECT ticket_type_id FROM purchase_order WHERE order_id = ?)",
        older);

    var first = owner.get("/api/orders?page=0&size=1&userId=0");
    assertThat(first.statusCode()).isEqualTo(200);
    var page = body(first);
    assertThat(page.path("page").asInt()).isZero();
    assertThat(page.path("size").asInt()).isEqualTo(1);
    assertThat(page.path("totalElements").asLong()).isEqualTo(2);
    assertThat(page.path("items")).hasSize(1);
    assertThat(page.path("items").get(0).path("orderId").asText()).isEqualTo(newer);
    var second = body(owner.get("/api/orders?page=1&size=1"));
    assertThat(second.path("items").get(0).path("orderId").asText()).isEqualTo(older);
    assertThat(second.path("items").get(0).path("status").asText()).isEqualTo("CANCELLED");
    assertThat(second.path("items").get(0).path("cancelledAt").asText())
        .isEqualTo("2026-01-02T00:00:00Z");
    assertThat(body(owner.get("/api/orders?page=2147483647&size=100")).path("items")).isEmpty();
  }

  @Test
  void emptyHistoryHasDefaultPaginationAndNoForeignOrders() throws Exception {
    purchased(login("demo-user-1"), ticket(3), "foreign");
    var response = login("demo-user-2").get("/api/orders");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("items")).isEmpty();
    assertThat(body(response).path("page").asInt()).isZero();
    assertThat(body(response).path("size").asInt()).isEqualTo(20);
    assertThat(body(response).path("totalElements").asLong()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=oops", "page=2147483648"})
  void invalidPaginationIsSafe400(String query) throws Exception {
    var response = login("demo-user-1").get("/api/orders?" + query);
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(body(response).path("requestId").asText()).isNotBlank();
    assertThat(response.body()).doesNotContain("stackTrace");
  }

  @Test
  void listAndDetailRemainUserOnly() throws Exception {
    for (var path : new String[] {"/api/orders", "/api/orders/ORD-missing"}) {
      assertThat(browser().get(path).statusCode()).isEqualTo(401);
      assertThat(login("demo-admin").get(path).statusCode()).isEqualTo(403);
    }
  }
}
