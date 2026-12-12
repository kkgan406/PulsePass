package com.pulsepass.event;

import com.pulsepass.event.domain.EventDraft;
import com.pulsepass.event.domain.EventRuleViolation;
import com.pulsepass.event.domain.EventSchedule;
import com.pulsepass.event.domain.EventStatus;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class EventRepository {
  private final NamedParameterJdbcTemplate jdbc;
  private static final RowMapper<StoredEvent> MAPPER =
      (row, index) ->
          new StoredEvent(
              row.getLong("id"),
              new EventDraft(
                  row.getString("name"),
                  row.getString("description"),
                  row.getString("location"),
                  new EventSchedule(
                      row.getObject("sale_starts_at", LocalDateTime.class)
                          .toInstant(ZoneOffset.UTC),
                      row.getObject("sale_ends_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                      row.getObject("event_starts_at", LocalDateTime.class)
                          .toInstant(ZoneOffset.UTC))),
              EventStatus.valueOf(row.getString("status")));

  public EventRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public long create(EventDraft draft) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        "INSERT INTO activity_event (name, description, location, event_starts_at, sale_starts_at,"
            + " sale_ends_at, status) VALUES (:name, :description, :location, :eventStart, :saleStart, :saleEnd, 'DRAFT')",
        values(draft),
        key,
        new String[] {"id"});
    if (key.getKey() == null) throw new IllegalStateException("Missing generated event key");
    return key.getKey().longValue();
  }

  public StoredEvent find(long id) {
    return require(id, false);
  }

  public StoredEvent lock(long id) {
    return require(id, true);
  }

  public StoredEvent findPublic(long id) {
    var rows =
        jdbc.query(
            "SELECT * FROM activity_event WHERE id = :id AND status IN ('PUBLISHED', 'CLOSED')",
            new MapSqlParameterSource("id", id),
            MAPPER);
    if (rows.isEmpty()) throw new EventRuleViolation("EVENT_NOT_FOUND", "活动不存在");
    return rows.getFirst();
  }

  public void setStatus(long id, EventStatus status) {
    jdbc.update(
        "UPDATE activity_event SET status = :status WHERE id = :id",
        new MapSqlParameterSource("id", id).addValue("status", status.name()));
  }

  public long count(boolean publicOnly) {
    return jdbc.getJdbcOperations()
        .queryForObject("SELECT COUNT(*) FROM activity_event" + visibility(publicOnly), Long.class);
  }

  public List<StoredEvent> page(boolean publicOnly, int size, long offset) {
    return jdbc.query(
        "SELECT * FROM activity_event"
            + visibility(publicOnly)
            + " ORDER BY id DESC LIMIT :size OFFSET :offset",
        new MapSqlParameterSource("size", size).addValue("offset", offset),
        MAPPER);
  }

  public Instant now() {
    return jdbc.getJdbcOperations()
        .queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class)
        .toInstant(ZoneOffset.UTC);
  }

  private String visibility(boolean publicOnly) {
    return publicOnly ? " WHERE status IN ('PUBLISHED', 'CLOSED')" : "";
  }

  public void update(long id, EventDraft draft) {
    jdbc.update(
        "UPDATE activity_event SET name = :name, description = :description, location = :location,"
            + " event_starts_at = :eventStart, sale_starts_at = :saleStart, sale_ends_at = :saleEnd WHERE id = :id",
        values(draft).addValue("id", id));
  }

  private StoredEvent require(long id, boolean locked) {
    var rows =
        jdbc.query(
            "SELECT * FROM activity_event WHERE id = :id" + (locked ? " FOR UPDATE" : ""),
            new MapSqlParameterSource("id", id),
            MAPPER);
    if (rows.isEmpty()) throw new EventRuleViolation("EVENT_NOT_FOUND", "活动不存在");
    return rows.getFirst();
  }

  private MapSqlParameterSource values(EventDraft draft) {
    var schedule = draft.schedule();
    return new MapSqlParameterSource()
        .addValue("name", draft.name())
        .addValue("description", draft.description())
        .addValue("location", draft.location())
        .addValue("eventStart", local(schedule.eventStartsAt()))
        .addValue("saleStart", local(schedule.saleStartsAt()))
        .addValue("saleEnd", local(schedule.saleEndsAt()));
  }

  private LocalDateTime local(Instant value) {
    return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
  }

  public record StoredEvent(long id, EventDraft draft, EventStatus status) {}
}
