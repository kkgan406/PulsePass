package com.pulsepass.agent.calling;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolRegistry;
import java.nio.charset.StandardCharsets;

/** Parses one untrusted tool intent; it never executes it. */
public final class ToolCallParser {
    private final ObjectMapper json;
    private final ToolRegistry registry;

    public ToolCallParser(ObjectMapper json, ToolRegistry registry) {
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.registry = registry;
    }
    public record Call(String id, String name, String rawArguments, JsonNode arguments) {
        @Override public String toString() { return "Call[arguments=REDACTED]"; }
    }
    public Call parseResponse(byte[] body) {
        if (body == null || body.length > 65536) throw new IllegalArgumentException("Invalid response size");
        try {
            JsonNode root = json.readTree(body);
            if (root == null || !root.isObject() || root.hasNonNull("error")) throw new IllegalArgumentException("Invalid response");
            return parse(root.path("choices"));
        } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid response"); }
    }
    private Call parse(JsonNode choices) {
        if (choices == null || !choices.isArray() || choices.size() != 1) throw new IllegalArgumentException("Invalid choice count");
        JsonNode choice = choices.get(0), message = choice.path("message"), calls = message.path("tool_calls");
        if (!"tool_calls".equals(choice.path("finish_reason").asText()) || !message.isObject()
                || !"assistant".equals(message.path("role").asText()) || message.hasNonNull("function_call")
                || (message.hasNonNull("content") && !message.path("content").isTextual())
                || !calls.isArray() || calls.size() != 1) throw new IllegalArgumentException("Invalid tool call");
        JsonNode call = calls.get(0), fn = call.path("function");
        if (!call.isObject() || !"function".equals(call.path("type").asText()) || !fn.isObject()) throw new IllegalArgumentException("Invalid tool type");
        String id = text(call, "id", 128), name = text(fn, "name", 128), raw = text(fn, "arguments", 8192);
        if (!id.matches("[A-Za-z0-9_-]+") || registry.find(name) == null || raw.getBytes(StandardCharsets.UTF_8).length > 8192)
            throw new IllegalArgumentException("Invalid call");
        try {
            JsonNode arguments = json.readTree(raw);
            if (arguments == null || !arguments.isObject()) throw new IllegalArgumentException("Invalid arguments");
            registry.find(name).parseArguments(arguments);
            return new Call(id, name, raw, arguments);
        } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid arguments"); }
    }
    private static String text(JsonNode node, String field, int limit) {
        JsonNode v = node.get(field);
        if (v == null || !v.isTextual() || v.textValue().isBlank() || v.textValue().length() > limit) throw new IllegalArgumentException("Invalid call field");
        return v.textValue();
    }
}
