package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TrustedAnswerAssembler {
  private final FactVerifier verifier;
  private final ObjectReader reader =
      new ObjectMapper(
              JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
          .reader()
          .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public TrustedAnswerAssembler(FactVerifier verifier) {
    this.verifier = verifier;
  }

  public Answer assemble(AgentConversation.Draft draft) {
    var evidence = draft.evidence();
    var limitations = new ArrayList<String>();
    limitations.add("仅为本次采集快照，不能确认持续瓶颈或购票失败的单一原因。");
    if (draft.modelMode() == ModelAdapter.Mode.MOCK) limitations.add("MOCK 为确定性协议模式，并非在线模型推理。");
    var ids = new HashSet<String>();
    if (evidence.size() > 10
        || evidence.stream()
            .anyMatch(
                e -> !draft.executionId().equals(e.executionId()) || !ids.add(e.evidenceId())))
      return new Answer(
          draft.executionId(),
          "FAILED",
          draft.modelMode(),
          "DETERMINISTIC",
          "证据作用域校验失败，无法判断。",
          List.of(),
          List.of(),
          List.of("证据作用域校验失败。"));
    List<FactVerifier.Fact> facts;
    boolean fallback = false;
    try {
      facts = claims(draft, evidence);
    } catch (java.io.IOException | IllegalArgumentException invalid) {
      fallback = true;
      facts = new ArrayList<>();
      for (var record : evidence) facts.addAll(verifier.facts(draft.executionId(), record));
      limitations.add("模型事实未通过验证，已改用本次证据生成确定性事实；模型原文未展示。");
    }
    boolean failed = evidence.stream().anyMatch(e -> !"SUCCESS".equals(e.status()));
    if (failed) limitations.add("部分工具未成功，失败或未知数据不能当作零值。");
    if (!"MODEL_FINISHED".equals(draft.stopReason()))
      limitations.add(stopReason(draft.stopReason()));
    if (evidence.isEmpty()) limitations.add("本次未获得工具证据，无法判断。");
    String status =
        facts.isEmpty()
            ? "FAILED"
            : (!fallback && !failed && "MODEL_FINISHED".equals(draft.stopReason())
                ? "COMPLETE"
                : "INCOMPLETE");
    String answer =
        facts.isEmpty()
            ? "本次没有可验证的业务事实，无法判断。"
            : facts.stream().map(this::render).collect(java.util.stream.Collectors.joining("\n"));
    String explanation = EvidenceExplanation.summarize(facts);
    if (!explanation.isEmpty()) answer = explanation + "\n依据：\n" + answer;
    return new Answer(
        draft.executionId(),
        status,
        draft.modelMode(),
        fallback ? "DETERMINISTIC" : "VERIFIED_CLAIMS",
        answer,
        facts,
        evidence,
        limitations);
  }

  private List<FactVerifier.Fact> claims(
      AgentConversation.Draft draft, List<EvidenceLedger.Evidence> evidence)
      throws java.io.IOException {
    String text = draft.untrustedModelText();
    if (text == null || text.length() > 65536) throw invalid();
    JsonNode root = reader.readTree(text);
    if (root == null || !root.isObject() || root.size() != 1 || !root.has("claims"))
      throw invalid();
    var claims = root.path("claims");
    if (!claims.isArray() || claims.isEmpty() || claims.size() > 40) throw invalid();
    var facts = new ArrayList<FactVerifier.Fact>();
    var unique = new HashSet<String>();
    for (var claim : claims) {
      if (!claim.isObject()
          || claim.size() != 3
          || !claim.has("value")
          || !claim.path("evidenceId").isTextual()
          || !claim.path("field").isTextual()) throw invalid();
      String id = claim.path("evidenceId").textValue();
      String field = claim.path("field").textValue();
      if (!id.matches("E[0-9a-f]{32}") || field.length() > 128 || !unique.add(id + ":" + field))
        throw invalid();
      facts.add(
          verifier.verify(
              draft.executionId(),
              evidence,
              new FactVerifier.Claim(id, field, claim.get("value"))));
    }
    return List.copyOf(facts);
  }

  private String render(FactVerifier.Fact fact) {
    var value = fact.value();
    String text;
    if (value.isNull())
      text =
          switch (fact.unit()) {
            case "RATIO_6DP" -> "无法计算（无已完成请求分母）";
            case "MILLISECONDS" -> "无法计算（无延迟样本）";
            default -> "不可用（未测得数值）";
          };
    else if (fact.unit().equals("RATIO_6DP"))
      text =
          value
                  .decimalValue()
                  .multiply(BigDecimal.valueOf(100))
                  .stripTrailingZeros()
                  .toPlainString()
              + "%";
    else if (value.isBoolean()) text = value.booleanValue() ? "是" : "否";
    else if (value.isNumber())
      text =
          value.decimalValue().stripTrailingZeros().toPlainString()
              + (fact.unit().equals("MILLISECONDS") ? " 毫秒" : "");
    else text = value.textValue();
    String scope = "";
    if (!fact.arguments().isEmpty()) {
      var parts = new ArrayList<String>();
      if (fact.arguments().containsKey("eventId"))
        parts.add("活动 #" + fact.arguments().get("eventId"));
      if (fact.arguments().containsKey("ticketTypeId"))
        parts.add("票种 #" + fact.arguments().get("ticketTypeId"));
      scope = "（筛选交集：" + String.join("，", parts) + "）";
    } else if (fact.field().startsWith("/totals/") || fact.field().equals("/totalElements"))
      scope = "（未限定活动或票种）";
    return fact.label()
        + scope
        + "："
        + text
        + "（采集 "
        + fact.observedAt()
        + "）["
        + fact.evidenceId()
        + "]";
  }

  private String stopReason(String reason) {
    return switch (reason) {
      case "OVERALL_TIMEOUT" -> "整体预算耗尽，仅展示已取得证据。";
      case "MODEL_TIMEOUT" -> "模型等待超时，仅展示已取得证据。";
      case "TOOL_TIMEOUT" -> "工具等待超时，仅展示已取得证据。";
      case "ROUND_LIMIT" -> "模型轮数已达上限。";
      case "TOOL_CALL_LIMIT" -> "工具调用次数已达上限。";
      case "EXECUTION_BUSY" -> "执行资源暂不可用。";
      case "INTERRUPTED" -> "本次执行已中断。";
      case "TOOL_REJECTED" -> "工具或参数不在允许范围。";
      case "TOOL_FAILED" -> "部分工具执行失败。";
      default -> "模型未完整结束，仅展示已取得证据。";
    };
  }

  private IllegalArgumentException invalid() {
    return new IllegalArgumentException("UNVERIFIABLE_ANSWER");
  }

  public record Answer(
      String executionId,
      String status,
      ModelAdapter.Mode modelMode,
      String answerMode,
      String answer,
      List<FactVerifier.Fact> facts,
      List<EvidenceLedger.Evidence> evidence,
      List<String> limitations) {
    public Answer {
      facts = List.copyOf(facts);
      evidence = List.copyOf(evidence);
      limitations = List.copyOf(limitations);
    }
  }
}
