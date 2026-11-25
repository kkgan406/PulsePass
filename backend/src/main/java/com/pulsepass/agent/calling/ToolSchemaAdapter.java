package com.pulsepass.agent.calling;

import com.pulsepass.agent.ToolDefinition;
import com.pulsepass.agent.ToolRegistry;
import java.util.List;
import java.util.Map;

/** Projects the authoritative registry into the model-facing wire schema. */
public final class ToolSchemaAdapter {
    private static final Map<String, String> SEMANTICS = Map.of(
            "get_system_health", "Read current health. The independent database probe does not establish business pool availability.",
            "get_purchase_metrics", "Read cumulative process purchase counters since startup; historical windows are not supported.",
            "get_database_pool_metrics", "Read instantaneous, non-atomic business database pool metrics.",
            "get_order_statistics", "Count current order statuses for orders created in the UTC [from,to) window, not cancellation events.",
            "get_operational_diagnostics", "Read evidence and hypotheses for a UTC window; findings do not establish root cause.");

    private final ToolRegistry registry;
    public ToolSchemaAdapter(ToolRegistry registry) { this.registry = registry; }

    public List<Map<String, Object>> definitions() {
        List<ToolDefinition> definitions = registry.definitions();
        if (definitions.size() != ToolRegistry.ALLOWED.size()
                || !definitions.stream().map(ToolDefinition::name).collect(java.util.stream.Collectors.toSet()).equals(ToolRegistry.ALLOWED)) {
            throw new IllegalStateException("Expected complete read-only registry");
        }
        return definitions.stream().sorted(java.util.Comparator.comparing(ToolDefinition::name))
                .map(d -> Map.<String,Object>of("type", "function", "function", Map.of(
                        "name", d.name(), "description", SEMANTICS.get(d.name()), "parameters", d.inputSchema())))
                .toList();
    }
}
