package com.pulsepass.agent;

import static org.assertj.core.api.Assertions.*;

import com.pulsepass.auth.AccountPrincipal;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AgentExecutionGateTest {
  private final AgentExecutionGate gate = new AgentExecutionGate(1);
  private final CountDownLatch release = new CountDownLatch(1);

  @AfterEach
  void close() {
    release.countDown();
    gate.close();
    SecurityContextHolder.clearContext();
    TransactionSynchronizationManager.clear();
    Thread.interrupted();
  }

  @Test
  void trustedIdentityIsPropagatedAndWorkerContextDoesNotLeakToNextTask() {
    var principal = new AccountPrincipal(1, "admin", "hash", "ADMIN");
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, principal.getAuthorities());
    SecurityContextHolder.getContext().setAuthentication(auth);
    TransactionSynchronizationManager.setActualTransactionActive(true);
    assertThat(
            gate.call(
                () -> {
                  assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                      .isFalse();
                  var current = SecurityContextHolder.getContext().getAuthentication();
                  assertThat(current).isSameAs(auth);
                  SecurityContextHolder.getContext().setAuthentication(null);
                  return "read";
                },
                Duration.ofSeconds(1)))
        .isEqualTo("read");
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(auth);
    SecurityContextHolder.clearContext();
    assertThat(
            gate.call(
                () -> SecurityContextHolder.getContext().getAuthentication(),
                Duration.ofSeconds(1)))
        .isNull();
  }

  @Test
  void timeoutCancelsTaskAndReleasesCapacityWhenTaskRespondsToInterrupt() throws Exception {
    var interrupted = new CountDownLatch(1);
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      try {
                        release.await();
                        return "late";
                      } catch (InterruptedException stopped) {
                        interrupted.countDown();
                        throw stopped;
                      }
                    },
                    Duration.ofMillis(100)))
        .isInstanceOf(AgentExecutionGate.Stopped.class)
        .extracting("reason")
        .isEqualTo(AgentExecutionGate.Reason.TIMEOUT);
    assertThat(interrupted.await(1, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void driverIgnoringInterruptCannotCreateUnboundedReplacementWorkers() {
    var entered = new CountDownLatch(1);
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      entered.countDown();
                      while (release.getCount() != 0) {
                        try {
                          release.await();
                        } catch (InterruptedException ignored) {
                          /* emulate a non-cooperative driver */
                        }
                      }
                      return "late";
                    },
                    Duration.ofMillis(100)))
        .isInstanceOf(AgentExecutionGate.Stopped.class)
        .extracting("reason")
        .isEqualTo(AgentExecutionGate.Reason.TIMEOUT);
    assertThat(entered.getCount()).isZero();
    var extra = new AtomicBoolean();
    for (int i = 0; i < 10; i++) {
      assertThatThrownBy(
              () ->
                  gate.call(
                      () -> {
                        extra.set(true);
                        return "extra";
                      },
                      Duration.ofSeconds(1)))
          .isInstanceOf(AgentExecutionGate.Stopped.class)
          .extracting("reason")
          .isEqualTo(AgentExecutionGate.Reason.BUSY);
    }
    assertThat(extra).isFalse();
  }

  @Test
  void expiredBudgetNeverSubmitsWork() {
    var executed = new AtomicBoolean();
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      executed.set(true);
                      return 1;
                    },
                    Duration.ZERO))
        .isInstanceOf(AgentExecutionGate.Stopped.class)
        .extracting("reason")
        .isEqualTo(AgentExecutionGate.Reason.TIMEOUT);
    assertThat(executed).isFalse();
  }

  @Test
  void interruptedCallerKeepsFlagAndDoesNotStartNewWork() {
    Thread.currentThread().interrupt();
    var executed = new AtomicBoolean();
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      executed.set(true);
                      return 1;
                    },
                    Duration.ofSeconds(1)))
        .isInstanceOf(AgentExecutionGate.Stopped.class)
        .extracting("reason")
        .isEqualTo(AgentExecutionGate.Reason.INTERRUPTED);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
    assertThat(executed).isFalse();
  }

  @Test
  void originalRuntimeExceptionPropagatesForCallerClassification() {
    var failure = new IllegalArgumentException("synthetic dependency failure");
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      throw failure;
                    },
                    Duration.ofSeconds(1)))
        .isSameAs(failure);
  }

  @Test
  void closedGateRejectsWithoutRunningTask() {
    gate.close();
    var executed = new AtomicBoolean();
    assertThatThrownBy(
            () ->
                gate.call(
                    () -> {
                      executed.set(true);
                      return 1;
                    },
                    Duration.ofSeconds(1)))
        .isInstanceOf(AgentExecutionGate.Stopped.class)
        .extracting("reason")
        .isEqualTo(AgentExecutionGate.Reason.BUSY);
    assertThat(executed).isFalse();
  }
}
