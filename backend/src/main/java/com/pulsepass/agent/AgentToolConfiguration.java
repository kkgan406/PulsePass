package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulsepass.security.AccountPrincipal;
import com.pulsepass.security.JdbcAccountDetails;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;

@Configuration
public class AgentToolConfiguration {
    @Bean(destroyMethod = "close")
    ReadOnlyPool readOnlyPool(@Value("${pulsepass.agent.readonly.url:}") String url,
                              @Value("${pulsepass.agent.readonly.username:}") String user,
                              @Value("${pulsepass.agent.readonly.password:}") String password,
                              @Value("${spring.datasource.username}") String businessUser) {
        if (url.isBlank() && user.isBlank() && password.isBlank()) return new ReadOnlyPool(null);
        if (!url.startsWith("jdbc:mysql:") || user.isBlank() || password.isBlank() || user.equals(businessUser))
            throw new IllegalStateException("A separate read-only MySQL identity and configuration are required");
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url); config.setUsername(user); config.setPassword(password);
        config.setPoolName("PulsePassAgentReadOnly"); config.setMaximumPoolSize(2); config.setMinimumIdle(0);
        config.setConnectionTimeout(1000); config.setValidationTimeout(1000); config.setReadOnly(true);
        config.setInitializationFailTimeout(-1);
        config.addDataSourceProperty("connectTimeout", "1000"); config.addDataSourceProperty("socketTimeout", "1500");
        return new ReadOnlyPool(new HikariDataSource(config));
    }
    static final class ReadOnlyPool implements AutoCloseable {
        final HikariDataSource pool;
        ReadOnlyPool(HikariDataSource pool) { this.pool = pool; }
        public void close() { if (pool != null) pool.close(); }
    }
    @Bean OperationalDiagnosticService operationalDiagnosticService(ObjectProvider<DataSource> business, ReadOnlyPool readonly, MeterRegistry registry) {
        return new OperationalDiagnosticService(business.getIfAvailable(), readonly.pool, registry);
    }
    @Bean ToolRegistry toolRegistry(OperationalDiagnosticService service) {
        return new ToolRegistry(List.of(tool("get_system_health", false, service), tool("get_purchase_metrics", false, service),
                tool("get_database_pool_metrics", false, service), tool("get_order_statistics", true, service),
                tool("get_operational_diagnostics", true, service)));
    }
    private static AgentTool<Object> tool(String name, boolean window, OperationalDiagnosticService service) {
        return new AgentTool<>() {
            public ToolDefinition definition() {
                Map<String,Object> schema = window ? Map.of("type", "object", "required", List.of("from", "to"), "additionalProperties", false,
                        "properties", Map.of("from", Map.of("type", "string", "format", "date-time"), "to", Map.of("type", "string", "format", "date-time"))) :
                        Map.of("type", "object", "additionalProperties", false, "properties", Map.of());
                return new ToolDefinition(name, "Read-only " + name, schema, Duration.ofSeconds(window && name.equals("get_operational_diagnostics") ? 5 : 2), true);
            }
            public Object parseArguments(JsonNode input) { if (window) return ToolArgumentValidator.window(input); ToolArgumentValidator.empty(input); return null; }
            public ToolResult execute(Object input, ToolContext context) {
                ToolResult r = switch (name) {
                    case "get_system_health" -> service.health(context);
                    case "get_purchase_metrics" -> service.purchases(context);
                    case "get_database_pool_metrics" -> service.pool(context);
                    case "get_order_statistics" -> service.orders((ToolArgumentValidator.Window) input, context);
                    case "get_operational_diagnostics" -> service.diagnostics((ToolArgumentValidator.Window) input, context);
                    default -> throw new IllegalStateException();
                };
                return new ToolResult(context.executionId(), r.tool(), r.status(), r.observedAt(), r.source(), r.scope(), r.data(), r.limitations(), r.errorCode());
            }
        };
    }
    static boolean authorized(JdbcAccountDetails accounts) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AccountPrincipal principal)
                || !principal.isEnabled() || !"ADMIN".equals(principal.role())) return false;
        try { return accounts.stillCurrent(principal); } catch (RuntimeException e) { return false; }
    }
    @Bean(destroyMethod = "close") ToolExecutor toolExecutor(ToolRegistry registry, JdbcAccountDetails accounts, MeterRegistry meters) {
        return new ToolExecutor(registry, () -> authorized(accounts), 2, 8, meters);
    }
}
