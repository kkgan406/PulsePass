package com.pulsepass.agent.calling;

import com.pulsepass.agent.ToolResult;
import com.pulsepass.agent.ToolStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Constructs model evidence from fixed allowlists, never serializing ToolResult directly. */
public final class ModelEvidenceSanitizer {
    private static final Map<String, List<String>> NUMERIC = Map.of(
            "get_purchase_metrics", List.of("created", "replay", "sold_out", "active_order", "key_conflict", "unknown", "recovered"),
            "get_database_pool_metrics", List.of("active", "idle", "pending", "max", "total"));
    public Map<String,Object> sanitize(ToolResult result) {
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("status", result.status().name());
        if (result.status() != ToolStatus.OK && result.status() != ToolStatus.PARTIAL && result.status() != ToolStatus.UNAVAILABLE) return out;
        if (!(result.data() instanceof Map<?,?> data)) return out;
        Map<String,Object> safe = new LinkedHashMap<>();
        if (NUMERIC.containsKey(result.tool())) {
            for (String key : NUMERIC.get(result.tool())) safe.put(key, number(data.get(key)));
        } else if ("get_system_health".equals(result.tool())) {
            for (String key : List.of("application", "mysql")) {
                Object v = data.get(key);
                safe.put(key, v instanceof String s && Set.of("UP", "DOWN", "UNKNOWN").contains(s) ? s : null);
            }
        } else if ("get_order_statistics".equals(result.tool())) {
            if (data.get("currentStatusCounts") instanceof Map<?,?> counts) {
                Map<String,Object> statuses = new LinkedHashMap<>();
                for (String key : List.of("CONFIRMED", "CANCELLED")) statuses.put(key, number(counts.get(key)));
                safe.put("currentStatusCounts", statuses);
            }
            for (String key : List.of("from", "to")) if (data.get(key) instanceof java.time.Instant instant) safe.put(key, instant.toString());
        } else if ("get_operational_diagnostics".equals(result.tool()) && data.get("facts") instanceof List<?> facts) {
            var sanitizedFacts = new LinkedHashMap<String,Object>();
            for (Object item : facts) {
                if (item instanceof ToolResult fact && Set.of("get_purchase_metrics", "get_database_pool_metrics", "get_system_health", "get_order_statistics").contains(fact.tool())) {
                    sanitizedFacts.putIfAbsent(fact.tool(), sanitize(fact));
                }
            }
            if (!sanitizedFacts.isEmpty()) safe.put("facts", sanitizedFacts);
        }
        if (!safe.isEmpty()) out.put("data", safe);
        out.put("scope", switch (result.tool()) {
            case "get_purchase_metrics" -> "process cumulative; not historical";
            case "get_database_pool_metrics" -> "business pool instantaneous, non-atomic";
            case "get_order_statistics" -> "current status of orders created in UTC [from,to); not cancellation events";
            case "get_system_health" -> "independent probe; not business pool availability";
            default -> "diagnostic observations are not confirmed root cause";
        });
        return out;
    }
    private static Number number(Object value) {
        if (!(value instanceof Number n)) return null;
        double d = n.doubleValue();
        return Double.isFinite(d) && d >= 0 ? n : null;
    }
}
