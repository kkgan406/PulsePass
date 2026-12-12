package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TicketConfigurationHttpTest extends EventHttpTestSupport {
  @Test
  void createsIndependentTicketTypesAndDraftEditKeepsAvailableStockEqualToTotal() throws Exception {
    var admin = login("demo-admin");
    var eventId = createEvent(admin);
    var base = "/api/admin/events/" + eventId + "/ticket-types";
    var first =
        admin.sendJson(
            "POST", base, Map.of("name", "General", "priceCent", 0, "totalStock", 50), true);
    assertThat(first.statusCode()).isEqualTo(201);
    var ticketId = body(first).path("id").asLong();
    var second =
        admin.sendJson(
            "POST",
            base,
            Map.of("name", "VIP", "priceCent", 1234567890123L, "totalStock", 5),
            true);
    assertThat(second.statusCode()).isEqualTo(201);
    assertThat(body(second).path("priceCent").asLong()).isEqualTo(1234567890123L);

    var edited =
        admin.sendJson(
            "PATCH", base + "/" + ticketId, Map.of("totalStock", 80, "priceCent", 19900), true);

    assertThat(edited.statusCode()).isEqualTo(200);
    assertThat(body(edited).path("availableStock").asInt()).isEqualTo(80);
    assertThat(body(edited).path("name").asText()).isEqualTo("General");
    assertThat(
            jdbc.queryForMap(
                "SELECT total_stock, available_stock FROM ticket_type WHERE id = ?", ticketId))
        .containsEntry("total_stock", 80)
        .containsEntry("available_stock", 80);
    assertThat(
            jdbc.queryForObject(
                "SELECT available_stock FROM ticket_type WHERE id = ?",
                Integer.class,
                body(second).path("id").asLong()))
        .isEqualTo(5);
    assertThat(body(admin.get("/api/admin/events/" + eventId)).path("ticketTypes")).hasSize(2);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "negative-price",
        "zero-stock",
        "float-price",
        "float-stock",
        "string-price",
        "unknown-stock",
        "blank-name"
      })
  void rejectsInvalidTicketPayloadWithoutInsertingRows(String scenario) throws Exception {
    var admin = login("demo-admin");
    var eventId = createEvent(admin);
    var fields =
        new java.util.HashMap<String, Object>(
            Map.of("name", "General", "priceCent", 100, "totalStock", 10));
    switch (scenario) {
      case "negative-price" -> fields.put("priceCent", -1);
      case "zero-stock" -> fields.put("totalStock", 0);
      case "float-price" -> fields.put("priceCent", 1.5);
      case "float-stock" -> fields.put("totalStock", 1.5);
      case "string-price" -> fields.put("priceCent", "100");
      case "unknown-stock" -> fields.put("availableStock", 999);
      case "blank-name" -> fields.put("name", " ");
      default -> throw new AssertionError("Unknown case");
    }

    var response =
        admin.sendJson("POST", "/api/admin/events/" + eventId + "/ticket-types", fields, true);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ticket_type", Integer.class)).isZero();
  }

  @Test
  void missingParentOrTicketCannotBeConfigured() throws Exception {
    var admin = login("demo-admin");
    var eventId = createEvent(admin);
    assertThat(
            admin
                .sendJson(
                    "POST",
                    "/api/admin/events/999999/ticket-types",
                    Map.of("name", "General", "priceCent", 100, "totalStock", 10),
                    true)
                .statusCode())
        .isEqualTo(404);
    assertThat(
            admin
                .sendJson(
                    "PATCH",
                    "/api/admin/events/" + eventId + "/ticket-types/999999",
                    Map.of("name", "Updated"),
                    true)
                .statusCode())
        .isEqualTo(404);
  }

  @Test
  void databaseConstraintsRejectInvalidInventoryAndMissingParent() throws Exception {
    var admin = login("demo-admin");
    var eventId = createEvent(admin);
    var response =
        admin.sendJson(
            "POST",
            "/api/admin/events/" + eventId + "/ticket-types",
            Map.of("name", "General", "priceCent", 100, "totalStock", 10),
            true);
    assertThat(response.statusCode()).isEqualTo(201);
    var ticketId = body(response).path("id").asLong();

    assertThatThrownBy(
            () -> jdbc.update("UPDATE ticket_type SET available_stock = -1 WHERE id = ?", ticketId))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE ticket_type SET available_stock = total_stock + 1 WHERE id = ?",
                    ticketId))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () -> jdbc.update("UPDATE ticket_type SET event_id = 999999 WHERE id = ?", ticketId))
        .isInstanceOf(DataAccessException.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT available_stock FROM ticket_type WHERE id = ?", Integer.class, ticketId))
        .isEqualTo(10);
  }
}
