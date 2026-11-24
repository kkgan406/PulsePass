package com.pulsepass;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@TestPropertySource(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration")
class PulsePassApplicationTests {
    @MockBean
    JdbcTemplate jdbcTemplate;
    @MockBean
    org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Test
    void contextLoadsWithoutDatabase() {
    }
}
