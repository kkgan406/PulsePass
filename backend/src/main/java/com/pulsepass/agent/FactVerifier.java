package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class FactVerifier {
  public record Claim(String evidenceId, String field, JsonNode value) {
    public Claim {
      value = value == null ? null : value.deepCopy();
    }

    @Override
    public JsonNode value() {
      return value == null ? null : value.deepCopy();
    }
  }

  public record Fact(
      String evidenceId,
      String field,
      JsonNode value,
      String label,
      String unit,
      Instant observedAt,
      Map<String, Long> arguments,
      List<String> sourceFields) {
    public Fact {
      value = value.deepCopy();
      arguments = Map.copyOf(arguments);
      sourceFields = List.copyOf(sourceFields);
    }

    @Override
    public JsonNode value() {
      return value.deepCopy();
    }
  }

  public Fact verify(String executionId, List<EvidenceLedger.Evidence> evidence, Claim claim) {
    if (claim == null || claim.value() == null || evidence == null || evidence.size() > 10)
      throw invalid();
    var ids = new HashSet<String>();
    for (var record : evidence) {
      if (!record.executionId().equals(executionId) || !ids.add(record.evidenceId()))
        throw invalid();
    }
    var source =
        evidence.stream()
            .filter(e -> e.evidenceId().equals(claim.evidenceId()))
            .findFirst()
            .orElseThrow(this::invalid);
    var fact =
        facts(executionId, source).stream()
            .filter(f -> f.field().equals(claim.field()))
            .findFirst()
            .orElseThrow(this::invalid);
    var expected = fact.value();
    var actual = claim.value();
    boolean equal =
        expected.isNumber() && actual.isNumber()
            ? expected.decimalValue().compareTo(actual.decimalValue()) == 0
            : expected.equals(actual);
    if (!equal) throw invalid();
    return fact;
  }

  public List<Fact> facts(String executionId, EvidenceLedger.Evidence evidence) {
    if (evidence == null
        || !evidence.executionId().equals(executionId)
        || !evidence.evidenceId().matches("E[0-9a-f]{32}")) throw invalid();
    if (!"SUCCESS".equals(evidence.status())) return List.of();
    var data = evidence.data();
    if (data == null) throw invalid();
    var specs = new ArrayList<Spec>();
    switch (evidence.tool()) {
      case "get_system_health" -> health(specs, "");
      case "get_database_pool_metrics" -> pool(specs, "");
      case "get_purchase_metrics" -> purchase(specs);
      case "get_order_statistics" -> {
        specs.add(new Spec("/totalElements", "全部匹配票种数", "COUNT"));
        for (var item :
            List.of(
                new String[] {"totalStock", "总库存"},
                new String[] {"availableStock", "可售库存"},
                new String[] {"confirmedOrders", "当前确认订单"},
                new String[] {"cancelledOrders", "历史取消订单"}))
          specs.add(new Spec("/totals/" + item[0], "全部匹配票种的" + item[1], "COUNT"));
      }
      case "get_operational_diagnostics" -> {
        health(specs, "/health");
        pool(specs, "/pool");
        purchase(specs);
      }
      default -> throw invalid();
    }
    var facts = new ArrayList<Fact>();
    for (var spec : specs) {
      if (spec.unit().equals("OPTIONAL_COUNT") && data.at(spec.field()).isMissingNode()) continue;
      JsonNode value;
      List<String> sources = List.of(spec.field());
      if (spec.field().equals("/purchase/successRate")) {
        sources =
            List.of(
                "/purchase/newOrders",
                "/purchase/replays",
                "/purchase/businessRejections",
                "/purchase/systemFailures");
        BigInteger success = integer(data, sources.get(0)).add(integer(data, sources.get(1)));
        BigInteger denominator =
            success.add(integer(data, sources.get(2))).add(integer(data, sources.get(3)));
        value =
            denominator.signum() == 0
                ? NullNode.instance
                : DecimalNode.valueOf(
                    new BigDecimal(success)
                        .divide(new BigDecimal(denominator), 6, RoundingMode.HALF_EVEN));
      } else if (spec.field().equals("/purchase/meanLatencyMillis")) {
        sources = List.of("/purchase/totalLatencyMillis", "/purchase/latencyCount");
        var count = integer(data, sources.get(1));
        value =
            count.signum() == 0
                ? NullNode.instance
                : DecimalNode.valueOf(
                    data.at(sources.get(0))
                        .decimalValue()
                        .divide(new BigDecimal(count), 6, RoundingMode.HALF_EVEN));
      } else if (spec.field().equals("/purchase/maxLatencyMillis")
          && integer(data, "/purchase/latencyCount").signum() == 0) {
        sources = List.of("/purchase/maxLatencyMillis", "/purchase/latencyCount");
        value = NullNode.instance;
      } else {
        value = data.at(spec.field());
        if (value.isMissingNode() || value.isContainerNode()) throw invalid();
      }
      Instant observed = evidence.observedAt();
      if (evidence.tool().equals("get_operational_diagnostics")) {
        String section =
            spec.field().startsWith("/health/")
                ? "health"
                : spec.field().startsWith("/pool/") ? "pool" : "purchase";
        observed = Instant.parse(data.path(section).path("observedAt").asText());
      }
      if (observed == null) throw invalid();
      facts.add(
          new Fact(
              evidence.evidenceId(),
              spec.field(),
              value,
              spec.label(),
              spec.unit().equals("OPTIONAL_COUNT") ? "COUNT" : spec.unit(),
              observed,
              evidence.arguments(),
              sources));
    }
    return List.copyOf(facts);
  }

  private record Spec(String field, String label, String unit) {}

  private void health(List<Spec> specs, String prefix) {
    specs.add(new Spec(prefix + "/status", "总体健康状态", "STATUS"));
    specs.add(new Spec(prefix + "/service", "服务存活状态", "STATUS"));
    specs.add(new Spec(prefix + "/database", "数据库访问链路状态", "STATUS"));
  }

  private void pool(List<Spec> specs, String prefix) {
    specs.add(new Spec(prefix + "/available", "连接池指标可用", "BOOLEAN"));
    for (var item :
        List.of(
            new String[] {"active", "活跃连接"},
            new String[] {"idle", "空闲连接"},
            new String[] {"max", "最大连接"},
            new String[] {"waiting", "等待连接"}))
      specs.add(new Spec(prefix + "/" + item[0], item[1], "CONNECTIONS"));
  }

  private void purchase(List<Spec> specs) {
    for (var item :
        List.of(
            new String[] {"requests", "请求数"},
            new String[] {"newOrders", "新订单数"},
            new String[] {"replays", "幂等重放数"},
            new String[] {"businessRejections", "业务拒绝数"},
            new String[] {"systemFailures", "系统失败数"},
            new String[] {"inProgressResponses", "处理中响应数"},
            new String[] {"inFlight", "在途数"},
            new String[] {"latencyCount", "已完成延迟样本数"}))
      specs.add(new Spec("/purchase/" + item[0], "采集器启动以来的购票" + item[1], "COUNT"));
    specs.add(new Spec("/purchase/successRate", "购票成功率（含重放，排除处理中与在途，采集器启动以来）", "RATIO_6DP"));
    specs.add(new Spec("/purchase/meanLatencyMillis", "已完成购票样本平均服务内延迟", "MILLISECONDS"));
    specs.add(new Spec("/purchase/maxLatencyMillis", "已完成购票样本最大服务内延迟", "MILLISECONDS"));
    var labels =
        Map.of(
            "OUT_OF_STOCK",
            "售罄",
            "LIMIT_REACHED",
            "限购",
            "EVENT_NOT_ON_SALE",
            "活动不可售",
            "TICKET_TYPE_NOT_FOUND",
            "票种不存在",
            "IDEMPOTENCY_CONFLICT",
            "幂等冲突",
            "INVALID_REQUEST",
            "参数无效",
            "OTHER",
            "其他");
    for (var reason :
        List.of(
            "OUT_OF_STOCK",
            "LIMIT_REACHED",
            "EVENT_NOT_ON_SALE",
            "TICKET_TYPE_NOT_FOUND",
            "IDEMPOTENCY_CONFLICT",
            "INVALID_REQUEST",
            "OTHER"))
      specs.add(
          new Spec(
              "/purchase/rejectionReasons/" + reason,
              "购票业务拒绝：" + labels.get(reason),
              "OPTIONAL_COUNT"));
  }

  private BigInteger integer(JsonNode data, String path) {
    var value = data.at(path);
    if (!value.isIntegralNumber() || value.bigIntegerValue().signum() < 0) throw invalid();
    return value.bigIntegerValue();
  }

  private IllegalArgumentException invalid() {
    return new IllegalArgumentException("UNVERIFIABLE_FACT");
  }
}
