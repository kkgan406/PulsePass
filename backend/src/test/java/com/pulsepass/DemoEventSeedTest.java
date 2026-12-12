package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.pulsepass.event.EventRepository;
import com.pulsepass.event.EventService;
import com.pulsepass.event.domain.EventStatus;
import com.pulsepass.event.domain.SalesStatus;
import com.pulsepass.seed.DemoEventSeeder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DemoEventSeedTest extends MySqlIntegrationTest {
  @Autowired private DemoEventSeeder seeder;
  @Autowired private EventRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @MockitoSpyBean private EventService events;

  @BeforeEach
  void clearIsolatedDemoData() {
    var exists =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'bootstrap_seed'",
            Integer.class);
    if (exists > 0) jdbc.update("DELETE FROM bootstrap_seed");
    jdbc.update("DELETE FROM ticket_type");
    jdbc.update("DELETE FROM activity_event");
  }

  @Test
  void freshSeedCreatesPublishedSaleWithTwoTicketTypesRelativeToDatabaseTime() {
    var before = repository.now();

    var id = seeder.seed();

    assertThat(id).isPositive();
    var view = events.publicDetail(id);
    assertThat(view.status()).isEqualTo(EventStatus.PUBLISHED);
    assertThat(view.salesStatus()).isEqualTo(SalesStatus.ON_SALE);
    assertThat(view.saleStartsAt()).isBefore(before);
    assertThat(view.saleEndsAt()).isAfter(before);
    assertThat(view.eventStartsAt()).isAfter(view.saleEndsAt());
    assertThat(view.ticketTypes()).hasSize(2);
    assertThat(view.ticketTypes())
        .allSatisfy(
            ticket -> {
              assertThat(ticket.availableStock()).isEqualTo(ticket.totalStock());
              assertThat(ticket.totalStock()).isPositive();
            });
  }

  @Test
  void repeatedSeedPreservesClosedStateScheduleAndExistingTickets() {
    var id = seeder.seed();
    assertThat(id).isPositive();
    events.close(id);
    var original = jdbc.queryForMap("SELECT * FROM activity_event WHERE id = ?", id);
    var tickets = jdbc.queryForList("SELECT * FROM ticket_type WHERE event_id = ? ORDER BY id", id);

    assertThat(seeder.seed()).isEqualTo(id);

    assertThat(jdbc.queryForMap("SELECT * FROM activity_event WHERE id = ?", id))
        .isEqualTo(original);
    assertThat(jdbc.queryForList("SELECT * FROM ticket_type WHERE event_id = ? ORDER BY id", id))
        .isEqualTo(tickets);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_event", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void initializationFailureRollsBackAllEventDataAndCanBeRetried() {
    doThrow(new IllegalStateException("synthetic-seed-failure"))
        .when(events)
        .addTicket(anyLong(), argThat(ticket -> ticket.name().equals("VIP")));

    assertThatThrownBy(seeder::seed).isInstanceOf(IllegalStateException.class);

    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM activity_event", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ticket_type", Integer.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bootstrap_seed", Integer.class)).isZero();
    reset(events);
    assertThat(seeder.seed()).isPositive();
  }
}
