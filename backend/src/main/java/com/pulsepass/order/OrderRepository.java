package com.pulsepass.order;

import java.math.BigDecimal;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class OrderRepository {
    private final JdbcTemplate jdbc;
    public OrderRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private final RowMapper<OrderResponse> mapper = (r,n) -> new OrderResponse(r.getLong("id"), r.getLong("activity_id"), r.getLong("ticket_type_id"), r.getLong("user_id"), r.getString("status"), r.getBigDecimal("price_snapshot"), r.getObject("created_at",LocalDateTime.class).atOffset(ZoneOffset.UTC));
    public boolean hasConfirmed(long userId, long activityId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM orders WHERE user_id=? AND activity_id=? AND active_order_marker=1)", Boolean.class,userId,activityId));
    }
    public long insert(long userId, long activityId, long ticketId, BigDecimal price) {
        var key = new GeneratedKeyHolder();
        jdbc.update(c -> { var s=c.prepareStatement("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,?,'CONFIRMED',UTC_TIMESTAMP(3))",Statement.RETURN_GENERATED_KEYS);
            s.setLong(1,userId); s.setLong(2,activityId); s.setLong(3,ticketId); s.setBigDecimal(4,price); return s; },key);
        return key.getKey().longValue();
    }
    public Optional<OrderResponse> find(long id) {
        return jdbc.query("SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot,created_at FROM orders WHERE id=?",mapper,id).stream().findFirst();
    }
    public java.util.List<OrderResponse> findForUser(long userId, int page) {
        return jdbc.query("SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot,created_at FROM orders WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT 50 OFFSET ?",mapper,userId,page*50);
    }
}
