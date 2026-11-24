package com.pulsepass.agent;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReadOnlyDatabaseIT {
    private HikariDataSource pool(String url) {
        var c = new HikariConfig(); c.setJdbcUrl(url); c.setUsername(System.getenv("PHASE5_RO_USER")); c.setPassword(System.getenv("PHASE5_RO_PASSWORD"));
        c.setMaximumPoolSize(2); c.setMinimumIdle(0); c.setReadOnly(true); c.setConnectionTimeout(1000); c.setValidationTimeout(1000);
        c.setInitializationFailTimeout(-1); c.addDataSourceProperty("connectTimeout", "1000"); c.addDataSourceProperty("socketTimeout", "1500");
        return new HikariDataSource(c);
    }
    @Test void actualQueryTimeoutAndConnectionRecovery() throws Exception {
        try (var dataSource = pool(System.getenv("TEST_DB_URL"))) {
            long start = System.nanoTime();
            try (var c = dataSource.getConnection(); var s = c.prepareStatement("SELECT SLEEP(5)")) {
                s.setQueryTimeout(1);
                assertThrows(SQLException.class, s::executeQuery);
            }
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(ms < 4500, "query should be bounded: " + ms);
            assertEquals(0, dataSource.getHikariPoolMXBean().getActiveConnections());
            try (var c = dataSource.getConnection()) { assertTrue(c.isValid(1)); }
            System.out.println("PHASE50 JDBC sleep_timeout_ms=" + ms + " active_after=0 recovered=true");
        }
    }
    @Test void unavailableEndpointDoesNotPreventSubsequentRealConnection() throws Exception {
        var context = new ToolContext(UUID.randomUUID(), null, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
        var window = new ToolArgumentValidator.Window(Instant.now().minusSeconds(60), Instant.now());
        try (var down = pool("jdbc:mysql://127.0.0.1:1/pulsepass_test"); var up = pool(System.getenv("TEST_DB_URL"))) {
            var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            assertEquals(ToolStatus.UNAVAILABLE, new OperationalDiagnosticService(null, down, registry).orders(window, context).status());
            assertEquals(ToolStatus.OK, new OperationalDiagnosticService(null, up, registry).orders(window, context).status());
        }
        System.out.println("PHASE50 isolated_unlistening_endpoint=UNAVAILABLE reachable_endpoint=OK");
    }
}
