package com.pulsepass.agent.calling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ToolCallingContractsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String,Object> schema = Map.of("type", "object", "properties", Map.of(), "additionalProperties", false);
    private AgentTool<Void> tool(String name) {
        return new AgentTool<>() {
            public ToolDefinition definition() { return new ToolDefinition(name, "test", schema, Duration.ofSeconds(1), true); }
            public Void parseArguments(JsonNode value) { ToolArgumentValidator.empty(value); return null; }
            public ToolResult execute(Void v, ToolContext c) { throw new AssertionError("must not execute"); }
        };
    }
    private ToolRegistry registry() { return new ToolRegistry(ToolRegistry.ALLOWED.stream().map(this::tool).toList()); }
    private byte[] response(String id, String name, String arguments) throws Exception {
        return json.writeValueAsBytes(Map.of("choices", List.of(Map.of("finish_reason", "tool_calls", "message", Map.of(
                "role", "assistant", "tool_calls", List.of(Map.of("id", id, "type", "function", "function", Map.of("name", name, "arguments", arguments))))))));
    }
    @Test void schemaUsesRegistryAndIncludesOnlyFiveTools() {
        var definitions = new ToolSchemaAdapter(registry()).definitions();
        assertEquals(5, definitions.size());
        assertTrue(definitions.stream().allMatch(d -> "function".equals(d.get("type"))));
        assertThrows(IllegalStateException.class, () -> new ToolSchemaAdapter(new ToolRegistry(List.of(tool("get_system_health")))).definitions());
    }
    @Test void strictCallsRejectUnknownInjectionAndDuplicates() throws Exception {
        var parser = new ToolCallParser(json, registry());
        var call = parser.parseResponse(response("call_1", "get_system_health", "{}"));
        assertEquals("call_1", call.id());
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse(response("call_1", "shell", "{}")));
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse(response("call_1", "get_system_health", "{\"sql\":\"SELECT 1\"}")));
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse(response("call_1", "get_system_health", "{\"x\":1,\"x\":2}")));
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse(response("", "get_system_health", "{}")));
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse("{\"choices\":[],\"choices\":[]}".getBytes(StandardCharsets.UTF_8)));
        var multiple=json.readTree(response("call_1", "get_system_health", "{}"));
        ((com.fasterxml.jackson.databind.node.ArrayNode)multiple.path("choices")).add(multiple.path("choices").get(0).deepCopy());
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse(json.writeValueAsBytes(multiple)));
        assertThrows(IllegalArgumentException.class, () -> parser.parseResponse((new String(response("call_1", "get_system_health", "{}"), StandardCharsets.UTF_8) + " {}").getBytes(StandardCharsets.UTF_8)));
    }
    @Test void evidenceContainsOnlyAllowlistedAggregates() throws Exception {
        var data = Map.of("active", 2, "idle", 1, "pending", 0, "max", 4, "total", 3,
                "jdbcUrl", "jdbc:secret-sentinel", "password", "secret-sentinel");
        var result = new ToolResult(java.util.UUID.randomUUID(), "get_database_pool_metrics", ToolStatus.PARTIAL,
                Instant.now(), "internal-secret-sentinel", "scope", data, List.of("secret-sentinel"), null);
        var safe = new ModelEvidenceSanitizer().sanitize(result);
        String encoded = json.writeValueAsString(safe);
        assertFalse(encoded.contains("secret-sentinel"));
        assertEquals("PARTIAL", safe.get("status"));
        assertEquals(2, ((Map<?,?>) safe.get("data")).get("active"));
    }
}
