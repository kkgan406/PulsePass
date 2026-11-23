package com.pulsepass.ticket;

import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class TicketTypeRepository {
    private final JdbcTemplate jdbc;
    public TicketTypeRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private final RowMapper<TicketDto.View> mapper = (r,n) -> new TicketDto.View(r.getLong("id"),r.getLong("activity_id"),r.getString("name"),r.getBigDecimal("price"),r.getString("status"),r.getInt("total"),r.getInt("available"));
    private static final String SELECT = "SELECT t.id,t.activity_id,t.name,t.price,t.status,i.total,i.available FROM ticket_types t JOIN inventories i ON i.ticket_type_id=t.id ";
    public long insert(long activityId, TicketDto.Create input) {
        var key = new GeneratedKeyHolder();
        jdbc.update(c -> { var s=c.prepareStatement("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,?,?)",Statement.RETURN_GENERATED_KEYS);
            s.setLong(1,activityId); s.setString(2,input.name()); s.setBigDecimal(3,input.price()); s.setString(4,input.status()); return s; },key);
        return key.getKey().longValue();
    }
    public Optional<TicketDto.View> find(long id) { return jdbc.query(SELECT+"WHERE t.id=?",mapper,id).stream().findFirst(); }
    public List<TicketDto.View> list(long activityId) { return jdbc.query(SELECT+"WHERE t.activity_id=? ORDER BY t.id",mapper,activityId); }
}
