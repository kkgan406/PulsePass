package com.pulsepass.support;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PurchaseLoadResponse {
  private static final ObjectMapper JSON =
      new ObjectMapper()
          .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final Map<Integer, Set<String>> REJECTIONS =
      Map.of(
          400, Set.of("INVALID_REQUEST", "INVALID_PURCHASE_REQUEST", "INVALID_IDEMPOTENCY_KEY"),
          404, Set.of("TICKET_TYPE_NOT_FOUND", "EVENT_NOT_FOUND"),
          409,
              Set.of("OUT_OF_STOCK", "LIMIT_REACHED", "EVENT_NOT_ON_SALE", "IDEMPOTENCY_CONFLICT"));

  public enum Kind {
    NEW_ORDER,
    REPLAY,
    BUSINESS_REJECTION,
    IN_PROGRESS,
    SYSTEM_FAILURE,
    AUTH_FAILURE,
    PROTOCOL_FAILURE,
    TRANSPORT_UNKNOWN
  }

  public record Outcome(Kind kind, String orderId, boolean reconciliationRequired) {}

  public static Outcome classify(HttpResponse<String> response, long ticketId, long amountCent) {
    return classify(
        response.statusCode(),
        response.headers().allValues("Idempotency-Replayed"),
        response.body(),
        ticketId,
        amountCent);
  }

  public static Outcome classify(
      int status, List<String> replayHeaders, String body, long ticketId, long amountCent) {
    if (ticketId <= 0 || amountCent < 0) {
      throw new IllegalArgumentException("Expected purchase must have valid ticket and amount");
    }
    if (status >= 500 && status <= 599) return outcome(Kind.SYSTEM_FAILURE, true);
    if (status == 401 || status == 403) return outcome(Kind.AUTH_FAILURE, false);
    if (body == null || body.length() > 8192) return outcome(Kind.PROTOCOL_FAILURE, true);
    try {
      var data = JSON.readTree(body);
      if (data == null || !data.isObject()) return outcome(Kind.PROTOCOL_FAILURE, true);
      if (status == 200 || status == 201) {
        boolean correctHeader = List.of(status == 201 ? "false" : "true").equals(replayHeaders);
        var id = data.path("orderId");
        if (!correctHeader
            || data.size() != 4
            || !id.isTextual()
            || id.asText().isBlank()
            || id.asText().length() > 128
            || !data.path("status").isTextual()
            || !"CONFIRMED".equals(data.path("status").asText())
            || !matchesInteger(data.path("ticketTypeId"), ticketId)
            || !matchesInteger(data.path("amountCent"), amountCent)) {
          return outcome(Kind.PROTOCOL_FAILURE, true);
        }
        return new Outcome(status == 201 ? Kind.NEW_ORDER : Kind.REPLAY, id.asText(), false);
      }
      String code = data.path("code").isTextual() ? data.path("code").asText() : "";
      if (status == 409 && code.equals("REQUEST_IN_PROGRESS"))
        return outcome(Kind.IN_PROGRESS, true);
      if (REJECTIONS.getOrDefault(status, Set.of()).contains(code)) {
        return outcome(Kind.BUSINESS_REJECTION, false);
      }
      return outcome(Kind.PROTOCOL_FAILURE, true);
    } catch (JsonProcessingException failure) {
      return outcome(Kind.PROTOCOL_FAILURE, true);
    }
  }

  public static Outcome transportUnknown() {
    return outcome(Kind.TRANSPORT_UNKNOWN, true);
  }

  private static boolean matchesInteger(JsonNode value, long expected) {
    return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() == expected;
  }

  private static Outcome outcome(Kind kind, boolean reconciliationRequired) {
    return new Outcome(kind, null, reconciliationRequired);
  }

  private PurchaseLoadResponse() {}
}
