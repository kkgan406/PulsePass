package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.diagnostics.RuntimeDiagnostics;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrustedAnswerAssemblerTest {
  private final ObjectMapper json =
      new ObjectMapper()
          .findAndRegisterModules()
          .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  private final TrustedAnswerAssembler assembler = new TrustedAnswerAssembler(new FactVerifier());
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

  private AgentConversation.Draft draft(
      String reason, String text, EvidenceLedger.Evidence... records) {
    var steps =
        java.util.Arrays.stream(records)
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
    return new AgentConversation.Draft(execution, ModelAdapter.Mode.MOCK, reason, 2, steps, text);
  }

  private String claim(EvidenceLedger.Evidence e, String value) {
    return "{\"claims\":[{\"evidenceId\":\""
        + e.evidenceId()
        + "\",\"field\":\"/database\",\"value\":\""
        + value
        + "\"}]}";
  }

  @Test
  void verifiedStructuredClaimsRenderOnlyApplicationLabelsValuesTimesAndCurrentReferences()
      throws Exception {
    var evidence = health();
    var answer = assembler.assemble(draft("MODEL_FINISHED", claim(evidence, "DOWN"), evidence));
    assertThat(answer.status()).isEqualTo("COMPLETE");
    assertThat(answer.answerMode()).isEqualTo("VERIFIED_CLAIMS");
    assertThat(answer.modelMode()).isEqualTo(ModelAdapter.Mode.MOCK);
    assertThat(answer.answer())
        .contains("数据库访问链路状态：DOWN", time.toString(), "[" + evidence.evidenceId() + "]");
    assertThat(answer.facts()).hasSize(1);
    assertThat(answer.evidence()).containsExactly(evidence);
    assertThat(answer.limitations()).anySatisfy(text -> assertThat(text).contains("MOCK"));
    assertThat(json.writeValueAsString(answer)).doesNotContain("untrustedModelText");
    assertThatThrownBy(() -> answer.facts().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "prose",
        "wrong-value",
        "foreign-id",
        "extra-text",
        "duplicate-key",
        "duplicate-claim",
        "empty",
        "wrong-type"
      })
  void malformedOrUnverifiableTextFallsBackWithoutShowingAnyUntrustedNarrative(String kind) {
    var evidence = health();
    String text = claim(evidence, "DOWN");
    text =
        switch (kind) {
          case "prose" -> "API_KEY=secret-value，成功率100%，数据库UP，[E999]";
          case "wrong-value" -> claim(evidence, "UP");
          case "foreign-id" -> text.replace(evidence.evidenceId(), "E999");
          case "extra-text" ->
              text.substring(0, text.length() - 1) + ",\"answer\":\"secret-value\"}";
          case "duplicate-key" -> text.replace("\"claims\":", "\"claims\":[],\"claims\":");
          case "duplicate-claim" ->
              text.replace(
                  "]}", "," + text.substring(text.indexOf('[') + 1, text.lastIndexOf(']')) + "]}");
          case "empty" -> "{\"claims\":[]}";
          default -> text.replace("\"DOWN\"", "0");
        };
    var answer = assembler.assemble(draft("MODEL_FINISHED", text, evidence));
    assertThat(answer.status()).isEqualTo("INCOMPLETE");
    assertThat(answer.answerMode()).isEqualTo("DETERMINISTIC");
    assertThat(answer.answer())
        .contains("数据库访问链路状态：DOWN")
        .doesNotContain("secret-value", "100%", "E999", "API_KEY");
    assertThat(answer.limitations()).anySatisfy(value -> assertThat(value).contains("模型事实未通过验证"));
  }

  @Test
  void mixedValidAndInvalidClaimsDiscardEntireModelSelection() {
    var evidence = health();
    var text =
        claim(evidence, "DOWN")
            .replace("]}", ",{\"evidenceId\":\"E999\",\"field\":\"/database\",\"value\":\"UP\"}]}");
    var answer = assembler.assemble(draft("MODEL_FINISHED", text, evidence));
    assertThat(answer.answerMode()).isEqualTo("DETERMINISTIC");
    assertThat(answer.facts()).hasSize(3);
  }

  @Test
  void timeoutKeepsObtainedFactsAndExplicitIncompleteReason() {
    var evidence = health();
    var answer = assembler.assemble(draft("OVERALL_TIMEOUT", null, evidence));
    assertThat(answer.status()).isEqualTo("INCOMPLETE");
    assertThat(answer.evidence()).hasSize(1);
    assertThat(answer.answer()).contains("数据库访问链路状态：DOWN");
    assertThat(answer.limitations()).anySatisfy(text -> assertThat(text).contains("整体预算耗尽"));
  }

  @Test
  void noEvidenceCannotTurnConfidentModelTextIntoFacts() {
    var answer = assembler.assemble(draft("MODEL_FINISHED", "数据库UP，成功率100%"));
    assertThat(answer.status()).isEqualTo("FAILED");
    assertThat(answer.facts()).isEmpty();
    assertThat(answer.answer()).contains("无法判断").doesNotContain("100%", "UP");
  }

  @Test
  void failedEvidenceCannotSupportHealthyClaimOrZeroMetrics() {
    var record =
        ledger.append(
            "failed",
            new ReadOnlyToolExecutor.Result(
                "get_system_health", Map.of(), "FAILED", time, null, "TOOL_TIMEOUT"));
    var answer = assembler.assemble(draft("TOOL_TIMEOUT", claim(record, "UP"), record));
    assertThat(answer.status()).isEqualTo("FAILED");
    assertThat(answer.facts()).isEmpty();
    assertThat(answer.evidence()).containsExactly(record);
    assertThat(answer.answer()).doesNotContain("UP", "0%");
    assertThat(answer.limitations()).anySatisfy(text -> assertThat(text).contains("工具等待超时"));
  }

  @Test
  void nullPoolValuesRenderAsUnavailableAndNeverAsMeasuredZero() {
    var record =
        ledger.append(
            "pool",
            new ReadOnlyToolExecutor.Result(
                "get_database_pool_metrics",
                Map.of(),
                "SUCCESS",
                time,
                json.valueToTree(
                    new RuntimeDiagnostics.Pool(
                        false, time, null, null, null, null, "POOL_CLOSED")),
                null));
    var answer = assembler.assemble(draft("MODEL_FINISHED", "不可校验的解释", record));
    assertThat(answer.answer()).contains("活跃连接：不可用").doesNotContain("活跃连接：0");
    assertThat(answer.limitations()).anySatisfy(text -> assertThat(text).contains("不能确认持续瓶颈"));
  }
}
