package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EventPublicationHttpTest extends EventHttpTestSupport {
  @Test
  void publishingRequiresRealTicketAndClosingIsPersistentVisibleAndRepeatable() throws Exception {
    var admin = login("demo-admin");
    var id = createEvent(admin);
    var path = "/api/admin/events/" + id;
    var denied =
        admin.sendJson("POST", path + "/publish", Map.of("hasValidTicketType", true), true);
    assertThat(denied.statusCode()).isEqualTo(409);
    assertThat(body(denied).path("code").asText()).isEqualTo("NO_VALID_TICKET_TYPE");
    assertThat(admin.sendJson("POST", path + "/close", Map.of(), true).statusCode()).isEqualTo(409);
    addTicket(admin, id);

    var published = admin.sendJson("POST", path + "/publish", Map.of(), true);

    assertThat(published.statusCode()).isEqualTo(200);
    var publicView = browser().get("/api/events/" + id);
    assertThat(publicView.statusCode()).isEqualTo(200);
    assertThat(body(publicView).path("salesStatus").asText()).isEqualTo("ON_SALE");
    assertThat(body(publicView).path("purchasable").asBoolean()).isTrue();
    assertThat(body(publicView).path("ticketTypes").get(0).path("purchasable").asBoolean())
        .isTrue();
    assertThat(body(publicView).path("observedAt").asText()).isNotBlank();
    assertThat(admin.sendJson("POST", path + "/publish", Map.of(), true).statusCode())
        .isEqualTo(409);
    assertThat(admin.sendJson("POST", path + "/close", Map.of(), true).statusCode()).isEqualTo(200);
    assertThat(admin.sendJson("POST", path + "/close", Map.of(), true).statusCode()).isEqualTo(200);
    var closed = browser().get("/api/events/" + id);
    assertThat(closed.statusCode()).isEqualTo(200);
    assertThat(body(closed).path("salesStatus").asText()).isEqualTo("CLOSED");
    assertThat(body(closed).path("purchasable").asBoolean()).isFalse();
    assertThat(body(closed).path("ticketTypes").get(0).path("purchasable").asBoolean()).isFalse();
    assertThat(
            jdbc.queryForObject("SELECT status FROM activity_event WHERE id = ?", String.class, id))
        .isEqualTo("CLOSED");
    assertThat(admin.sendJson("POST", path + "/publish", Map.of(), true).statusCode())
        .isEqualTo(409);
  }

  @ParameterizedTest
  @ValueSource(strings = {"event-name", "sale-time", "new-ticket", "ticket-price", "ticket-stock"})
  void publishedConfigurationIsFrozenWithoutDatabaseChanges(String scenario) throws Exception {
    var admin = login("demo-admin");
    var id = createEvent(admin);
    var ticketId = addTicket(admin, id);
    var path = "/api/admin/events/" + id;
    assertThat(admin.sendJson("POST", path + "/publish", Map.of(), true).statusCode())
        .isEqualTo(200);
    var eventBefore = jdbc.queryForMap("SELECT * FROM activity_event WHERE id = ?", id);
    var ticketsBefore = jdbc.queryForList("SELECT * FROM ticket_type WHERE event_id = ?", id);

    var response =
        switch (scenario) {
          case "event-name" -> admin.sendJson("PATCH", path, Map.of("name", "Changed"), true);
          case "sale-time" ->
              admin.sendJson(
                  "PATCH", path, Map.of("saleStartsAt", Instant.now().plusSeconds(1000)), true);
          case "new-ticket" ->
              admin.sendJson(
                  "POST",
                  path + "/ticket-types",
                  Map.of("name", "New", "priceCent", 100, "totalStock", 2),
                  true);
          case "ticket-price" ->
              admin.sendJson(
                  "PATCH", path + "/ticket-types/" + ticketId, Map.of("priceCent", 999), true);
          case "ticket-stock" ->
              admin.sendJson(
                  "PATCH", path + "/ticket-types/" + ticketId, Map.of("totalStock", 999), true);
          default -> throw new AssertionError("Unknown case");
        };

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(body(response).path("code").asText()).isEqualTo("EVENT_FIELDS_FROZEN");
    assertThat(jdbc.queryForMap("SELECT * FROM activity_event WHERE id = ?", id))
        .isEqualTo(eventBefore);
    assertThat(jdbc.queryForList("SELECT * FROM ticket_type WHERE event_id = ?", id))
        .isEqualTo(ticketsBefore);
  }

  @Test
  void publicPaginationNeverIncludesDraftsAndAdminPaginationCanReadThem() throws Exception {
    var admin = login("demo-admin");
    var draft = createEvent(admin);
    var published = createEvent(admin);
    addTicket(admin, published);
    assertThat(
            admin
                .sendJson("POST", "/api/admin/events/" + published + "/publish", Map.of(), true)
                .statusCode())
        .isEqualTo(200);
    var closed = createEvent(admin);
    addTicket(admin, closed);
    assertThat(
            admin
                .sendJson("POST", "/api/admin/events/" + closed + "/publish", Map.of(), true)
                .statusCode())
        .isEqualTo(200);
    assertThat(
            admin
                .sendJson("POST", "/api/admin/events/" + closed + "/close", Map.of(), true)
                .statusCode())
        .isEqualTo(200);

    var first = browser().get("/api/events?page=0&size=1&status=DRAFT");
    var second = browser().get("/api/events?page=1&size=1");
    assertThat(first.statusCode()).isEqualTo(200);
    assertThat(body(first).path("totalElements").asLong()).isEqualTo(2);
    assertThat(body(first).path("items")).hasSize(1);
    assertThat(body(first).path("items").get(0).path("id").asLong()).isEqualTo(closed);
    assertThat(body(second).path("items").get(0).path("id").asLong()).isEqualTo(published);
    var adminPage = admin.get("/api/admin/events?page=0&size=100");
    assertThat(body(adminPage).path("totalElements").asLong()).isEqualTo(3);
    assertThat(body(adminPage).path("items").get(2).path("id").asLong()).isEqualTo(draft);
    assertThat(browser().get("/api/admin/events").statusCode()).isEqualTo(401);
    assertThat(login("demo-user-1").get("/api/admin/events").statusCode()).isEqualTo(403);
  }

  @ParameterizedTest
  @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=oops"})
  void paginationIsValidatedOnPublicApi(String query) throws Exception {
    var response = browser().get("/api/events?" + query);
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(body(response).path("requestId").asText()).isNotBlank();
  }

  @ParameterizedTest
  @ValueSource(strings = {"NOT_STARTED", "ENDED"})
  void salesStatusUsesServerTimeAndNeverAllowsPurchaseOutsideWindow(String expected)
      throws Exception {
    var admin = login("demo-admin");
    var fields = eventFields();
    var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    if (expected.equals("NOT_STARTED")) {
      fields.put("saleStartsAt", now.plusSeconds(3600));
      fields.put("saleEndsAt", now.plusSeconds(7200));
      fields.put("eventStartsAt", now.plusSeconds(10800));
    } else {
      fields.put("saleStartsAt", now.minusSeconds(7200));
      fields.put("saleEndsAt", now.minusSeconds(3600));
    }
    var created = admin.sendJson("POST", "/api/admin/events", fields, true);
    assertThat(created.statusCode()).isEqualTo(201);
    var id = body(created).path("id").asLong();
    addTicket(admin, id);
    assertThat(
            admin
                .sendJson("POST", "/api/admin/events/" + id + "/publish", Map.of(), true)
                .statusCode())
        .isEqualTo(200);

    var view = body(browser().get("/api/events/" + id));
    assertThat(view.path("salesStatus").asText()).isEqualTo(expected);
    assertThat(view.path("purchasable").asBoolean()).isFalse();
  }

  @Test
  void ticketEditCannotUseADifferentParentActivityLock() throws Exception {
    var admin = login("demo-admin");
    var first = createEvent(admin);
    var ticket = addTicket(admin, first);
    var second = createEvent(admin);

    assertThat(
            admin
                .sendJson(
                    "PATCH",
                    "/api/admin/events/" + second + "/ticket-types/" + ticket,
                    Map.of("priceCent", 999),
                    true)
                .statusCode())
        .isEqualTo(404);
    assertThat(
            jdbc.queryForObject(
                "SELECT price_cent FROM ticket_type WHERE id = ?", Long.class, ticket))
        .isEqualTo(100L);
  }

  @Test
  void publishAndCloseKeepRoleAndCsrfProtections() throws Exception {
    var admin = login("demo-admin");
    var id = createEvent(admin);
    addTicket(admin, id);
    var path = "/api/admin/events/" + id;
    assertThat(admin.sendJson("POST", path + "/publish", Map.of(), false).statusCode())
        .isEqualTo(403);
    assertThat(
            login("demo-user-1").sendJson("POST", path + "/publish", Map.of(), true).statusCode())
        .isEqualTo(403);
    assertThat(
            jdbc.queryForObject("SELECT status FROM activity_event WHERE id = ?", String.class, id))
        .isEqualTo("DRAFT");
  }

  private long addTicket(Browser admin, long eventId) throws Exception {
    var response =
        admin.sendJson(
            "POST",
            "/api/admin/events/" + eventId + "/ticket-types",
            Map.of("name", "General", "priceCent", 100, "totalStock", 10),
            true);
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("id").asLong();
  }
}
