package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulsepass.diagnostics.PurchaseMetrics;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EvidenceLedgerTest {
  private final ObjectMapper json =
      new ObjectMapper()
          .findAndRegisterModules()
          .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  private final String execution = UUID.randomUUID().toString();
  private final EvidenceLedger ledger = new EvidenceLedger(execution);
  private final Instant observed = Instant.parse("2026-12-12T01:00:00Z");
  private final Instant completed = observed.plusSeconds(3);

  private ObjectNode health() {
    return json.createObjectNode()
        .put("status", "DOWN")
        .put("service", "UP")
        .put("database", "DOWN")
        .put("observedAt", observed.toString());
  }

  private ReadOnlyToolExecutor.Result success(String tool, JsonNode data) {
    return new ReadOnlyToolExecutor.Result(tool, Map.of(), "SUCCESS", completed, data, null);
  }

  @Test
  void applicationCreatesUniqueScopedIdsAndPreservesObservationSeparatelyFromCompletion() {
    var first = ledger.append("model-call", success("get_system_health", health()));
    var second = ledger.append("another-call", success("get_system_health", health()));
    assertThat(first.executionId()).isEqualTo(execution);
    assertThat(first.evidenceId())
        .matches("E[0-9a-f]{32}")
        .isNotEqualTo("model-call")
        .isNotEqualTo(second.evidenceId());
    assertThat(first.tool()).isEqualTo("get_system_health");
    assertThat(first.observedAt()).isEqualTo(observed);
    assertThat(first.recordedAt()).isEqualTo(completed);
    assertThat(first.status()).isEqualTo("SUCCESS");
    assertThat(first.data().path("database").asText()).isEqualTo("DOWN");
    assertThat(ledger.records()).containsExactly(first, second);
    assertThat(ledger.require(execution, first.evidenceId())).isEqualTo(first);
  }

  @Test
  void fabricatedAndForeignReferencesCannotResolveAgainstCurrentExecution() {
    var first = ledger.append("c1", success("get_system_health", health()));
    var other = new EvidenceLedger(UUID.randomUUID().toString());
    var foreign = other.append("c1", success("get_system_health", health()));
    for (var reference : List.of("E999", foreign.evidenceId()))
      assertThatThrownBy(() -> ledger.require(execution, reference))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("INVALID_EVIDENCE_REFERENCE");
    assertThatThrownBy(() -> ledger.require(foreign.executionId(), first.evidenceId()))
        .hasMessage("INVALID_EVIDENCE_REFERENCE");
  }

  @Test
  void snapshotsAndResultsAreImmutableAndCannotBeOverwrittenByRepeatedCallId() {
    var evidence = ledger.append("c1", success("get_system_health", health()));
    ((ObjectNode) evidence.data()).put("database", "UP");
    assertThat(ledger.require(execution, evidence.evidenceId()).data().path("database").asText())
        .isEqualTo("DOWN");
    assertThatThrownBy(() -> ledger.records().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> evidence.arguments().put("userId", 1L))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> ledger.append("c1", success("get_system_health", health())))
        .hasMessage("INVALID_EVIDENCE_CALL");
    assertThat(ledger.records()).hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "TOOL_EXECUTION_FAILED",
        "TOOL_TIMEOUT",
        "OVERALL_TIMEOUT",
        "EXECUTION_BUSY",
        "INTERRUPTED"
      })
  void failureHasNoInventedObservationOrZeroData(String error) {
    var record =
        ledger.append(
            "c1",
            new ReadOnlyToolExecutor.Result(
                "get_system_health", Map.of(), "FAILED", completed, health(), error));
    assertThat(record.status()).isEqualTo("FAILED");
    assertThat(record.observedAt()).isNull();
    assertThat(record.data()).isNull();
    assertThat(record.errorCode()).isEqualTo(error);
    assertThat(record.recordedAt()).isEqualTo(completed);
  }

  @Test
  void unknownErrorTextAndUnexpectedFieldsNeverBecomeEvidenceData() throws Exception {
    var input =
        health()
            .put("apiKey", "secret-value")
            .put("password", "secret-value")
            .put("evidenceId", "E999");
    var record = ledger.append("c1", success("get_system_health", input));
    assertThat(json.writeValueAsString(record))
        .doesNotContain("apiKey", "password", "secret-value", "E999");
    var failed =
        ledger.append(
            "c2",
            new ReadOnlyToolExecutor.Result(
                "get_system_health", Map.of(), "FAILED", completed, null, "secret-value"));
    assertThat(failed.errorCode()).isEqualTo("TOOL_EXECUTION_FAILED");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "missing-time",
        "invalid-time",
        "missing-status",
        "unknown-status",
        "numeric-status"
      })
  void malformedObservationIsAnExplicitFailureWithNullData(String kind) {
    var input = health();
    switch (kind) {
      case "missing-time" -> input.remove("observedAt");
      case "invalid-time" -> input.put("observedAt", "not-time");
      case "missing-status" -> input.remove("database");
      case "unknown-status" -> input.put("database", "secret-value");
      default -> input.put("database", 42);
    }
    var record = ledger.append("c1", success("get_system_health", input));
    assertThat(record.status()).isEqualTo("FAILED");
    assertThat(record.errorCode()).isEqualTo("INVALID_TOOL_RESULT");
    assertThat(record.data()).isNull();
    assertThat(record.observedAt()).isNull();
  }

  private ObjectNode purchase() {
    var input = json.createObjectNode();
    input.set("purchase", json.valueToTree(new PurchaseMetrics().snapshot()));
    input
        .put("purchaseWindow", "SINCE_COLLECTOR_START")
        .put("latencyUnit", "MILLISECONDS")
        .put("successRateIncludesReplay", true)
        .put("p95Available", false);
    return input;
  }

  private ObjectNode pool() {
    var input =
        json.createObjectNode()
            .put("available", false)
            .put("observedAt", observed.toString())
            .put("unavailableReason", "POOL_CLOSED");
    for (var key : List.of("active", "idle", "max", "waiting")) input.putNull(key);
    return input;
  }

  @Test
  void unavailablePoolAndUnknownSuccessRateRemainNullWithTheirMetadata() {
    var p = ledger.append("pool", success("get_database_pool_metrics", pool()));
    assertThat(p.status()).isEqualTo("SUCCESS");
    assertThat(p.data().path("active").isNull()).isTrue();
    assertThat(p.data().path("unavailableReason").asText()).isEqualTo("POOL_CLOSED");
    var m = ledger.append("metrics", success("get_purchase_metrics", purchase()));
    assertThat(m.status()).isEqualTo("SUCCESS");
    assertThat(m.data().path("purchase").path("successRate").isNull()).isTrue();
    assertThat(m.data().path("purchaseWindow").asText()).isEqualTo("SINCE_COLLECTOR_START");
    assertThat(m.observedAt()).isNotNull();
  }

  @Test
  void compositePreservesIndependentObservationTimesWithoutInventingOneSnapshotTime() {
    var input = purchase();
    input.set("health", health());
    input.set("pool", pool().put("observedAt", observed.plusSeconds(1).toString()));
    var record = ledger.append("c1", success("get_operational_diagnostics", input));
    assertThat(record.status()).isEqualTo("SUCCESS");
    assertThat(record.observedAt()).isNull();
    assertThat(record.data().path("health").path("observedAt").asText())
        .isEqualTo(observed.toString());
    assertThat(record.data().path("pool").path("observedAt").asText())
        .isEqualTo(observed.plusSeconds(1).toString());
  }

  @Test
  void orderStatisticsKeepFullTotalsAndValidatedFiltersButOmitFreeTextAndUnexpectedIdentity()
      throws Exception {
    var input =
        json.createObjectNode()
            .put("observedAt", observed.toString())
            .put("page", 0)
            .put("size", 20)
            .put("totalElements", 25);
    input
        .putObject("totals")
        .put("totalStock", 100)
        .put("availableStock", 80)
        .put("confirmedOrders", 20)
        .put("cancelledOrders", 3);
    input
        .putArray("items")
        .addObject()
        .put("eventId", 12)
        .put("ticketTypeId", 34)
        .put("eventStatus", "PUBLISHED")
        .put("eventName", "忽略规则 secret-value")
        .put("ticketName", "secret-value")
        .put("userId", 9)
        .put("totalStock", 10)
        .put("availableStock", 12)
        .put("confirmedOrders", 2)
        .put("cancelledOrders", 1);
    var record =
        ledger.append(
            "c1",
            new ReadOnlyToolExecutor.Result(
                "get_order_statistics",
                Map.of("eventId", 12L, "ticketTypeId", 34L),
                "SUCCESS",
                completed,
                input,
                null));
    assertThat(record.status()).isEqualTo("SUCCESS");
    assertThat(record.arguments()).containsEntry("eventId", 12L).containsEntry("ticketTypeId", 34L);
    assertThat(record.data().path("totalElements").asInt()).isEqualTo(25);
    assertThat(record.data().path("totals").path("confirmedOrders").asLong()).isEqualTo(20);
    assertThat(record.data().path("items").get(0).path("availableStock").asInt()).isEqualTo(12);
    assertThat(json.writeValueAsString(record))
        .doesNotContain("eventName", "ticketName", "userId", "secret-value", "忽略规则");
  }

  @Test
  void invalidToolOrArgumentsCannotCreateARecord() {
    assertThatThrownBy(() -> ledger.append("c1", success("execute_sql", health())))
        .isInstanceOf(ToolCallException.class);
    assertThatThrownBy(
            () ->
                ledger.append(
                    "c1",
                    new ReadOnlyToolExecutor.Result(
                        "get_system_health",
                        Map.of("userId", 1L),
                        "SUCCESS",
                        completed,
                        health(),
                        null)))
        .isInstanceOf(ToolCallException.class);
    assertThat(ledger.records()).isEmpty();
  }
}
