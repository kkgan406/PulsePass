package com.pulsepass.diagnostics;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OrderStatisticsRepository {
  private static final String BASE =
      """
      SELECT t.event_id, e.name AS event_name, e.status AS event_status,
             t.id AS ticket_type_id, t.name AS ticket_name, t.total_stock, t.available_stock,
             COALESCE(o.confirmed_orders, 0) AS confirmed_orders,
             COALESCE(o.cancelled_orders, 0) AS cancelled_orders
      FROM ticket_type t JOIN activity_event e ON e.id = t.event_id
      LEFT JOIN (
        SELECT ticket_type_id,
               SUM(CASE WHEN status = 'CONFIRMED' THEN 1 ELSE 0 END) AS confirmed_orders,
               SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelled_orders
        FROM purchase_order GROUP BY ticket_type_id
      ) o ON o.ticket_type_id = t.id
      WHERE 1 = 1
      """;
  private final JdbcTemplate jdbc;

  public OrderStatisticsRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public Summary summary(StatisticsQuery query) {
    var selected = selection(query);
    return jdbc.queryForObject(
        """
        SELECT COUNT(*) AS ticket_types,
               COALESCE(SUM(total_stock), 0) AS total_stock,
               COALESCE(SUM(available_stock), 0) AS available_stock,
               COALESCE(SUM(confirmed_orders), 0) AS confirmed_orders,
               COALESCE(SUM(cancelled_orders), 0) AS cancelled_orders
        FROM (
        """
            + selected.sql()
            + ") selected_tickets",
        (row, index) ->
            new Summary(
                row.getLong("ticket_types"),
                new OrderStatistics.Totals(
                    row.getLong("total_stock"),
                    row.getLong("available_stock"),
                    row.getLong("confirmed_orders"),
                    row.getLong("cancelled_orders"))),
        selected.parameters().toArray());
  }

  public List<OrderStatistics.Ticket> page(StatisticsQuery query) {
    var selected = selection(query);
    var parameters = new ArrayList<>(selected.parameters());
    parameters.add(query.size());
    parameters.add(query.offset());
    return jdbc.query(
        selected.sql() + " ORDER BY t.event_id, t.id LIMIT ? OFFSET ?",
        (row, index) ->
            new OrderStatistics.Ticket(
                row.getLong("event_id"),
                row.getString("event_name"),
                row.getString("event_status"),
                row.getLong("ticket_type_id"),
                row.getString("ticket_name"),
                row.getLong("total_stock"),
                row.getLong("available_stock"),
                row.getLong("confirmed_orders"),
                row.getLong("cancelled_orders")),
        parameters.toArray());
  }

  private Selection selection(StatisticsQuery query) {
    var sql = new StringBuilder(BASE);
    var parameters = new ArrayList<Object>();
    if (query.eventId() != null) {
      sql.append(" AND t.event_id = ?");
      parameters.add(query.eventId());
    }
    if (query.ticketTypeId() != null) {
      sql.append(" AND t.id = ?");
      parameters.add(query.ticketTypeId());
    }
    return new Selection(sql.toString(), List.copyOf(parameters));
  }

  private record Selection(String sql, List<Object> parameters) {}

  public record Summary(long ticketTypes, OrderStatistics.Totals totals) {}
}
