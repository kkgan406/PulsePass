package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulsepass.diagnostics.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FactVerifierTest {
  private final ObjectMapper json =
      new ObjectMapper()
          .findAndRegisterModules()
          .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  private final FactVerifier verifier = new FactVerifier();
  private final String execution = UUID.randomUUID().toString();
  private final EvidenceLedger ledger = new EvidenceLedger(execution);
  private final Instant time = Instant.parse("2026-12-12T01:00:00Z");

  private EvidenceLedger.Evidence health() {
    return ledger.append(
        "health",
        new ReadOnlyToolExecutor.Result(
            "get_system_health",
            Map.of(),
            "SUCCESS",
            time,
            json.valueToTree(new RuntimeDiagnostics.Health("DOWN", "UP", "DOWN", time)),
            null));
  }

  private FactVerifier.Fact verify(EvidenceLedger.Evidence evidence, String path, JsonNode value) {
    return verifier.verify(
        execution, List.of(evidence), new FactVerifier.Claim(evidence.evidenceId(), path, value));
  }

  @Test
  void exactStatusFactIncludesItsCurrentEvidenceObservationAndCanonicalLabel() {
    var evidence = health();
    var fact = verify(evidence, "/database", json.getNodeFactory().textNode("DOWN"));
    assertThat(fact.evidenceId()).isEqualTo(evidence.evidenceId());
    assertThat(fact.value().asText()).isEqualTo("DOWN");
    assertThat(fact.observedAt()).isEqualTo(time);
    assertThat(fact.label()).isEqualTo("数据库访问链路状态");
    assertThat(fact.sourceFields()).containsExactly("/database");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "wrong-value",
        "unknown-reference",
        "foreign-execution",
        "unsupported-field",
        "wrong-type"
      })
  void existingReferenceAloneCannotValidateAnUnsupportedOrFalseClaim(String kind) {
    var evidence = health();
    var claim =
        new FactVerifier.Claim(
            kind.equals("unknown-reference") ? "E999" : evidence.evidenceId(),
            kind.equals("unsupported-field") ? "/password" : "/database",
            kind.equals("wrong-type")
                ? json.getNodeFactory().numberNode(0)
                : json.getNodeFactory().textNode(kind.equals("wrong-value") ? "UP" : "DOWN"));
    assertThatThrownBy(
            () ->
                verifier.verify(
                    kind.equals("foreign-execution") ? UUID.randomUUID().toString() : execution,
                    List.of(evidence),
                    claim))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void failedToolCannotSupportSuccessfulStatusOrNumericFacts() {
    var evidence =
        ledger.append(
            "failed",
            new ReadOnlyToolExecutor.Result(
                "get_system_health", Map.of(), "FAILED", time, null, "TOOL_TIMEOUT"));
    assertThatThrownBy(() -> verify(evidence, "/database", json.getNodeFactory().textNode("UP")))
        .hasMessage("UNVERIFIABLE_FACT");
    assertThat(verifier.facts(execution, evidence)).isEmpty();
  }

  private EvidenceLedger.Evidence metrics(
      long orders,
      long replays,
      long rejected,
      long failed,
      long inProgress,
      long inFlight,
      long latency,
      double totalLatency,
      Double sourceRate) {
    var snapshot =
        new PurchaseMetrics.Snapshot(
            time.minusSeconds(10),
            time,
            orders + replays + rejected + failed + inProgress + inFlight,
            orders,
            replays,
            rejected,
            inProgress,
            failed,
            inFlight,
            latency,
            totalLatency,
            totalLatency,
            sourceRate,
            Map.of());
    var data = json.createObjectNode();
    data.set("purchase", json.valueToTree(snapshot));
    data.put("purchaseWindow", "SINCE_COLLECTOR_START")
        .put("latencyUnit", "MILLISECONDS")
        .put("successRateIncludesReplay", true)
        .put("p95Available", false);
    return ledger.append(
        "metrics",
        new ReadOnlyToolExecutor.Result(
            "get_purchase_metrics", Map.of(), "SUCCESS", time, data, null));
  }

  @Test
  void successRateIsDerivedFromCountsIncludingReplayAndExcludingInProgressAndInFlight() {
    var evidence = metrics(1, 1, 1, 1, 100, 200, 104, 20, 0.99);
    var fact = verify(evidence, "/purchase/successRate", json.getNodeFactory().numberNode(0.5));
    assertThat(fact.value().decimalValue()).isEqualByComparingTo("0.500000");
    assertThat(fact.unit()).isEqualTo("RATIO_6DP");
    assertThat(fact.label()).contains("含重放", "排除处理中与在途");
    assertThat(fact.sourceFields())
        .containsExactly(
            "/purchase/newOrders",
            "/purchase/replays",
            "/purchase/businessRejections",
            "/purchase/systemFailures");
    assertThatThrownBy(
            () -> verify(evidence, "/purchase/successRate", json.getNodeFactory().numberNode(0.99)))
        .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void zeroDenominatorAndNoLatencySamplesRemainUnknownRatherThanZero() {
    var evidence = metrics(0, 0, 0, 0, 0, 5, 0, 0, null);
    assertThat(verify(evidence, "/purchase/successRate", json.nullNode()).value().isNull())
        .isTrue();
    assertThat(verify(evidence, "/purchase/meanLatencyMillis", json.nullNode()).value().isNull())
        .isTrue();
    assertThatThrownBy(
            () -> verify(evidence, "/purchase/successRate", json.getNodeFactory().numberNode(0)))
        .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void derivedRatiosUseDocumentedSixDecimalRoundingAndLargeSumsDoNotOverflow() {
    var evidence = metrics(1, 0, 2, 0, 0, 0, 3, 10, 1.0 / 3);
    assertThat(
            verify(
                    evidence,
                    "/purchase/successRate",
                    json.getNodeFactory().numberNode(new java.math.BigDecimal("0.333333")))
                .value()
                .decimalValue())
        .isEqualByComparingTo("0.333333");
    var data = (ObjectNode) evidence.data();
    var purchase = (ObjectNode) data.path("purchase");
    purchase
        .put("newOrders", Long.MAX_VALUE)
        .put("replays", Long.MAX_VALUE)
        .put("businessRejections", Long.MAX_VALUE)
        .put("systemFailures", Long.MAX_VALUE);
    var huge = new EvidenceLedger(UUID.randomUUID().toString());
    var record =
        huge.append(
            "huge",
            new ReadOnlyToolExecutor.Result(
                "get_purchase_metrics", Map.of(), "SUCCESS", time, data, null));
    assertThat(
            verifier
                .verify(
                    record.executionId(),
                    List.of(record),
                    new FactVerifier.Claim(
                        record.evidenceId(),
                        "/purchase/successRate",
                        json.getNodeFactory().numberNode(0.5)))
                .value()
                .decimalValue())
        .isEqualByComparingTo("0.5");
  }

  @Test
  void unavailablePoolCountsAreUnknownFactsAndNeverBecomeMeasuredZero() {
    var data =
        json.valueToTree(
            new RuntimeDiagnostics.Pool(false, time, null, null, null, null, "POOL_CLOSED"));
    var evidence =
        ledger.append(
            "pool",
            new ReadOnlyToolExecutor.Result(
                "get_database_pool_metrics", Map.of(), "SUCCESS", time, data, null));
    assertThat(verify(evidence, "/active", json.nullNode()).value().isNull()).isTrue();
    assertThatThrownBy(() -> verify(evidence, "/active", json.getNodeFactory().numberNode(0)))
        .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void aggregateFactKeepsValidatedFilterScopeAndDoesNotUseFirstPageAsTotal() {
    var data =
        json.valueToTree(
            new OrderStatistics(
                time, 0, 20, 25, new OrderStatistics.Totals(100, 80, 20, 3), List.of()));
    var evidence =
        ledger.append(
            "orders",
            new ReadOnlyToolExecutor.Result(
                "get_order_statistics", Map.of("eventId", 12L), "SUCCESS", time, data, null));
    var fact = verify(evidence, "/totals/confirmedOrders", json.getNodeFactory().numberNode(20));
    assertThat(fact.arguments()).containsExactlyEntriesOf(Map.of("eventId", 12L));
    assertThat(fact.label()).contains("全部匹配票种");
    assertThatThrownBy(
            () -> verify(evidence, "/totals/confirmedOrders", json.getNodeFactory().numberNode(0)))
        .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void compositeFactUsesItsComponentTimeAndCannotInferCausalityOrP95() {
    var data = json.createObjectNode();
    data.set("health", json.valueToTree(new RuntimeDiagnostics.Health("UP", "UP", "UP", time)));
    data.set(
        "pool",
        json.valueToTree(new RuntimeDiagnostics.Pool(true, time.plusSeconds(1), 1, 2, 3, 0, null)));
    var metrics = json.createObjectNode();
    metrics.set("purchase", json.valueToTree(new PurchaseMetrics().snapshot()));
    data.setAll(metrics);
    data.put("purchaseWindow", "SINCE_COLLECTOR_START")
        .put("latencyUnit", "MILLISECONDS")
        .put("successRateIncludesReplay", true)
        .put("p95Available", false);
    var evidence =
        ledger.append(
            "composite",
            new ReadOnlyToolExecutor.Result(
                "get_operational_diagnostics",
                Map.of(),
                "SUCCESS",
                time.plusSeconds(2),
                data,
                null));
    assertThat(verify(evidence, "/pool/active", json.getNodeFactory().numberNode(1)).observedAt())
        .isEqualTo(time.plusSeconds(1));
    for (var path : List.of("/pool/isBottleneck", "/purchase/p95", "/health/password"))
      assertThatThrownBy(() -> verify(evidence, path, json.getNodeFactory().numberNode(1)))
          .hasMessage("UNVERIFIABLE_FACT");
  }

  @Test
  void repeatedEvidenceIdsCannotCreateAmbiguousProvenance() {
    var evidence = health();
    assertThatThrownBy(
            () ->
                verifier.verify(
                    execution,
                    List.of(evidence, evidence),
                    new FactVerifier.Claim(
                        evidence.evidenceId(),
                        "/database",
                        json.getNodeFactory().textNode("DOWN"))))
        .hasMessage("UNVERIFIABLE_FACT");
  }
}
