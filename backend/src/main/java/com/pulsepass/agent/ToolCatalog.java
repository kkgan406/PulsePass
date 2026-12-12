package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class ToolCatalog {
  public enum Tool {
    SYSTEM_HEALTH("get_system_health"),
    PURCHASE_METRICS("get_purchase_metrics"),
    DATABASE_POOL("get_database_pool_metrics"),
    ORDER_STATISTICS("get_order_statistics"),
    OPERATIONAL_DIAGNOSTICS("get_operational_diagnostics");
    private final String name;

    Tool(String name) {
      this.name = name;
    }

    public String wireName() {
      return name;
    }
  }

  public record Definition(String name, String description, JsonNode parameters) {
    public Definition {
      parameters = parameters.deepCopy();
    }

    @Override
    public JsonNode parameters() {
      return parameters.deepCopy();
    }
  }

  public record Call(Tool tool, Map<String, Long> arguments) {
    public Call {
      arguments = Map.copyOf(arguments);
    }
  }

  private final ObjectMapper json =
      new ObjectMapper(
          JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build());
  private final ObjectReader argumentsReader =
      json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public List<Definition> definitions() {
    return Arrays.stream(Tool.values())
        .map(
            tool -> {
              var schema = json.createObjectNode();
              schema.put("type", "object").put("additionalProperties", false);
              var properties = schema.putObject("properties");
              schema.putArray("required");
              if (tool == Tool.ORDER_STATISTICS) {
                for (var name : List.of("eventId", "ticketTypeId")) {
                  properties
                      .putObject(name)
                      .put("type", "integer")
                      .put("minimum", 1)
                      .put("maximum", Long.MAX_VALUE);
                }
              }
              String description =
                  switch (tool) {
                    case SYSTEM_HEALTH -> "读取应用存活状态与真实数据库访问链路状态，不执行修复";
                    case PURCHASE_METRICS -> "读取采集器启动以来的购票计数、重放、拒绝、失败与服务内延迟";
                    case DATABASE_POOL -> "读取连接池瞬时读数；不可用时返回明确原因和 null，不当作零";
                    case ORDER_STATISTICS -> "按可选活动与票种交集读取持久化全量汇总，明细只预览前20个票种";
                    case OPERATIONAL_DIAGNOSTICS -> "综合读取健康、连接池和购票指标，各部分有独立采集时间";
                  };
              return new Definition(tool.wireName(), description, schema);
            })
        .toList();
  }

  public Call validate(String name, String arguments) {
    var tool =
        Arrays.stream(Tool.values())
            .filter(candidate -> candidate.wireName().equals(name))
            .findFirst()
            .orElseThrow(() -> new ToolCallException("UNKNOWN_TOOL"));
    if (arguments == null || arguments.length() > 4096)
      throw new ToolCallException("INVALID_TOOL_ARGUMENTS");
    JsonNode data;
    try {
      data = argumentsReader.readTree(arguments);
    } catch (IOException invalid) {
      throw new ToolCallException("INVALID_TOOL_ARGUMENTS");
    }
    if (data == null || !data.isObject()) throw new ToolCallException("INVALID_TOOL_ARGUMENTS");
    var normalized = new LinkedHashMap<String, Long>();
    var fields = data.fields();
    while (fields.hasNext()) {
      var field = fields.next();
      var value = field.getValue();
      if (tool != Tool.ORDER_STATISTICS
          || !List.of("eventId", "ticketTypeId").contains(field.getKey())
          || !value.isIntegralNumber()
          || !value.canConvertToLong()
          || value.longValue() <= 0) {
        throw new ToolCallException("INVALID_TOOL_ARGUMENTS");
      }
      normalized.put(field.getKey(), value.longValue());
    }
    return new Call(tool, normalized);
  }
}
