package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ToolCatalogTest {
  private final ToolCatalog catalog = new ToolCatalog();

  @Test
  void declaresExactlyTheFiveReadOnlyCapabilitiesWithClosedObjectSchemas() {
    assertThat(catalog.definitions())
        .extracting(ToolCatalog.Definition::name)
        .containsExactly(
            "get_system_health",
            "get_purchase_metrics",
            "get_database_pool_metrics",
            "get_order_statistics",
            "get_operational_diagnostics");
    assertThat(catalog.definitions())
        .allSatisfy(
            definition -> {
              assertThat(definition.description()).isNotBlank();
              assertThat(definition.parameters().path("type").asText()).isEqualTo("object");
              assertThat(definition.parameters().path("additionalProperties").asBoolean(true))
                  .isFalse();
              assertThat(definition.parameters().path("properties").has("sql")).isFalse();
              assertThat(definition.parameters().path("properties").has("url")).isFalse();
            });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "get_system_health",
        "get_purchase_metrics",
        "get_database_pool_metrics",
        "get_operational_diagnostics"
      })
  void noArgumentToolsAcceptAnEmptyObjectOnly(String name) {
    var call = catalog.validate(name, "{}");
    assertThat(call.tool()).isNotNull();
    assertThat(call.tool().wireName()).isEqualTo(name);
    assertThat(call.arguments()).isEmpty();
    assertThatThrownBy(() -> catalog.validate(name, "{\"role\":\"ADMIN\"}"))
        .isInstanceOfSatisfying(
            ToolCallException.class, e -> assertThat(e.code()).isEqualTo("INVALID_TOOL_ARGUMENTS"));
  }

  @Test
  void normalizesOptionalPositiveBigintFiltersWithoutTrustingFieldOrder() {
    var call =
        catalog.validate(
            "get_order_statistics", " { \"ticketTypeId\": 9, \"eventId\": 9223372036854775807 } ");
    assertThat(call.tool()).isEqualTo(ToolCatalog.Tool.ORDER_STATISTICS);
    assertThat(call.arguments()).isEqualTo(Map.of("eventId", Long.MAX_VALUE, "ticketTypeId", 9L));
    assertThatThrownBy(() -> call.arguments().put("userId", 1L))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void emptyStatisticsFiltersMeanARealGlobalAggregate() {
    var call = catalog.validate("get_order_statistics", "{}");
    assertThat(call.tool()).isEqualTo(ToolCatalog.Tool.ORDER_STATISTICS);
    assertThat(call.arguments()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"execute_sql", "get_system_health; restart", "GET_SYSTEM_HEALTH"})
  void arbitraryOrWriteToolNamesAreRejected(String name) {
    assertThatThrownBy(() -> catalog.validate(name, "{}"))
        .isInstanceOfSatisfying(
            ToolCallException.class, e -> assertThat(e.code()).isEqualTo("UNKNOWN_TOOL"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "null",
        "[]",
        "\"select * from app_user\"",
        "{\"sql\":\"UPDATE ticket_type\"}",
        "{\"eventId\":0}",
        "{\"eventId\":-1}",
        "{\"eventId\":1.0}",
        "{\"eventId\":1e0}",
        "{\"eventId\":9223372036854775808}",
        "{\"eventId\":\"1\"}",
        "{\"eventId\":null}",
        "{\"eventId\":1,\"eventId\":2}",
        "{} {}",
        "{\"url\":\"http://example.invalid\"}",
        "{\"page\":1}"
      })
  void rejectsInvalidUnknownDuplicateOrTrailingParameters(String arguments) {
    assertThatThrownBy(() -> catalog.validate("get_order_statistics", arguments))
        .isInstanceOfSatisfying(
            ToolCallException.class, e -> assertThat(e.code()).isEqualTo("INVALID_TOOL_ARGUMENTS"));
  }

  @Test
  void changingReturnedSchemasCannotAlterValidationOrLaterDefinitions() {
    assertThat(catalog.definitions()).hasSize(5);
    ((ObjectNode) catalog.definitions().getFirst().parameters()).put("additionalProperties", true);
    assertThat(
            catalog
                .definitions()
                .getFirst()
                .parameters()
                .path("additionalProperties")
                .asBoolean(true))
        .isFalse();
    assertThatThrownBy(() -> catalog.validate("get_system_health", "{\"sql\":\"DELETE\"}"))
        .isInstanceOf(ToolCallException.class);
  }

  @Test
  void oversizedArgumentsAreRejectedBeforeParsing() {
    assertThatThrownBy(() -> catalog.validate("get_order_statistics", " ".repeat(4097)))
        .isInstanceOfSatisfying(
            ToolCallException.class, e -> assertThat(e.code()).isEqualTo("INVALID_TOOL_ARGUMENTS"));
  }
}
