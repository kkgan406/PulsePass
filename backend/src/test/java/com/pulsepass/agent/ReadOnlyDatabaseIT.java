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
    @Test void sameDatabasePathFailsAndRecoversThroughControlledProxy() throws Exception {
        try (var proxy = new SwitchableProxy(3308); var dataSource = pool("jdbc:mysql://127.0.0.1:" + proxy.port() + "/pulsepass_test")) {
            var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            registry.counter("pulsepass.purchase.results", "result", "created").increment();
            var service = new OperationalDiagnosticService(null, dataSource, registry);
            var window = new ToolArgumentValidator.Window(Instant.now().minusSeconds(60), Instant.now());
            assertEquals(ToolStatus.OK, service.orders(window, deadline()).status());
            proxy.setBlocked(true);
            assertEquals(ToolStatus.UNAVAILABLE, service.orders(window, deadline()).status());
            var diagnosis = service.diagnostics(window, deadline());
            assertEquals(ToolStatus.PARTIAL, diagnosis.status());
            assertTrue(((java.util.List<?>) ((java.util.Map<?, ?>) diagnosis.data()).get("facts")).size() >= 1);
            proxy.setBlocked(false);
            ToolStatus recovered = ToolStatus.UNAVAILABLE;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
            while (System.nanoTime() < until && recovered != ToolStatus.OK) {
                recovered = service.orders(window, deadline()).status();
                if (recovered != ToolStatus.OK) Thread.sleep(200);
            }
            assertEquals(ToolStatus.OK, recovered);
            assertEquals(0, dataSource.getHikariPoolMXBean().getActiveConnections());
            System.out.println("PHASE50R proxy_target=127.0.0.1:3308 same_pool=true before=OK path_blocked=UNAVAILABLE diagnostic=PARTIAL restored=OK active=0");
        }
    }
    @Test void repeatedRealTimeoutsReleaseServerQueries() throws Exception {
        try (var dataSource = pool(System.getenv("TEST_DB_URL"))) {
            for (int i = 0; i < 3; i++) {
                long start = System.nanoTime();
                try (var c = dataSource.getConnection(); var s = c.prepareStatement("SELECT SLEEP(5) /* phase50r_probe */")) {
                    s.setQueryTimeout(1); assertThrows(SQLException.class, s::executeQuery);
                }
                long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                int running = 0;
                try (var c = dataSource.getConnection(); var s = c.createStatement(); var rows = s.executeQuery("SHOW FULL PROCESSLIST")) {
                    while (rows.next()) { String sql = rows.getString("Info"); if (sql != null && sql.contains("phase50r_probe")) running++; }
                }
                assertEquals(0, running, "server query must be gone");
                assertEquals(0, dataSource.getHikariPoolMXBean().getActiveConnections());
                assertEquals(0, dataSource.getHikariPoolMXBean().getThreadsAwaitingConnection());
                System.out.printf("PHASE50R timeout_round=%d elapsed_ms=%d server_queries=%d active=0 pending=0%n", i + 1, millis, running);
            }
            try (var c = dataSource.getConnection()) { assertTrue(c.isValid(1)); }
        }
    }
    private static ToolContext deadline() { return new ToolContext(UUID.randomUUID(), null, System.nanoTime() + TimeUnit.SECONDS.toNanos(5)); }
    /** Test-only loopback relay. Blocking closes existing paths and rejects new ones. */
    static final class SwitchableProxy implements AutoCloseable {
        final java.net.ServerSocket server;
        final java.util.concurrent.ExecutorService threads = java.util.concurrent.Executors.newCachedThreadPool();
        final java.util.Set<java.net.Socket> sockets = java.util.concurrent.ConcurrentHashMap.newKeySet();
        volatile boolean blocked;
        SwitchableProxy(int target) throws Exception {
            server = new java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
            threads.submit(() -> {
                while (!server.isClosed()) try {
                    var client = server.accept();
                    if (blocked) { client.close(); continue; }
                    var remote = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), target);
                    sockets.add(client); sockets.add(remote);
                    threads.submit(() -> relay(client, remote)); threads.submit(() -> relay(remote, client));
                } catch (java.io.IOException e) { if (!server.isClosed()) throw new RuntimeException(e); }
            });
        }
        int port() { return server.getLocalPort(); }
        void setBlocked(boolean value) { blocked = value; if (value) for (var socket : sockets) try { socket.close(); } catch (java.io.IOException ignored) { } }
        void relay(java.net.Socket a, java.net.Socket b) {
            try { a.getInputStream().transferTo(b.getOutputStream()); } catch (java.io.IOException ignored) { }
            finally { try { a.close(); b.close(); } catch (java.io.IOException ignored) { } sockets.remove(a); sockets.remove(b); }
        }
        public void close() throws Exception { server.close(); setBlocked(true); threads.shutdownNow(); threads.awaitTermination(5, TimeUnit.SECONDS); }
    }
}
