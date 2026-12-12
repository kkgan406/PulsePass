package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.auth.AccountPrincipal;
import com.pulsepass.diagnostics.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AgentConversationBudgetTest {
  private final AgentExecutionGate gate = new AgentExecutionGate(2);
  private final ModelAdapter model = mock(ModelAdapter.class);
  private final RuntimeDiagnostics runtime = mock(RuntimeDiagnostics.class);
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  private final ReadOnlyToolExecutor tools =
      new ReadOnlyToolExecutor(
          new ToolCatalog(),
          runtime,
          new PurchaseMetrics(),
          mock(OrderStatisticsService.class),
          json);
  private final CountDownLatch release = new CountDownLatch(1);

  @BeforeEach
  void admin() {
    var principal = new AccountPrincipal(1, "admin", "hash", "ADMIN");
    SecurityContextHolder.getContext()
        .setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                principal, null, principal.getAuthorities()));
    when(model.mode()).thenReturn(ModelAdapter.Mode.MOCK);
    when(runtime.health())
        .thenReturn(new RuntimeDiagnostics.Health("UP", "UP", "UP", Instant.now()));
  }

  @AfterEach
  void close() {
    release.countDown();
    gate.close();
    SecurityContextHolder.clearContext();
    Thread.interrupted();
  }

  private ModelAdapter.Turn call(String id, String name) {
    return new ModelAdapter.Turn(null, List.of(new ModelAdapter.ToolCall(id, name, "{}")));
  }

  private AgentConversation runner(Duration total, Duration phase, LongSupplier ticker) {
    return new AgentConversation(
        model, tools, json, gate, new AgentExecutionLimits(total, phase, phase), ticker);
  }

  private void ignoreInterrupts() {
    while (release.getCount() != 0) {
      try {
        release.await();
      } catch (InterruptedException ignored) {
        /* emulate external dependency */
      }
    }
  }

  private AgentConversation.Draft boundedRun(AgentConversation conversation) throws Exception {
    var identity = SecurityContextHolder.getContext().getAuthentication();
    var caller = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    var pending =
        caller.submit(
            () -> {
              var context = SecurityContextHolder.createEmptyContext();
              context.setAuthentication(identity);
              SecurityContextHolder.setContext(context);
              try {
                return conversation.run("test");
              } finally {
                SecurityContextHolder.clearContext();
              }
            });
    try {
      return pending.get(2, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pending.cancel(true);
      caller.shutdownNow();
    }
  }

  @Test
  void nonCooperativeModelReturnsTimeoutWithoutWaitingForDriver() throws Exception {
    when(model.complete(anyList(), any()))
        .thenAnswer(
            i -> {
              ignoreInterrupts();
              return new ModelAdapter.Turn("late", List.of());
            });
    var draft = boundedRun(runner(Duration.ofSeconds(1), Duration.ofMillis(100), System::nanoTime));
    assertThat(draft.stopReason()).isEqualTo("MODEL_TIMEOUT");
    assertThat(draft.untrustedModelText()).isNull();
  }

  @Test
  void nonCooperativeToolPreservesPreviousResultAndRecordsFailureWithNullData() throws Exception {
    when(model.complete(anyList(), any()))
        .thenReturn(
            call("first", "get_system_health"), call("second", "get_database_pool_metrics"));
    when(runtime.pool())
        .thenAnswer(
            i -> {
              ignoreInterrupts();
              return new RuntimeDiagnostics.Pool(true, Instant.now(), 1, 1, 2, 0, null);
            });
    var draft = boundedRun(runner(Duration.ofSeconds(1), Duration.ofMillis(100), System::nanoTime));
    assertThat(draft.stopReason()).isEqualTo("TOOL_TIMEOUT");
    assertThat(draft.steps()).hasSize(2);
    assertThat(draft.steps().get(0).result().status()).isEqualTo("SUCCESS");
    var failure = draft.steps().get(1).result();
    assertThat(failure.status()).isEqualTo("FAILED");
    assertThat(failure.data()).isNull();
    assertThat(failure.errorCode()).isEqualTo("TOOL_TIMEOUT");
    assertThat(failure.arguments()).isEmpty();
    verify(model, times(2)).complete(anyList(), any());
    assertThat(draft.steps().get(1).result().data()).isNull();
  }

  @Test
  void sharedDeadlineShrinksLaterModelBudgetAndDiscardsLateModelText() {
    var clock = new AtomicLong();
    var budgets = new ArrayList<Duration>();
    when(model.complete(anyList(), any()))
        .thenAnswer(
            invocation -> {
              budgets.add(invocation.getArgument(1));
              if (budgets.size() == 1) {
                clock.set(Duration.ofMillis(60).toNanos());
                return call("c1", "get_system_health");
              }
              clock.set(Duration.ofMillis(101).toNanos());
              return new ModelAdapter.Turn("late false success", List.of());
            });
    var draft = runner(Duration.ofMillis(100), Duration.ofMillis(80), clock::get).run("test");
    assertThat(budgets).containsExactly(Duration.ofMillis(80), Duration.ofMillis(40));
    assertThat(draft.stopReason()).isEqualTo("OVERALL_TIMEOUT");
    assertThat(draft.steps()).hasSize(1);
    assertThat(draft.untrustedModelText()).isNull();
  }

  @Test
  void overallDeadlineAppliesDuringBlockedToolAsWellAsBetweenRounds() throws Exception {
    when(model.complete(anyList(), any())).thenReturn(call("c1", "get_system_health"));
    when(runtime.health())
        .thenAnswer(
            i -> {
              ignoreInterrupts();
              return new RuntimeDiagnostics.Health("UP", "UP", "UP", Instant.now());
            });
    var draft = boundedRun(runner(Duration.ofMillis(100), Duration.ofSeconds(1), System::nanoTime));
    assertThat(draft.stopReason()).isEqualTo("OVERALL_TIMEOUT");
    assertThat(draft.steps()).hasSize(1);
    assertThat(draft.steps().get(0).result().data()).isNull();
  }

  @Test
  void expiredOverallDeadlineDoesNotExecuteLaterToolsOrAcceptLateSuccess() {
    var clock = new AtomicLong();
    when(model.complete(anyList(), any()))
        .thenReturn(
            new ModelAdapter.Turn(
                null,
                List.of(
                    new ModelAdapter.ToolCall("c1", "get_system_health", "{}"),
                    new ModelAdapter.ToolCall("c2", "get_database_pool_metrics", "{}"))));
    when(runtime.health())
        .thenAnswer(
            i -> {
              clock.set(Duration.ofMillis(101).toNanos());
              return new RuntimeDiagnostics.Health("UP", "UP", "UP", Instant.now());
            });
    var draft = runner(Duration.ofMillis(100), Duration.ofMillis(80), clock::get).run("test");
    assertThat(draft.stopReason()).isEqualTo("OVERALL_TIMEOUT");
    assertThat(draft.steps()).hasSize(1);
    assertThat(draft.steps().get(0).result().status()).isEqualTo("FAILED");
    verify(runtime, never()).pool();
    verify(model, times(1)).complete(anyList(), any());
  }

  @Test
  void busyGateStopsBeforeModelAndDoesNotPretendSuccess() {
    gate.close();
    var draft = runner(Duration.ofSeconds(1), Duration.ofMillis(100), System::nanoTime).run("test");
    assertThat(draft.stopReason()).isEqualTo("EXECUTION_BUSY");
    verify(model, never()).complete(anyList(), any());
  }

  @Test
  void callerInterruptionIsPreservedAndStopsBeforeCallingModel() {
    Thread.currentThread().interrupt();
    var draft = runner(Duration.ofSeconds(1), Duration.ofMillis(100), System::nanoTime).run("test");
    assertThat(draft.stopReason()).isEqualTo("INTERRUPTED");
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
    verify(model, never()).complete(anyList(), any());
  }
}
