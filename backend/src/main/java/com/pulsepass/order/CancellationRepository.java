package com.pulsepass.order;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CancellationRepository {
    private final JdbcTemplate jdbc;
    public CancellationRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public record Inventory(int total, int available) {}
    public record LockedOrder(long userId, long activityId, long ticketTypeId, String status) {}
    public Optional<LocalDateTime> lockActivityStart(long id) {
        return jdbc.query("SELECT starts_at FROM activities WHERE id=? FOR SHARE",(r,n)->r.getObject(1,LocalDateTime.class),id).stream().findFirst();
    }
    public Optional<Inventory> lockInventory(long ticketId) {
        return jdbc.query("SELECT total,available FROM inventories WHERE ticket_type_id=? FOR UPDATE",(r,n)->new Inventory(r.getInt(1),r.getInt(2)),ticketId).stream().findFirst();
    }
    public Optional<LockedOrder> lockOrder(long id) {
        return jdbc.query("SELECT user_id,activity_id,ticket_type_id,status FROM orders WHERE id=? FOR UPDATE",(r,n)->new LockedOrder(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4)),id).stream().findFirst();
    }
    public LocalDateTime databaseUtcNow() { return jdbc.queryForObject("SELECT UTC_TIMESTAMP(3)",LocalDateTime.class); }
    public int cancelConfirmed(long id) { return jdbc.update("UPDATE orders SET status='CANCELLED' WHERE id=? AND status='CONFIRMED'",id); }
    public int restoreInventory(long ticketId) { return jdbc.update("UPDATE inventories SET available=available+1 WHERE ticket_type_id=? AND available<total",ticketId); }
}
