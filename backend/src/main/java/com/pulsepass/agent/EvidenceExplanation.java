package com.pulsepass.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

final class EvidenceExplanation {
  private EvidenceExplanation() {}

  static String summarize(List<FactVerifier.Fact> facts) {
    var lines = new java.util.ArrayList<String>();
    String health = healthSummary(facts);
    if (!health.isEmpty()) lines.add(health);
    var groups =
        facts.stream()
            .collect(
                Collectors.groupingBy(
                    FactVerifier.Fact::evidenceId, LinkedHashMap::new, Collectors.toList()));
    for (var group : groups.values()) {
      var rate = field(group, "/purchase/successRate");
      if (rate != null)
        lines.add(
            "结论："
                + (rate.value().isNull()
                    ? "统计分母为零，暂时无法计算购票成功率。"
                    : "本次统计的购票成功率为"
                        + rate.value()
                            .decimalValue()
                            .multiply(java.math.BigDecimal.valueOf(100))
                            .stripTrailingZeros()
                            .toPlainString()
                        + "%（包含幂等重放，排除处理中与在途请求）。")
                + references(List.of(rate)));
      var pool =
          group.stream()
              .filter(f -> f.unit().equals("CONNECTIONS") || f.unit().equals("BOOLEAN"))
              .toList();
      if (!pool.isEmpty()) lines.add(poolSummary(pool));
      var stock = field(group, "/totals/availableStock");
      var orders = field(group, "/totals/confirmedOrders");
      var total = field(group, "/totalElements");
      if (stock != null || orders != null || total != null) {
        String text;
        if (total != null && total.value().asLong() == 0) text = "本次筛选未找到匹配票种，不能据此判断其他范围的销售情况。";
        else if (stock != null)
          text =
              (stock.value().asLong() == 0 ? "本次筛选范围内可售库存为零。" : "本次筛选范围内仍有可售库存。")
                  + "能否购票还需结合活动状态、售票时间和限购条件，库存快照不代表本次下单一定成功。";
        else text = "本次结果反映筛选范围内的当前订单状态；当前确认订单不包含已取消订单，不能直接作为历史累计成交量。";
        lines.add("结论：" + text + references(group));
      }
    }
    return String.join("\n", lines);
  }

  private static String poolSummary(List<FactVerifier.Fact> facts) {
    var available = ending(facts, "/available");
    var waiting = ending(facts, "/waiting");
    var active = ending(facts, "/active");
    var max = ending(facts, "/max");
    String text;
    if (available != null && !available.value().asBoolean()) text = "连接池数据不可用，无法判断连接池是否存在瓶颈。";
    else if (waiting != null && !waiting.value().isNull() && waiting.value().asLong() > 0)
      text = "当前快照出现连接等待；不能据此确认持续连接池瓶颈，建议结合连续采样与请求延迟进一步检查。";
    else if (active != null
        && max != null
        && !active.value().isNull()
        && !max.value().isNull()
        && max.value().asLong() > 0
        && active.value().asLong() >= max.value().asLong())
      text = "当前快照连接数已达到连接池上限；不能据此确认持续连接池瓶颈，建议继续观察等待连接和请求延迟。";
    else if (waiting != null && !waiting.value().isNull() && waiting.value().asLong() == 0)
      text = "当前快照未观察到连接等待；单次快照仍不能排除其他时刻的连接池瓶颈。";
    else text = "当前连接池指标不足，无法判断连接池是否存在瓶颈。";
    return "结论：" + text + references(facts);
  }

  private static FactVerifier.Fact field(List<FactVerifier.Fact> facts, String path) {
    return facts.stream().filter(f -> f.field().equals(path)).findFirst().orElse(null);
  }

  private static FactVerifier.Fact ending(List<FactVerifier.Fact> facts, String path) {
    return facts.stream().filter(f -> f.field().endsWith(path)).findFirst().orElse(null);
  }

  private static String healthSummary(List<FactVerifier.Fact> facts) {
    var health = facts.stream().filter(f -> f.unit().equals("STATUS")).toList();
    if (health.isEmpty()) return "";
    Map<String, List<FactVerifier.Fact>> groups =
        health.stream()
            .collect(
                Collectors.groupingBy(
                    FactVerifier.Fact::evidenceId, LinkedHashMap::new, Collectors.toList()));
    var verdicts = groups.values().stream().map(EvidenceExplanation::healthVerdict).toList();
    String explanation;
    if (verdicts.contains("UP") && verdicts.contains("DOWN"))
      explanation = "本次健康快照结论不一致，无法判断系统当前是否正常；请重新采集确认，不能挑选正常快照忽略异常。";
    else if (verdicts.contains("DOWN")) {
      explanation = "本次采集发现系统状态异常。";
      if (has(health, "database", "DOWN")) explanation += "数据库访问链路不可用，建议检查数据库可达性及连接配置；这不代表数据库已经损坏。";
      if (has(health, "service", "DOWN")) explanation += "服务健康检查未通过，建议检查服务运行状态。";
      explanation += "不能仅凭本次快照确定根因。";
    } else if (verdicts.stream().allMatch("UP"::equals))
      explanation = "本次采集时系统状态正常，服务和数据库访问均正常；这不保证所有业务操作都能成功。";
    else {
      explanation = "当前已校验事实不足或存在未知状态，无法判断系统整体是否正常。";
      if (has(health, "database", "UP")) explanation += "已取得的部分事实显示数据库访问正常，但不能据此判断整体健康。";
    }
    return "结论：" + explanation + references(health);
  }

  private static String healthVerdict(List<FactVerifier.Fact> facts) {
    if (facts.stream().anyMatch(f -> f.value().asText().equals("DOWN"))) return "DOWN";
    return has(facts, "status", "UP") && has(facts, "service", "UP") && has(facts, "database", "UP")
        ? "UP"
        : "UNKNOWN";
  }

  private static boolean has(List<FactVerifier.Fact> facts, String field, String value) {
    return facts.stream()
        .anyMatch(f -> f.field().endsWith("/" + field) && f.value().asText().equals(value));
  }

  private static String references(List<FactVerifier.Fact> facts) {
    return facts.stream()
        .map(FactVerifier.Fact::evidenceId)
        .distinct()
        .map(id -> "[" + id + "]")
        .collect(Collectors.joining());
  }
}
