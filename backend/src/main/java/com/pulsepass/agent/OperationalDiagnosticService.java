package com.pulsepass.agent;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;

/** Fixed observations only. No caller-supplied SQL, table names or meter names. */
public final class OperationalDiagnosticService {
    private final DataSource business;
    private final DataSource orders;
    private final MeterRegistry meters;
    private final Duration sqlTimeout;
    public OperationalDiagnosticService(DataSource business, DataSource orders, MeterRegistry meters) {
        this(business, orders, meters, Duration.ofSeconds(1));
    }
    public OperationalDiagnosticService(DataSource business, DataSource orders, MeterRegistry meters, Duration sqlTimeout) {
        this.business = business; this.orders = orders; this.meters = meters;
        this.sqlTimeout = sqlTimeout;
    }
    private ToolResult result(String name, ToolStatus status, String source, String scope, Object data, List<String> limits) {
        return new ToolResult(UUID.randomUUID(), name, status, Instant.now(), source, scope, data, limits, null);
    }
    public ToolResult health(ToolContext context) {
        context.requireTimeRemaining();
        if (orders == null) return result("get_system_health", ToolStatus.UNAVAILABLE, "readonly_mysql_connection_check", "current_snapshot", null, List.of("Independent probe is not configured."));
        try (Connection connection = orders.getConnection()) {
            context.requireTimeRemaining();
            String status = connection.isValid(1) ? "UP" : "DOWN";
            return result("get_system_health", ToolStatus.OK, "readonly_mysql_connection_check", "current_snapshot",
                    Map.of("application", "UP", "mysql", status), List.of("Independent read-only pool probes the configured business database; it does not measure business pool availability."));
        } catch (SQLException e) {
            return result("get_system_health", ToolStatus.UNAVAILABLE, "readonly_mysql_connection_check", "current_snapshot",
                    Map.of("application", "UP", "mysql", "UNKNOWN"), List.of("Probe failed; cause may include connectivity, credentials or pool saturation."));
        }
    }
    public ToolResult purchases(ToolContext context) {
        context.requireTimeRemaining();
        Map<String, Double> data = new LinkedHashMap<>();
        int available = 0;
        for (String name : List.of("created", "replay", "sold_out", "active_order", "key_conflict", "unknown", "recovered")) {
            var counter = meters.find("pulsepass.purchase.results").tag("result", name).counter();
            Double value = counter == null || !Double.isFinite(counter.count()) ? null : counter.count();
            data.put(name, value); if (value != null) available++;
        }
        ToolStatus status = available == 0 ? ToolStatus.UNAVAILABLE : available == data.size() ? ToolStatus.OK : ToolStatus.PARTIAL;
        return result("get_purchase_metrics", status, "micrometer:pulsepass.purchase.results", "current_process_since_start", data,
                List.of("Observations are not order totals or HTTP request counts; categories must not be summed as an order ledger.", "No historical window is available."));
    }
    public ToolResult pool(ToolContext context) {
        context.requireTimeRemaining();
        String poolName = business instanceof HikariDataSource hikari ? hikari.getPoolName() : null;
        Map<String, Double> data = new LinkedHashMap<>(); int available = 0;
        for (String field : List.of("active", "idle", "pending", "max", "total")) {
            String meter = field.equals("total") ? "hikaricp.connections" : "hikaricp.connections." + field;
            var gauges = poolName == null ? List.<io.micrometer.core.instrument.Gauge>of() :
                    new ArrayList<>(meters.find(meter).tag("pool", poolName).gauges());
            double v = gauges.size() == 1 ? gauges.getFirst().value() : Double.NaN;
            Double value = Double.isFinite(v) && v >= 0 && v == Math.rint(v) ? v : null;
            data.put(field, value); if (value != null) available++;
        }
        ToolStatus status = available == 0 ? ToolStatus.UNAVAILABLE : available == data.size() ? ToolStatus.OK : ToolStatus.PARTIAL;
        return result("get_database_pool_metrics", status, "micrometer:hikaricp:" + (poolName == null ? "unidentified" : poolName),
                "current_snapshot", data, List.of("Gauges are non-atomic instantaneous samples."));
    }
    public ToolResult orders(ToolArgumentValidator.Window window, ToolContext context) {
        context.requireTimeRemaining();
        if (orders == null) return result("get_order_statistics", ToolStatus.UNAVAILABLE, "readonly_mysql", "created_at_window", null, List.of("Read-only data source not configured."));
        try (Connection c = orders.getConnection()) {
            context.requireTimeRemaining();
            long timeoutMillis = Math.min(sqlTimeout.toMillis(), java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(context.remainingNanos()));
            if (timeoutMillis < 1000) throw new ToolDeadlineException();
            String sql = "SELECT /*+ MAX_EXECUTION_TIME(" + timeoutMillis + ") */ status, COUNT(*) FROM orders WHERE created_at >= ? AND created_at < ? GROUP BY status";
            try (var statement = c.prepareStatement(sql)) {
                long remainingSeconds = java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(context.remainingNanos());
                if (remainingSeconds < 1) throw new ToolDeadlineException();
                statement.setQueryTimeout((int) Math.min(sqlTimeout.toSeconds(), remainingSeconds));
                statement.setObject(1, LocalDateTime.ofInstant(window.from(), ZoneOffset.UTC));
                statement.setObject(2, LocalDateTime.ofInstant(window.to(), ZoneOffset.UTC));
                context.requireTimeRemaining();
                Map<String, Long> counts = new LinkedHashMap<>(); counts.put("CONFIRMED", 0L); counts.put("CANCELLED", 0L);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) { String status = rows.getString(1); if (counts.containsKey(status)) counts.put(status, rows.getLong(2)); }
                }
                return result("get_order_statistics", ToolStatus.OK, "readonly_mysql:orders", "[from,to) created_at UTC",
                        Map.of("from", window.from(), "to", window.to(), "currentStatusCounts", counts),
                        List.of("Current status of orders created in the window; not cancellation events or historical status."));
            }
        } catch (SQLException e) {
            return result("get_order_statistics", ToolStatus.UNAVAILABLE, "readonly_mysql:orders", "created_at_window", null, List.of("Query unavailable."));
        }
    }
    public ToolResult diagnostics(ToolArgumentValidator.Window window, ToolContext context) {
        List<ToolResult> facts = new ArrayList<>();
        facts.add(purchases(context)); context.publishEvidence(summarize(facts, true));
        facts.add(pool(context)); context.publishEvidence(summarize(facts, true));
        facts.add(health(context)); context.publishEvidence(summarize(facts, true));
        facts.add(orders(window, context));
        return summarize(facts, false);
    }
    private ToolResult summarize(List<ToolResult> facts, boolean incomplete) {
        List<Map<String, Object>> findings = new ArrayList<>();
        ToolResult health = find(facts, "get_system_health"), purchase = find(facts, "get_purchase_metrics"), pool = find(facts, "get_database_pool_metrics");
        if (health != null && health.data() instanceof Map<?, ?> m && "DOWN".equals(m.get("mysql"))) findings.add(finding("MYSQL_DOWN", health, "mysql", "DOWN"));
        if (purchase != null && purchase.data() instanceof Map<?, ?> m) {
            for (String key : List.of("sold_out", "replay")) if (m.get(key) instanceof Number n && n.doubleValue() > 0)
                findings.add(finding(key.equals("sold_out") ? "SOLD_OUT_SINCE_START" : "REPLAY_SINCE_START", purchase, key, n));
        }
        if (pool != null && pool.data() instanceof Map<?, ?> m && m.get("active") instanceof Number a && m.get("max") instanceof Number max
                && m.get("pending") instanceof Number pending && max.doubleValue() > 0 && a.doubleValue() >= max.doubleValue() && pending.doubleValue() > 0)
            findings.add(finding("POOL_SATURATED_WITH_WAITERS", pool, "active_max_pending", List.of(a, max, pending)));
        for (ToolResult fact : facts) if (fact.status() != ToolStatus.OK)
            findings.add(finding("EVIDENCE_INCOMPLETE", fact, "status", fact.status().name()));
        long usable = facts.stream().filter(f -> f.status() == ToolStatus.OK || f.status() == ToolStatus.PARTIAL).count();
        ToolStatus status = usable == 0 ? ToolStatus.UNAVAILABLE : !incomplete && facts.stream().allMatch(f -> f.status() == ToolStatus.OK) ? ToolStatus.OK : ToolStatus.PARTIAL;
        var limits = new ArrayList<>(List.of("Sold-out observations are since process start, not proof of current inventory.", "A pool snapshot does not establish a row-lock cause or sustained degradation."));
        if (incomplete) for (String name : List.of("get_purchase_metrics", "get_database_pool_metrics", "get_system_health", "get_order_statistics"))
            if (find(facts, name) == null) limits.add("Not observed: " + name);
        return result("get_operational_diagnostics", status, "shared_readonly_services", "mixed_scopes", Map.of("facts", List.copyOf(facts), "findings", List.copyOf(findings),
                "hypotheses", List.of(), "recommendedChecks", List.of("Investigate dependency and pool observations before inferring a cause.")),
                limits);
    }
    private static ToolResult find(List<ToolResult> facts, String name) {
        return facts.stream().filter(f -> f.tool().equals(name)).findFirst().orElse(null);
    }
    private static Map<String,Object> finding(String rule, ToolResult source, String field, Object value) {
        return Map.of("rule", rule, "executionId", source.executionId(), "source", source.source(), "observedAt", source.observedAt(), "field", field, "value", value);
    }
}
