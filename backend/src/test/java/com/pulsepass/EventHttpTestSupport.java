package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

abstract class EventHttpTestSupport extends SecurityHttpTestSupport {
  @Autowired protected JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;

  @BeforeEach
  void prepareIsolatedEventData() {
    if (tableExists("idempotency_request")) jdbc.update("DELETE FROM idempotency_request");
    if (tableExists("purchase_order")) jdbc.update("DELETE FROM purchase_order");
    if (tableExists("ticket_type")) jdbc.update("DELETE FROM ticket_type");
    if (tableExists("activity_event")) jdbc.update("DELETE FROM activity_event");
    jdbc.update("DELETE FROM app_user");
    seeder.seed(new SeedOptions("synthetic-event-password", 0));
  }

  protected Browser login(String username) throws Exception {
    var browser = browser();
    assertThat(
            browser
                .form(
                    "/api/auth/login",
                    Map.of("username", username, "password", "synthetic-event-password"),
                    true)
                .statusCode())
        .isEqualTo(200);
    return browser;
  }

  protected Map<String, Object> eventFields() {
    var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    return new HashMap<>(
        Map.of(
            "name",
            "Test event",
            "description",
            "Synthetic description",
            "location",
            "Test venue",
            "eventStartsAt",
            now.plusSeconds(7200),
            "saleStartsAt",
            now.minusSeconds(3600),
            "saleEndsAt",
            now.plusSeconds(3600)));
  }

  protected long createEvent(Browser admin) throws Exception {
    var response = admin.sendJson("POST", "/api/admin/events", eventFields(), true);
    assertThat(response.statusCode()).isEqualTo(201);
    return body(response).path("id").asLong();
  }

  private boolean tableExists(String name) {
    return jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
            Integer.class,
            name)
        > 0;
  }
}
