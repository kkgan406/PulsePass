package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class EvidenceLedger {
  private static final Set<String> ERRORS =
      Set.of(
          "TOOL_EXECUTION_FAILED",
          "TOOL_TIMEOUT",
          "OVERALL_TIMEOUT",
          "EXECUTION_BUSY",
          "INTERRUPTED",
          "INVALID_TOOL_RESULT");
  private final String executionId;
  private final Map<String, Evidence> records = new LinkedHashMap<>();
  private final Set<String> calls = new HashSet<>();
  private final ObjectMapper json = new ObjectMapper();
  private final ToolCatalog catalog = new ToolCatalog();

  public EvidenceLedger(String executionId) {
    if (executionId == null || !UUID.fromString(executionId).toString().equals(executionId))
      throw new IllegalArgumentException("INVALID_EVIDENCE_EXECUTION");
    this.executionId = executionId;
  }

  public Evidence append(String callId, ReadOnlyToolExecutor.Result result) {
    if (callId == null
        || !callId.matches("[A-Za-z0-9_-]{1,128}")
        || calls.contains(callId)
        || records.size() >= 10) throw new IllegalArgumentException("INVALID_EVIDENCE_CALL");
    if (result == null || result.completedAt() == null)
      throw new IllegalArgumentException("INVALID_TOOL_RESULT");
    var call = catalog.validate(result.tool(), json.valueToTree(result.arguments()).toString());
    JsonNode data = null;
    Instant observed = null;
    String status = "FAILED";
    String error =
        ERRORS.contains(result.errorCode() == null ? "" : result.errorCode())
            ? result.errorCode()
            : "TOOL_EXECUTION_FAILED";
    if ("SUCCESS".equals(result.status())) {
      try {
        if (result.errorCode() != null) throw invalid();
        data = project(call.tool(), result.data());
        observed =
            switch (call.tool()) {
              case PURCHASE_METRICS ->
                  Instant.parse(data.path("purchase").path("observedAt").asText());
              case OPERATIONAL_DIAGNOSTICS -> null;
              default -> Instant.parse(data.path("observedAt").asText());
            };
        status = "SUCCESS";
        error = null;
      } catch (IllegalArgumentException invalid) {
        data = null;
        error = "INVALID_TOOL_RESULT";
      }
    } else if (!"FAILED".equals(result.status())) error = "INVALID_TOOL_RESULT";
    var record =
        new Evidence(
            executionId,
            "E" + UUID.randomUUID().toString().replace("-", ""),
            callId,
            call.tool().wireName(),
            call.arguments(),
            status,
            observed,
            result.completedAt(),
            data,
            error);
    calls.add(callId);
    records.put(record.evidenceId(), record);
    return record;
  }

  public List<Evidence> records() {
    return List.copyOf(records.values());
  }

  public Evidence require(String executionId, String evidenceId) {
    if (!this.executionId.equals(executionId) || !records.containsKey(evidenceId))
      throw new IllegalArgumentException("INVALID_EVIDENCE_REFERENCE");
    return records.get(evidenceId);
  }

  private ObjectNode project(ToolCatalog.Tool tool, JsonNode input) {
    return switch (tool) {
      case SYSTEM_HEALTH -> health(input);
      case DATABASE_POOL -> pool(input);
      case PURCHASE_METRICS -> metrics(input);
      case ORDER_STATISTICS -> orders(input);
      case OPERATIONAL_DIAGNOSTICS -> {
        var data = metrics(input);
        data.set("health", health(required(input, "health")));
        data.set("pool", pool(required(input, "pool")));
        yield data;
      }
    };
  }

  private ObjectNode health(JsonNode input) {
    var out = json.createObjectNode();
    time(input, out, "observedAt");
    for (var field : List.of("status", "service", "database"))
      text(input, out, field, Set.of("UP", "DOWN", "UNKNOWN"));
    return out;
  }

  private ObjectNode pool(JsonNode input) {
    var out = json.createObjectNode();
    time(input, out, "observedAt");
    boolean available = flag(input, out, "available");
    for (var field : List.of("active", "idle", "max", "waiting")) {
      if (available) out.set(field, number(input, field, false));
      else {
        if (!required(input, field).isNull()) throw invalid();
        out.putNull(field);
      }
    }
    if (available) {
      if (!required(input, "unavailableReason").isNull()) throw invalid();
      out.putNull("unavailableReason");
    } else
      text(
          input,
          out,
          "unavailableReason",
          Set.of(
              "POOL_NOT_SUPPORTED", "POOL_NOT_STARTED", "POOL_CLOSED", "POOL_METRICS_UNAVAILABLE"));
    return out;
  }

  private ObjectNode metrics(JsonNode input) {
    var out = json.createObjectNode();
    text(input, out, "purchaseWindow", Set.of("SINCE_COLLECTOR_START"));
    text(input, out, "latencyUnit", Set.of("MILLISECONDS"));
    if (!flag(input, out, "successRateIncludesReplay") || flag(input, out, "p95Available"))
      throw invalid();
    var source = required(input, "purchase");
    var purchase = out.putObject("purchase");
    time(source, purchase, "startedAt");
    time(source, purchase, "observedAt");
    for (var field :
        List.of(
            "requests",
            "newOrders",
            "replays",
            "businessRejections",
            "inProgressResponses",
            "systemFailures",
            "inFlight",
            "latencyCount")) purchase.set(field, number(source, field, false));
    for (var field : List.of("totalLatencyMillis", "maxLatencyMillis"))
      purchase.set(field, number(source, field, true));
    var rate = required(source, "successRate");
    if (!rate.isNull()
        && (!rate.isNumber()
            || !Double.isFinite(rate.doubleValue())
            || rate.doubleValue() < 0
            || rate.doubleValue() > 1)) throw invalid();
    purchase.set("successRate", rate.deepCopy());
    var reasons = required(source, "rejectionReasons");
    if (!reasons.isObject()) throw invalid();
    var safe = purchase.putObject("rejectionReasons");
    for (var reason :
        List.of(
            "OUT_OF_STOCK",
            "LIMIT_REACHED",
            "EVENT_NOT_ON_SALE",
            "TICKET_TYPE_NOT_FOUND",
            "IDEMPOTENCY_CONFLICT",
            "INVALID_REQUEST",
            "OTHER")) if (reasons.has(reason)) safe.set(reason, number(reasons, reason, false));
    return out;
  }

  private ObjectNode orders(JsonNode input) {
    var out = json.createObjectNode();
    time(input, out, "observedAt");
    for (var field : List.of("page", "size", "totalElements"))
      out.set(field, number(input, field, false));
    if (out.path("page").longValue() != 0 || out.path("size").longValue() != 20) throw invalid();
    out.set("totals", stocks(required(input, "totals")));
    var rows = required(input, "items");
    if (!rows.isArray() || rows.size() > 20) throw invalid();
    var items = out.putArray("items");
    for (var row : rows) {
      var item = stocks(row);
      for (var field : List.of("eventId", "ticketTypeId")) {
        var id = number(row, field, false);
        if (id.longValue() == 0) throw invalid();
        item.set(field, id);
      }
      text(row, item, "eventStatus", Set.of("DRAFT", "PUBLISHED", "CLOSED"));
      items.add(item);
    }
    return out;
  }

  private ObjectNode stocks(JsonNode input) {
    var out = json.createObjectNode();
    for (var field : List.of("totalStock", "availableStock", "confirmedOrders", "cancelledOrders"))
      out.set(field, number(input, field, false));
    return out;
  }

  private JsonNode required(JsonNode input, String field) {
    if (input == null || !input.isObject() || !input.has(field)) throw invalid();
    return input.get(field);
  }

  private JsonNode number(JsonNode input, String field, boolean decimal) {
    var value = required(input, field);
    if (decimal) {
      if (!value.isNumber() || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0)
        throw invalid();
    } else if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0)
      throw invalid();
    return value.deepCopy();
  }

  private void time(JsonNode input, ObjectNode out, String field) {
    var value = required(input, field);
    if (!value.isTextual() || value.textValue().length() > 64) throw invalid();
    try {
      Instant.parse(value.textValue());
    } catch (java.time.format.DateTimeParseException malformed) {
      throw invalid();
    }
    out.set(field, value.deepCopy());
  }

  private void text(JsonNode input, ObjectNode out, String field, Set<String> choices) {
    var value = required(input, field);
    if (!value.isTextual() || !choices.contains(value.textValue())) throw invalid();
    out.set(field, value.deepCopy());
  }

  private boolean flag(JsonNode input, ObjectNode out, String field) {
    var value = required(input, field);
    if (!value.isBoolean()) throw invalid();
    out.set(field, value.deepCopy());
    return value.booleanValue();
  }

  private IllegalArgumentException invalid() {
    return new IllegalArgumentException("INVALID_TOOL_RESULT");
  }

  public record Evidence(
      String executionId,
      String evidenceId,
      String callId,
      String tool,
      Map<String, Long> arguments,
      String status,
      Instant observedAt,
      Instant recordedAt,
      JsonNode data,
      String errorCode) {
    public Evidence {
      arguments = Map.copyOf(arguments);
      data = data == null ? null : data.deepCopy();
    }

    @Override
    public JsonNode data() {
      return data == null ? null : data.deepCopy();
    }
  }
}
