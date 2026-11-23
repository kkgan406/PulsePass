package com.pulsepass.activity;

import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class ActivityRepository {
    private final JdbcTemplate jdbc;
    public ActivityRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private final RowMapper<ActivityDto.View> mapper = (r, n) -> new ActivityDto.View(r.getLong("id"), r.getString("name"),
        r.getObject("starts_at", LocalDateTime.class).atOffset(ZoneOffset.UTC),
        r.getObject("sale_starts_at", LocalDateTime.class).atOffset(ZoneOffset.UTC),
        r.getObject("sale_ends_at", LocalDateTime.class).atOffset(ZoneOffset.UTC), r.getString("status"));
    public long insert(ActivityDto.Create a) {
        var key = new GeneratedKeyHolder();
        jdbc.update(c -> { var s = c.prepareStatement("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            s.setString(1,a.name()); s.setObject(2,a.startsAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
            s.setObject(3,a.saleStartsAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
            s.setObject(4,a.saleEndsAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()); s.setString(5,a.status()); return s; }, key);
        return key.getKey().longValue();
    }
    public Optional<ActivityDto.View> find(long id) { return jdbc.query("SELECT * FROM activities WHERE id=?", mapper, id).stream().findFirst(); }
    public List<ActivityDto.View> page(int size, long offset) { return jdbc.query("SELECT * FROM activities ORDER BY id ASC LIMIT ? OFFSET ?", mapper, size, offset); }
}
