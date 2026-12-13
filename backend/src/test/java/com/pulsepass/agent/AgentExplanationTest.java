package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AgentExplanationTest {
  final String execution = UUID.randomUUID().toString();
  final ObjectMapper json =
      new ObjectMapper()
          .findAndRegisterModules()
          .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  final EvidenceLedger ledger = new EvidenceLedger(execution);
  final TrustedAnswerAssembler assembler = new TrustedAnswerAssembler(new FactVerifier());
  final Instant time = Instant.parse("2026-12-13T07:00:00Z");

  EvidenceLedger.Evidence health(String status, String service, String db) {
    return ledger.append(
        "health" + UUID.randomUUID(),
        new ReadOnlyToolExecutor.Result(
            "get_system_health",
            Map.of(),
            "SUCCESS",
            time,
            json.valueToTree(new RuntimeDiagnostics.Health(status, service, db, time)),
            null));
  }

  TrustedAnswerAssembler.Answer answer(String text, EvidenceLedger.Evidence... evidence) {
    var steps =
        Arrays.stream(evidence)
            .map(
                e ->
                    new AgentConversation.ToolStep(
                        e.callId(),
                        new ReadOnlyToolExecutor.Result(
                            e.tool(),
                            e.arguments(),
                            e.status(),
                            e.recordedAt(),
                            e.data(),
                            e.errorCode()),
                        e))
            .toList();
    return assembler.assemble(
        new AgentConversation.Draft(
            execution, ModelAdapter.Mode.MOCK, "MODEL_FINISHED", 2, steps, text));
  }

  String claims(EvidenceLedger.Evidence e, String... fields) {
    var root = json.createObjectNode();
    var claims = root.putArray("claims");
    for (var field : fields)
      claims
          .addObject()
          .put("evidenceId", e.evidenceId())
          .put("field", field)
          .set("value", e.data().at(field));
    return root.toString();
  }

  @Test
  void allHealthyFieldsGiveDirectNormalConclusionBeforeFacts() {
    var e = health("UP", "UP", "UP");
    var a = answer(claims(e, "/status", "/service", "/database"), e);
    assertThat(a.status()).isEqualTo("COMPLETE");
    assertThat(a.answer())
        .startsWith("结论：本次采集时系统状态正常")
        .contains("[" + e.evidenceId() + "]", "服务和数据库访问均正常", "采集 " + time);
    assertThat(a.answer()).doesNotContain("所有业务均正常", "保证购票成功");
  }

  @Test
  void databaseDownExplainsAbnormalAccessWithoutInventingItsCause() {
    var e = health("DOWN", "UP", "DOWN");
    var a = answer(claims(e, "/status", "/service", "/database"), e);
    assertThat(a.answer()).startsWith("结论：本次采集发现系统状态异常").contains("数据库访问链路不可用", "不能仅凭本次快照确定根因");
    assertThat(a.answer()).doesNotContain("系统状态正常", "数据库已损坏");
  }

  @Test
  void partialAndUnknownHealthCannotClaimWholeSystemHealthy() {
    var e = health("UP", "UP", "UP");
    assertThat(answer(claims(e, "/database"), e).answer())
        .contains("数据库访问正常", "无法判断系统整体是否正常")
        .doesNotContain("系统状态正常");
    e = health("UNKNOWN", "UP", "UNKNOWN");
    assertThat(answer(claims(e, "/status", "/service", "/database"), e).answer())
        .contains("无法判断系统整体是否正常")
        .doesNotContain("系统状态正常");
  }

  @Test
  void conflictingSnapshotsAreNotCherryPickedAsHealthy() {
    var up = health("UP", "UP", "UP");
    var down = health("DOWN", "UP", "DOWN");
    var a = answer("invalid", up, down);
    assertThat(a.answer())
        .contains("健康快照结论不一致", "[" + up.evidenceId() + "]", "[" + down.evidenceId() + "]")
        .doesNotContain("系统状态正常");
    assertThat(a.status()).isEqualTo("INCOMPLETE");
  }

  @Test
  void modelNarrativeAndFailedToolsNeverBecomeHealthConclusions() {
    var e =
        ledger.append(
            "failed",
            new ReadOnlyToolExecutor.Result(
                "get_system_health", Map.of(), "FAILED", time, null, "TOOL_TIMEOUT"));
    var a = answer("系统正常，数据库已修好，secret-value", e);
    assertThat(a.answer()).contains("无法判断").doesNotContain("系统状态正常", "secret-value", "已修好");
    assertThat(a.status()).isEqualTo("FAILED");
  }

  EvidenceLedger.Evidence tool(String name, Map<String, Long> args, Object data) {
    return ledger.append(
        name + UUID.randomUUID(),
        new ReadOnlyToolExecutor.Result(name, args, "SUCCESS", time, json.valueToTree(data), null));
  }

  EvidenceLedger.Evidence metrics(boolean empty) {
    var snapshot =
        new com.pulsepass.diagnostics.PurchaseMetrics.Snapshot(
            time.minusSeconds(10),
            time,
            empty ? 0 : 4,
            empty ? 0 : 1,
            empty ? 0 : 1,
            empty ? 0 : 1,
            0,
            empty ? 0 : 1,
            0,
            empty ? 0 : 4,
            empty ? 0 : 20,
            empty ? 0 : 10,
            empty ? null : 0.5,
            Map.of());
    return tool(
        "get_purchase_metrics",
        Map.of(),
        Map.of(
            "purchase",
            snapshot,
            "purchaseWindow",
            "SINCE_COLLECTOR_START",
            "latencyUnit",
            "MILLISECONDS",
            "successRateIncludesReplay",
            true,
            "p95Available",
            false));
  }

  @Test
  void successRateAnswersTheQuestionWithItsActualPercentageAndScope() {
    var e = metrics(false);
    var a = answer(claims(e, "/purchase/successRate"), e);
    assertThat(a.answer()).startsWith("结论：本次统计的购票成功率为50%").contains("包含幂等重放", "排除处理中与在途请求");
  }

  @Test
  void zeroDenominatorExplainsUnknownInsteadOfZeroPercent() {
    var e = metrics(true);
    var a = answer(claims(e, "/purchase/successRate"), e);
    assertThat(a.answer()).contains("统计分母为零，暂时无法计算购票成功率").doesNotContain("成功率为0%");
  }

  @Test
  void poolExplainsWaitingOrCurrentAbsenceWithoutClaimingPersistentBottleneck() {
    var e =
        tool(
            "get_database_pool_metrics",
            Map.of(),
            new RuntimeDiagnostics.Pool(true, time, 10, 0, 10, 1, null));
    assertThat(answer("invalid", e).answer()).contains("当前快照出现连接等待", "不能据此确认持续连接池瓶颈");
    e =
        tool(
            "get_database_pool_metrics",
            Map.of(),
            new RuntimeDiagnostics.Pool(true, time, 2, 8, 10, 0, null));
    assertThat(answer("invalid", e).answer()).contains("当前快照未观察到连接等待").doesNotContain("不存在瓶颈");
    e =
        tool(
            "get_database_pool_metrics",
            Map.of(),
            new RuntimeDiagnostics.Pool(false, time, null, null, null, null, "POOL_CLOSED"));
    assertThat(answer("invalid", e).answer())
        .contains("连接池数据不可用，无法判断连接池是否存在瓶颈")
        .doesNotContain("连接池正常");
  }

  @Test
  void stockExplainsMatchingScopeWithoutGuaranteeingPurchaseSuccess() {
    for (long stock : List.of(0L, 2L)) {
      var e =
          tool(
              "get_order_statistics",
              Map.of("ticketTypeId", 7L),
              Map.of(
                  "page",
                  0,
                  "size",
                  20,
                  "items",
                  List.of(
                      Map.of(
                          "eventId",
                          1,
                          "ticketTypeId",
                          7,
                          "eventStatus",
                          "PUBLISHED",
                          "totalStock",
                          3,
                          "availableStock",
                          stock,
                          "confirmedOrders",
                          3 - stock,
                          "cancelledOrders",
                          0)),
                  "observedAt",
                  time,
                  "totalElements",
                  1,
                  "totals",
                  Map.of(
                      "totalStock",
                      3,
                      "availableStock",
                      stock,
                      "confirmedOrders",
                      3 - stock,
                      "cancelledOrders",
                      0)));
      var a = answer("invalid", e);
      assertThat(a.answer())
          .contains(stock == 0 ? "本次筛选范围内可售库存为零" : "本次筛选范围内仍有可售库存", "活动状态、售票时间和限购条件")
          .doesNotContain("保证购票成功");
    }
  }

  @Test
  void compositeHealthUsesItsHealthPrefixAndKeepsTimeAndReferences() {
    var data = (com.fasterxml.jackson.databind.node.ObjectNode) metrics(false).data();
    data.set("health", json.valueToTree(new RuntimeDiagnostics.Health("UP", "UP", "UP", time)));
    data.set("pool", json.valueToTree(new RuntimeDiagnostics.Pool(true, time, 1, 9, 10, 0, null)));
    var e = tool("get_operational_diagnostics", Map.of(), data);
    var a = answer(claims(e, "/health/status", "/health/service", "/health/database"), e);
    assertThat(a.answer())
        .startsWith("结论：本次采集时系统状态正常")
        .contains("[" + e.evidenceId() + "]", time.toString());
  }
}
