package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EventDraftHttpTest extends EventHttpTestSupport {
  @Test
  void adminCreatesPersistentDraftAndOnlyAdminReadCanSeeIt() throws Exception {
    var admin = login("demo-admin");
    var response = admin.sendJson("POST", "/api/admin/events", eventFields(), true);

    assertThat(response.statusCode()).isEqualTo(201);
    var id = body(response).path("id").asLong();
    assertThat(id).isPositive();
    assertThat(body(response).path("status").asText()).isEqualTo("DRAFT");
    assertThat(
            jdbc.queryForObject("SELECT status FROM activity_event WHERE id = ?", String.class, id))
        .isEqualTo("DRAFT");
    assertThat(admin.get("/api/admin/events/" + id).statusCode()).isEqualTo(200);
    assertThat(browser().get("/api/events/" + id).statusCode()).isEqualTo(404);
    assertThat(admin.get("/api/events/" + id).statusCode()).isEqualTo(404);
  }

  @Test
  void partialDraftEditPreservesOtherFieldsAndRejectedEditLeavesDatabaseUnchanged()
      throws Exception {
    var admin = login("demo-admin");
    var id = createEvent(admin);
    var original = body(admin.get("/api/admin/events/" + id));

    var response =
        admin.sendJson("PATCH", "/api/admin/events/" + id, Map.of("name", "Updated"), true);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("name").asText()).isEqualTo("Updated");
    assertThat(body(response).path("saleStartsAt")).isEqualTo(original.path("saleStartsAt"));
    var invalid = admin.sendJson("PATCH", "/api/admin/events/" + id, Map.of("name", " "), true);
    assertThat(invalid.statusCode()).isEqualTo(400);
    assertThat(body(invalid).path("code").asText()).isEqualTo("INVALID_EVENT_FIELDS");
    assertThat(
            jdbc.queryForObject("SELECT name FROM activity_event WHERE id = ?", String.class, id))
        .isEqualTo("Updated");
  }

  @ParameterizedTest
  @ValueSource(strings = {"blank-name", "missing-time", "reversed-time", "unknown-state"})
  void invalidCreateHasNoPersistentSideEffect(String scenario) throws Exception {
    var fields = eventFields();
    switch (scenario) {
      case "blank-name" -> fields.put("name", " ");
      case "missing-time" -> fields.remove("saleStartsAt");
      case "reversed-time" -> fields.put("saleEndsAt", fields.get("saleStartsAt"));
      case "unknown-state" -> fields.put("status", "PUBLISHED");
      default -> throw new AssertionError("Unknown case");
    }

    var response = login("demo-admin").sendJson("POST", "/api/admin/events", fields, true);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(body(response).path("requestId").asText()).isNotBlank();
    assertThat(response.headers().firstValue("X-Request-Id"))
        .hasValue(body(response).path("requestId").asText());
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_event", Integer.class)).isZero();
  }

  @Test
  void unauthorizedOrCsrfRejectedRequestsCannotCreateEvents() throws Exception {
    assertThat(browser().sendJson("POST", "/api/admin/events", eventFields(), true).statusCode())
        .isEqualTo(401);
    assertThat(
            login("demo-user-1")
                .sendJson("POST", "/api/admin/events", eventFields(), true)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            login("demo-admin")
                .sendJson("POST", "/api/admin/events", eventFields(), false)
                .statusCode())
        .isEqualTo(403);
  }

  @Test
  void missingEventAndInvalidPathAreSafeErrors() throws Exception {
    var admin = login("demo-admin");
    var missing = admin.get("/api/admin/events/999999");

    assertThat(missing.statusCode()).isEqualTo(404);
    assertThat(body(missing).path("code").asText()).isEqualTo("EVENT_NOT_FOUND");
    assertThat(admin.get("/api/admin/events/not-a-number").statusCode()).isEqualTo(400);
    assertThat(missing.body()).doesNotContain("SQLException", "stackTrace", "jdbc:mysql");
  }
}
