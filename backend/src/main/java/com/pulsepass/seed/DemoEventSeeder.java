package com.pulsepass.seed;

import com.pulsepass.event.EventRepository;
import com.pulsepass.event.EventService;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoEventSeeder {
  private static final String KEY = "demo-event-v1";
  private final JdbcTemplate jdbc;
  private final EventRepository repository;
  private final EventService events;

  public DemoEventSeeder(JdbcTemplate jdbc, EventRepository repository, EventService events) {
    this.jdbc = jdbc;
    this.repository = repository;
    this.events = events;
  }

  @Transactional
  public long seed() {
    jdbc.update(
        "INSERT INTO bootstrap_seed (seed_key) VALUES (?) ON DUPLICATE KEY UPDATE seed_key = seed_key",
        KEY);
    var existing =
        jdbc.queryForObject(
            "SELECT event_id FROM bootstrap_seed WHERE seed_key = ? FOR UPDATE", Long.class, KEY);
    if (existing != null) return existing;
    var now = repository.now();
    var event =
        events.create(
            new EventPatch(
                "PulsePass 演示活动",
                "仅用于本地合成数据演示",
                "演示会场",
                now.plusSeconds(172800),
                now.minusSeconds(3600),
                now.plusSeconds(86400)));
    events.addTicket(event.id(), new TicketPatch("普通票", 19900L, 50));
    events.addTicket(event.id(), new TicketPatch("VIP", 39900L, 10));
    events.publish(event.id());
    jdbc.update("UPDATE bootstrap_seed SET event_id = ? WHERE seed_key = ?", event.id(), KEY);
    return event.id();
  }
}
