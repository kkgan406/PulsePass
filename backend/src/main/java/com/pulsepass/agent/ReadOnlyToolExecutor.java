package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.diagnostics.DiagnosticsController;
import com.pulsepass.diagnostics.OrderStatisticsService;
import com.pulsepass.diagnostics.PurchaseMetrics;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import com.pulsepass.diagnostics.StatisticsQuery;
import java.time.Instant;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ReadOnlyToolExecutor {
  private final ToolCatalog catalog;
  private final RuntimeDiagnostics runtime;
  private final PurchaseMetrics purchases;
  private final OrderStatisticsService statistics;
  private final ObjectMapper json;

  public ReadOnlyToolExecutor(
      ToolCatalog catalog,
      RuntimeDiagnostics runtime,
      PurchaseMetrics purchases,
      OrderStatisticsService statistics,
      ObjectMapper json) {
    this.catalog = catalog;
    this.runtime = runtime;
    this.purchases = purchases;
    this.statistics = statistics;
    this.json = json.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  }

  public Result execute(String name, String arguments) {
    var identity = SecurityContextHolder.getContext().getAuthentication();
    if (identity == null
        || !identity.isAuthenticated()
        || !(identity.getPrincipal() instanceof AccountPrincipal account)
        || !"ADMIN".equals(account.role())
        || identity.getAuthorities().stream()
            .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
      throw new AccessDeniedException("Administrator identity required");
    }
    var call = catalog.validate(name, arguments);
    try {
      Object data =
          switch (call.tool()) {
            case SYSTEM_HEALTH -> runtime.health();
            case DATABASE_POOL -> runtime.pool();
            case PURCHASE_METRICS ->
                Map.of(
                    "purchase",
                    purchases.snapshot(),
                    "purchaseWindow",
                    "SINCE_COLLECTOR_START",
                    "latencyUnit",
                    "MILLISECONDS",
                    "successRateIncludesReplay",
                    true,
                    "p95Available",
                    false);
            case ORDER_STATISTICS ->
                statistics.read(
                    new StatisticsQuery(
                        call.arguments().get("eventId"),
                        call.arguments().get("ticketTypeId"),
                        0,
                        20));
            case OPERATIONAL_DIAGNOSTICS ->
                new DiagnosticsController.Snapshot(
                    runtime.health(),
                    runtime.pool(),
                    purchases.snapshot(),
                    "SINCE_COLLECTOR_START",
                    "MILLISECONDS",
                    true,
                    false);
          };
      if (data == null) throw new IllegalStateException("Missing observation");
      return new Result(
          name, call.arguments(), "SUCCESS", Instant.now(), json.valueToTree(data), null);
    } catch (RuntimeException failure) {
      return new Result(
          name, call.arguments(), "FAILED", Instant.now(), null, "TOOL_EXECUTION_FAILED");
    }
  }

  public record Result(
      String tool,
      Map<String, Long> arguments,
      String status,
      Instant completedAt,
      JsonNode data,
      String errorCode) {
    public Result {
      arguments = Map.copyOf(arguments);
      data = data == null ? null : data.deepCopy();
    }

    @Override
    public JsonNode data() {
      return data == null ? null : data.deepCopy();
    }
  }
}
