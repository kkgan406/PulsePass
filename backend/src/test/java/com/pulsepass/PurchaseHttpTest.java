package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PurchaseHttpTest extends EventHttpTestSupport {
  @Test
  void successCommitsServerPricedOrderStockAndHistoricalResponse() throws Exception {
    long ticket = ticket(true, 3);
    var user = login("demo-user-1");

    var first = buy(user, ticket, "purchase-1");

    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(first.headers().firstValue("Idempotency-Replayed")).contains("false");
    assertThat(body(first).path("ticketTypeId").asLong()).isEqualTo(ticket);
    assertThat(body(first).path("status").asText()).isEqualTo("CONFIRMED");
    assertThat(body(first).path("amountCent").asLong()).isEqualTo(19900);
    assertThat(body(first).path("orderId").asText()).startsWith("ORD-");
    assertThat(jdbc.queryForObject("SELECT user_id FROM purchase_order", Long.class))
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT id FROM app_user WHERE username = 'demo-user-1'", Long.class));
    assertThat(jdbc.queryForObject("SELECT amount_cent FROM purchase_order", Long.class))
        .isEqualTo(19900);
    assertThat(stock(ticket)).isEqualTo(2);

    // The client intentionally discards its first result and retries the original intent.
    var retry = buy(user, ticket, "purchase-1");
    assertThat(retry.statusCode()).isEqualTo(200);
    assertThat(retry.headers().firstValue("Idempotency-Replayed")).contains("true");
    assertThat(body(retry)).isEqualTo(body(first));
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
    assertThat(stock(ticket)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("SUCCEEDED");
  }

  @Test
  void newKeyStillEnforcesLimitButSameKeyIsIsolatedBetweenUsers() throws Exception {
    long ticket = ticket(true, 3);
    var user = login("demo-user-1");
    assertThat(buy(user, ticket, "shared").statusCode()).isEqualTo(201);
    error(buy(user, ticket, "new-key"), 409, "LIMIT_REACHED");
    assertThat(buy(login("demo-user-2"), ticket, "shared").statusCode()).isEqualTo(201);
    assertThat(stock(ticket)).isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void failedBusinessRequestRetainsBindingAndRejectsDifferentParameter() throws Exception {
    long ticket = ticket(true, 3);
    var user = login("demo-user-1");
    error(buy(user, Long.MAX_VALUE, "failed"), 404, "TICKET_TYPE_NOT_FOUND");
    error(buy(user, ticket, "failed"), 409, "IDEMPOTENCY_CONFLICT");
    error(buy(user, Long.MAX_VALUE, "failed"), 404, "TICKET_TYPE_NOT_FOUND");
    assertThat(jdbc.queryForObject("SELECT state FROM idempotency_request", String.class))
        .isEqualTo("BOUND");
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class)).isZero();
    assertThat(stock(ticket)).isEqualTo(3);
  }

  @Test
  void sameUserCanBuyDifferentTicketTypesAndSuccessfulKeyCannotChangeTicket() throws Exception {
    long one = ticket(true, 2);
    long two = ticket(true, 2);
    var user = login("demo-user-1");
    assertThat(buy(user, one, "one").statusCode()).isEqualTo(201);
    error(buy(user, two, "one"), 409, "IDEMPOTENCY_CONFLICT");
    assertThat(buy(user, two, "two").statusCode()).isEqualTo(201);
    assertThat(stock(one)).isEqualTo(1);
    assertThat(stock(two)).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"DRAFT", "CLOSED", "FUTURE", "ENDED"})
  void stateAndLockedDatabaseTimeControlPurchase(String state) throws Exception {
    long ticket = ticket(!state.equals("DRAFT"), 2);
    if (state.equals("CLOSED")) jdbc.update("UPDATE activity_event SET status = 'CLOSED'");
    if (state.equals("FUTURE"))
      jdbc.update(
          "UPDATE activity_event SET sale_starts_at = DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 10 MINUTE)");
    if (state.equals("ENDED"))
      jdbc.update("UPDATE activity_event SET sale_ends_at = UTC_TIMESTAMP(6)");
    error(buy(login("demo-user-1"), ticket, "state"), 409, "EVENT_NOT_ON_SALE");
    assertThat(stock(ticket)).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class)).isZero();
  }

  @Test
  void soldOutRejectsSecondUserWithoutPartialWrites() throws Exception {
    long ticket = ticket(true, 1);
    assertThat(buy(login("demo-user-1"), ticket, "one").statusCode()).isEqualTo(201);
    error(buy(login("demo-user-2"), ticket, "two"), 409, "OUT_OF_STOCK");
    assertThat(stock(ticket)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void invalidInputAndSecurityRejectionCannotBindOrWrite() throws Exception {
    long ticket = ticket(true, 2);
    var user = login("demo-user-1");
    error(
        user.sendJson("POST", "/api/orders", Map.of("ticketTypeId", ticket), true),
        400,
        "INVALID_IDEMPOTENCY_KEY");
    error(buy(user, ticket, "invalid/key"), 400, "INVALID_IDEMPOTENCY_KEY");
    for (var payload :
        new Object[] {
          Map.of(),
          Map.of("ticketTypeId", -1),
          Map.of("ticketTypeId", "1"),
          Map.of("ticketTypeId", 1.5),
          Map.of("ticketTypeId", ticket, "amountCent", 1),
          Map.of("ticketTypeId", ticket, "userId", 1),
          Map.of("ticketTypeId", ticket, "role", "ADMIN")
        }) {
      assertThat(
              user.sendJson(
                      "POST", "/api/orders", payload, true, Map.of("Idempotency-Key", "invalid"))
                  .statusCode())
          .isEqualTo(400);
    }
    assertThat(buy(browser(), ticket, "anonymous").statusCode()).isEqualTo(401);
    assertThat(buy(login("demo-admin"), ticket, "admin").statusCode()).isEqualTo(403);
    assertThat(
            user.sendJson(
                    "POST",
                    "/api/orders",
                    Map.of("ticketTypeId", ticket),
                    false,
                    Map.of("Idempotency-Key", "csrf"))
                .statusCode())
        .isEqualTo(403);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_request", Integer.class))
        .isZero();
    assertThat(stock(ticket)).isEqualTo(2);
  }

  private long ticket(boolean published, int stock) throws Exception {
    var admin = login("demo-admin");
    long event = createEvent(admin);
    var response =
        admin.sendJson(
            "POST",
            "/api/admin/events/" + event + "/ticket-types",
            Map.of("name", "普通票", "priceCent", 19900, "totalStock", stock),
            true);
    assertThat(response.statusCode()).isEqualTo(201);
    long id = body(response).path("id").asLong();
    if (published)
      assertThat(
              admin
                  .sendJson("POST", "/api/admin/events/" + event + "/publish", Map.of(), true)
                  .statusCode())
          .isEqualTo(200);
    return id;
  }

  private HttpResponse<String> buy(Browser user, long ticket, String key) throws Exception {
    return user.sendJson(
        "POST",
        "/api/orders",
        Map.of("ticketTypeId", ticket),
        true,
        Map.of("Idempotency-Key", key));
  }

  private int stock(long ticket) {
    return jdbc.queryForObject(
        "SELECT available_stock FROM ticket_type WHERE id = ?", Integer.class, ticket);
  }

  private void error(HttpResponse<String> response, int status, String code) throws Exception {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(body(response).path("code").asText()).isEqualTo(code);
    assertThat(response.headers().firstValue("X-Request-Id"))
        .contains(body(response).path("requestId").asText());
    assertThat(response.body()).doesNotContain("SQLException", "jdbc:", "stackTrace");
  }
}
