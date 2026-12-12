package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.diagnostics.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

class ReadOnlyToolExecutorTest {
  private final RuntimeDiagnostics runtime = mock(RuntimeDiagnostics.class);
  private final PurchaseMetrics purchases = new PurchaseMetrics();
  private final OrderStatisticsService statistics = mock(OrderStatisticsService.class);
  private final ReadOnlyToolExecutor executor =
      new ReadOnlyToolExecutor(
          new ToolCatalog(),
          runtime,
          purchases,
          statistics,
          new ObjectMapper().findAndRegisterModules());
  private final Instant time = Instant.parse("2026-12-12T00:00:00Z");

  @AfterEach
  void clearIdentity() {
    SecurityContextHolder.clearContext();
  }

  private void admin() {
    identity(new AccountPrincipal(1, "admin", "hash", "ADMIN"), "ROLE_ADMIN");
  }

  private void identity(Object principal, String authority) {
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList(authority)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "user", "generic", "mismatched", "unauthenticated"})
  void deniesUntrustedOrNonAdminIdentityBeforeParsingOrReading(String kind) {
    switch (kind) {
      case "user" -> identity(new AccountPrincipal(2, "user", "hash", "USER"), "ROLE_USER");
      case "generic" -> identity("admin", "ROLE_ADMIN");
      case "mismatched" -> identity(new AccountPrincipal(1, "admin", "hash", "ADMIN"), "ROLE_USER");
      case "unauthenticated" ->
          SecurityContextHolder.getContext()
              .setAuthentication(
                  UsernamePasswordAuthenticationToken.unauthenticated(
                      new AccountPrincipal(1, "admin", "hash", "ADMIN"), null));
      default -> SecurityContextHolder.clearContext();
    }
    assertThatThrownBy(() -> executor.execute("sql", "invalid"))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(runtime, statistics);
    assertThat(purchases.snapshot().requests()).isZero();
  }

  @Test
  void rejectsInvalidModelParametersBeforeCallingAnyService() {
    admin();
    assertThatThrownBy(() -> executor.execute("get_order_statistics", "{\"sql\":\"DELETE\"}"))
        .isInstanceOf(ToolCallException.class);
    assertThatThrownBy(() -> executor.execute("shell", "{}")).isInstanceOf(ToolCallException.class);
    verifyNoInteractions(runtime, statistics);
  }

  @Test
  void downHealthIsSuccessfulObservationWithItsOriginalTime() {
    admin();
    when(runtime.health()).thenReturn(new RuntimeDiagnostics.Health("DOWN", "UP", "DOWN", time));
    var result = executor.execute("get_system_health", "{}");
    assertThat(result.status()).isEqualTo("SUCCESS");
    assertThat(result.data().path("database").asText()).isEqualTo("DOWN");
    assertThat(Instant.parse(result.data().path("observedAt").asText())).isEqualTo(time);
    assertThat(result.errorCode()).isNull();
  }

  @Test
  void unavailablePoolRetainsNullsAndReason() {
    admin();
    when(runtime.pool())
        .thenReturn(
            new RuntimeDiagnostics.Pool(false, time, null, null, null, null, "POOL_CLOSED"));
    var result = executor.execute("get_database_pool_metrics", "{}");
    assertThat(result.status()).isEqualTo("SUCCESS");
    assertThat(result.data().path("available").asBoolean(true)).isFalse();
    assertThat(result.data().path("active").isNull()).isTrue();
    assertThat(result.data().path("unavailableReason").asText()).isEqualTo("POOL_CLOSED");
  }

  @Test
  void purchaseSnapshotIncludesWindowUnitsReplayAndUnknownRate() {
    admin();
    var result = executor.execute("get_purchase_metrics", "{}");
    assertThat(result.tool()).isEqualTo("get_purchase_metrics");
    assertThat(result.arguments()).isEmpty();
    assertThat(result.data().path("purchase").path("successRate").isNull()).isTrue();
    assertThat(result.data().path("purchaseWindow").asText()).isEqualTo("SINCE_COLLECTOR_START");
    assertThat(result.data().path("latencyUnit").asText()).isEqualTo("MILLISECONDS");
    assertThat(result.data().path("successRateIncludesReplay").asBoolean()).isTrue();
    assertThat(result.data().path("p95Available").asBoolean(true)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{\"eventId\":12,\"ticketTypeId\":34}"})
  void statisticsUseValidatedIntersectionAndFixedPreviewWithGlobalTotals(String arguments) {
    admin();
    var expected =
        arguments.equals("{}")
            ? new StatisticsQuery(null, null, 0, 20)
            : new StatisticsQuery(12L, 34L, 0, 20);
    when(statistics.read(expected))
        .thenReturn(
            new OrderStatistics(
                time, 0, 20, 25, new OrderStatistics.Totals(100, 80, 20, 3), List.of()));
    var result = executor.execute("get_order_statistics", arguments);
    assertThat(result.status()).isEqualTo("SUCCESS");
    assertThat(result.data().path("totalElements").asInt()).isEqualTo(25);
    assertThat(result.data().path("totals").path("confirmedOrders").asInt()).isEqualTo(20);
    verify(statistics).read(expected);
    verifyNoInteractions(runtime);
  }

  @Test
  void compositeKeepsIndependentTimesAndReturnsDefensiveData() {
    admin();
    when(runtime.health()).thenReturn(new RuntimeDiagnostics.Health("UP", "UP", "UP", time));
    when(runtime.pool())
        .thenReturn(new RuntimeDiagnostics.Pool(true, time.plusSeconds(1), 1, 2, 3, 0, null));
    var result = executor.execute("get_operational_diagnostics", "{}");
    assertThat(result.status()).isEqualTo("SUCCESS");
    assertThat(result.data().path("health").path("status").asText()).isEqualTo("UP");
    assertThat(result.data().path("pool").path("active").asInt()).isEqualTo(1);
    ((ObjectNode) result.data()).remove("health");
    assertThat(result.data().has("health")).isTrue();
    assertThat(result.completedAt()).isBeforeOrEqualTo(Instant.now());
    assertThatThrownBy(() -> result.arguments().put("eventId", 1L))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void dependencyFailureDoesNotReturnZeroOrPartialSuccessOrSecrets() {
    admin();
    when(runtime.health()).thenReturn(new RuntimeDiagnostics.Health("UP", "UP", "UP", time));
    when(runtime.pool()).thenThrow(new IllegalStateException("jdbc:secret API_KEY=secret"));
    var result = executor.execute("get_operational_diagnostics", "{}");
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.errorCode()).isEqualTo("TOOL_EXECUTION_FAILED");
    assertThat(result.data()).isNull();
    assertThat(result.toString()).doesNotContain("jdbc:", "API_KEY", "secret");
  }
}
