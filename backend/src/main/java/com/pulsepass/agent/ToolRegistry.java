package com.pulsepass.agent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ToolRegistry {
    public static final Set<String> ALLOWED = Set.of("get_system_health", "get_purchase_metrics",
            "get_database_pool_metrics", "get_order_statistics", "get_operational_diagnostics");
    private final Map<String, AgentTool<?>> tools;

    public ToolRegistry(Collection<? extends AgentTool<?>> entries) {
        Map<String, AgentTool<?>> found = new LinkedHashMap<>();
        for (AgentTool<?> entry : entries) {
            if (entry == null || entry.definition() == null || !ALLOWED.contains(entry.definition().name())
                    || found.putIfAbsent(entry.definition().name(), entry) != null) {
                throw new IllegalArgumentException("Invalid or duplicate tool");
            }
        }
        tools = Map.copyOf(found);
    }
    public AgentTool<?> find(String name) { return name == null ? null : tools.get(name); }
    public List<ToolDefinition> definitions() { return tools.values().stream().map(AgentTool::definition).toList(); }
}
