package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Set;

public final class ToolArgumentValidator {
    private ToolArgumentValidator() { }
    public record Window(Instant from, Instant to) { }
    public static void objectWithFields(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) throw new IllegalArgumentException("Expected object");
        node.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) throw new IllegalArgumentException("Unknown field");
        });
    }
    public static void empty(JsonNode node) { objectWithFields(node, Set.of()); }
    public static Window window(JsonNode node) {
        return window(node, Duration.ofHours(24));
    }
    public static Window window(JsonNode node, Duration maxWindow) {
        objectWithFields(node, Set.of("from", "to"));
        if (!node.hasNonNull("from") || !node.get("from").isTextual()
                || !node.hasNonNull("to") || !node.get("to").isTextual()) throw new IllegalArgumentException("Expected timestamps");
        try {
            Instant from = Instant.parse(node.get("from").textValue());
            Instant to = Instant.parse(node.get("to").textValue());
            if (!from.isBefore(to) || Duration.between(from, to).compareTo(maxWindow) > 0)
                throw new IllegalArgumentException("Invalid window");
            return new Window(from, to);
        } catch (DateTimeParseException | ArithmeticException e) { throw new IllegalArgumentException("Invalid timestamp"); }
    }
}
