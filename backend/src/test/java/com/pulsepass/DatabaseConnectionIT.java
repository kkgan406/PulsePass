package com.pulsepass;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class DatabaseConnectionIT {
    private final JdbcTemplate jdbc;

    DatabaseConnectionIT(@org.springframework.beans.factory.annotation.Autowired JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Test
    void executesSelectOne() {
        assertEquals(1, jdbc.queryForObject("SELECT 1", Integer.class));
    }
}
