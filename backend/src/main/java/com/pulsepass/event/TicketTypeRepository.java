package com.pulsepass.event;

import com.pulsepass.event.domain.EventRuleViolation;
import com.pulsepass.event.domain.TicketDefinition;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class TicketTypeRepository {
  private final NamedParameterJdbcTemplate jdbc;
  private static final RowMapper<StoredTicket> MAPPER =
      (row, index) ->
          new StoredTicket(
              row.getLong("id"),
              row.getLong("event_id"),
              new TicketDefinition(
                  row.getString("name"), row.getLong("price_cent"), row.getInt("total_stock")),
              row.getInt("available_stock"));

  public TicketTypeRepository(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public long create(long eventId, TicketDefinition definition) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        "INSERT INTO ticket_type (event_id, name, price_cent, total_stock, available_stock)"
            + " VALUES (:eventId, :name, :price, :stock, :stock)",
        values(eventId, definition),
        key,
        new String[] {"id"});
    if (key.getKey() == null) throw new IllegalStateException("Missing generated ticket key");
    return key.getKey().longValue();
  }

  public List<StoredTicket> list(long eventId) {
    return jdbc.query(
        "SELECT * FROM ticket_type WHERE event_id = :eventId ORDER BY id",
        new MapSqlParameterSource("eventId", eventId),
        MAPPER);
  }

  public StoredTicket lock(long eventId, long ticketId) {
    var rows =
        jdbc.query(
            "SELECT * FROM ticket_type WHERE event_id = :eventId AND id = :id FOR UPDATE",
            new MapSqlParameterSource("eventId", eventId).addValue("id", ticketId),
            MAPPER);
    if (rows.isEmpty()) throw new EventRuleViolation("TICKET_TYPE_NOT_FOUND", "票种不存在");
    return rows.getFirst();
  }

  public void update(long eventId, long ticketId, TicketDefinition definition) {
    jdbc.update(
        "UPDATE ticket_type SET name = :name, price_cent = :price, total_stock = :stock,"
            + " available_stock = :stock WHERE event_id = :eventId AND id = :id",
        values(eventId, definition).addValue("id", ticketId));
  }

  private MapSqlParameterSource values(long eventId, TicketDefinition definition) {
    return new MapSqlParameterSource("eventId", eventId)
        .addValue("name", definition.name())
        .addValue("price", definition.priceCent())
        .addValue("stock", definition.totalStock());
  }

  public record StoredTicket(
      long id, long eventId, TicketDefinition definition, int availableStock) {}
}
