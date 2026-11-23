package com.pulsepass.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PurchaseRepository {
    private final JdbcTemplate jdbc;
    public PurchaseRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Activity(long id, String status, LocalDateTime saleStartsAt, LocalDateTime saleEndsAt) {}
    public record Ticket(long activityId, String status, BigDecimal price) {}
    public boolean userExists(long id) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=?)",Boolean.class,id)); }
    public Optional<Long> activityIdForTicket(long ticketId) {
        return jdbc.query("SELECT activity_id FROM ticket_types WHERE id=?",(r,n)->r.getLong(1),ticketId).stream().findFirst();
    }
    public Optional<Activity> lockActivity(long id) {
        return jdbc.query("SELECT id,status,sale_starts_at,sale_ends_at FROM activities WHERE id=? FOR SHARE",(r,n)->new Activity(r.getLong("id"),r.getString("status"),r.getObject("sale_starts_at",LocalDateTime.class),r.getObject("sale_ends_at",LocalDateTime.class)),id).stream().findFirst();
    }
    public Optional<Ticket> lockTicket(long id) {
        return jdbc.query("SELECT activity_id,status,price FROM ticket_types WHERE id=? FOR SHARE",(r,n)->new Ticket(r.getLong("activity_id"),r.getString("status"),r.getBigDecimal("price")),id).stream().findFirst();
    }
    public LocalDateTime databaseUtcNow() { return jdbc.queryForObject("SELECT UTC_TIMESTAMP(3)",LocalDateTime.class); }
    public int decrement(long ticketId) { return jdbc.update("UPDATE inventories SET available=available-1 WHERE ticket_type_id=? AND available>0",ticketId); }
    public boolean inventoryExists(long ticketId) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM inventories WHERE ticket_type_id=?)",Boolean.class,ticketId)); }
}
