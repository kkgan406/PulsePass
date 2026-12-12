package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.pulsepass.diagnostics.PurchaseMetrics;
import com.pulsepass.order.PurchaseRepository;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class PurchaseMetricsHttpTest extends OrderHttpTestSupport {
  @Autowired PurchaseMetrics metrics;
  @MockitoSpyBean PurchaseRepository repository;

  @Test
  void realCommittedOrderReplayAndRejectionsHaveDistinctRuntimeCounts() throws Exception {
    long ticket = ticket(1);
    var user = login("demo-user-1");
    var other = login("demo-user-2");
    var before = metrics.snapshot();
    var original = buy(user, ticket, "metrics-success");
    assertThat(original.statusCode()).isEqualTo(201);
    assertThat(body(buy(user, ticket, "metrics-success"))).isEqualTo(body(original));
    error(buy(user, ticket, "metrics-limit"), 409, "LIMIT_REACHED");
    error(buy(other, ticket, "metrics-stock"), 409, "OUT_OF_STOCK");
    error(buy(user, Long.MAX_VALUE, "metrics-missing"), 404, "TICKET_TYPE_NOT_FOUND");
    error(buy(user, Long.MAX_VALUE, "metrics-success"), 409, "IDEMPOTENCY_CONFLICT");
    var after = settled(before.requests() + 6);
    assertThat(after.newOrders() - before.newOrders()).isEqualTo(1);
    assertThat(after.replays() - before.replays()).isEqualTo(1);
    assertThat(after.businessRejections() - before.businessRejections()).isEqualTo(4);
    assertThat(after.systemFailures()).isEqualTo(before.systemFailures());
    assertThat(after.latencyCount() - before.latencyCount()).isEqualTo(6);
    assertThat(after.totalLatencyMillis()).isGreaterThan(before.totalLatencyMillis());
    invariant(ticket, 1, 1);
  }

  @Test
  void invalidAuthenticatedRequestsCountButSecurityAndNonPurchaseActionsDoNot() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var admin = login("demo-admin");
    var before = metrics.snapshot();
    assertThat(buy(browser(), ticket, "anonymous").statusCode()).isEqualTo(401);
    assertThat(buy(admin, ticket, "admin").statusCode()).isEqualTo(403);
    assertThat(
            user.sendJson("POST", "/api/orders", Map.of("ticketTypeId", ticket), false)
                .statusCode())
        .isEqualTo(403);
    error(
        user.sendJson("POST", "/api/orders", Map.of("ticketTypeId", ticket), true),
        400,
        "INVALID_IDEMPOTENCY_KEY");
    assertThat(user.sendJson("POST", "/api/orders", "not-an-object", true).statusCode())
        .isEqualTo(400);
    assertThat(user.get("/api/orders").statusCode()).isEqualTo(200);
    var after = settled(before.requests() + 2);
    assertThat(after.businessRejections() - before.businessRejections()).isEqualTo(2);
    assertThat(after.newOrders()).isEqualTo(before.newOrders());
    assertThat(after.systemFailures()).isEqualTo(before.systemFailures());
    invariant(ticket, 2, 0);
  }

  @Test
  void failureAfterRealStockWriteCountsAsSystemFailureAndRecoveryAsOneNewOrder() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var before = metrics.snapshot();
    doAnswer(
            call -> {
              call.callRealMethod();
              throw new IllegalStateException("synthetic-metrics-rollback");
            })
        .when(repository)
        .decrementStock(anyLong());
    try {
      error(buy(user, ticket, "metrics-rollback"), 500, "INTERNAL_ERROR");
      invariant(ticket, 2, 0);
    } finally {
      reset(repository);
    }
    assertThat(buy(user, ticket, "metrics-rollback").statusCode()).isEqualTo(201);
    var after = settled(before.requests() + 2);
    assertThat(after.systemFailures() - before.systemFailures()).isEqualTo(1);
    assertThat(after.newOrders() - before.newOrders()).isEqualTo(1);
    assertThat(after.replays()).isEqualTo(before.replays());
    invariant(ticket, 2, 1);
  }

  @Test
  void busyAndDependencyFailureAreNotMislabelledAsBusinessRejections() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var before = metrics.snapshot();
    doThrow(new CannotAcquireLockException("synthetic-busy"))
        .when(repository)
        .lockBinding(anyLong(), any());
    try {
      error(buy(user, ticket, "metrics-busy"), 409, "REQUEST_IN_PROGRESS");
    } finally {
      reset(repository);
    }
    doThrow(new DataAccessResourceFailureException("synthetic-dependency"))
        .when(repository)
        .lockBinding(anyLong(), any());
    try {
      error(buy(user, ticket, "metrics-dependency"), 503, "DEPENDENCY_UNAVAILABLE");
    } finally {
      reset(repository);
    }
    var after = settled(before.requests() + 2);
    assertThat(after.inProgressResponses() - before.inProgressResponses()).isEqualTo(1);
    assertThat(after.systemFailures() - before.systemFailures()).isEqualTo(1);
    assertThat(after.businessRejections()).isEqualTo(before.businessRejections());
    invariant(ticket, 2, 0);
  }

  @Test
  void rejectionReasonBreakdownIncludesArgumentParsingAndEventRuleFailures() throws Exception {
    long ticket = ticket(2);
    jdbc.update("UPDATE activity_event SET status = 'CLOSED'");
    var user = login("demo-user-1");
    var before = metrics.snapshot();
    error(buy(user, ticket, "metrics-closed"), 409, "EVENT_NOT_ON_SALE");
    error(
        user.sendJson("POST", "/api/orders", Map.of("ticketTypeId", ticket), true),
        400,
        "INVALID_IDEMPOTENCY_KEY");
    assertThat(user.sendJson("POST", "/api/orders", "not-an-object", true).statusCode())
        .isEqualTo(400);
    var after = settled(before.requests() + 3);
    assertThat(
            after.rejectionReasons().getOrDefault("EVENT_NOT_ON_SALE", 0L)
                - before.rejectionReasons().getOrDefault("EVENT_NOT_ON_SALE", 0L))
        .isEqualTo(1);
    assertThat(
            after.rejectionReasons().getOrDefault("INVALID_REQUEST", 0L)
                - before.rejectionReasons().getOrDefault("INVALID_REQUEST", 0L))
        .isEqualTo(2);
    invariant(ticket, 2, 0);
  }

  @Test
  void completedPurchaseLogsCorrelateApplicationIdsWithoutLoggingCredentialsOrKeys(
      CapturedOutput output) throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var before = metrics.snapshot();
    var success = buy(user, ticket, "canary-private-idempotency-key");
    assertThat(success.statusCode()).isEqualTo(201);
    var successId = success.headers().firstValue("X-Request-Id").orElse("");
    assertThat(successId).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    var rejected = user.sendJson("POST", "/api/orders", Map.of("ticketTypeId", ticket), true);
    error(rejected, 400, "INVALID_IDEMPOTENCY_KEY");
    var rejectedId = body(rejected).path("requestId").asText();
    settled(before.requests() + 2);
    long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    while ((!output.getOut().contains("requestId=" + successId)
            || !output.getOut().contains("requestId=" + rejectedId))
        && System.nanoTime() < deadline) {
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
    }
    var lines =
        output.getOut().lines().filter(line -> line.contains("event=purchase_completed")).toList();
    assertThat(lines)
        .anySatisfy(
            line ->
                assertThat(line)
                    .contains("requestId=" + successId, "outcome=NEW_ORDER", "httpStatus=201"));
    assertThat(lines)
        .anySatisfy(
            line ->
                assertThat(line)
                    .contains(
                        "requestId=" + rejectedId, "outcome=BUSINESS_REJECTION", "httpStatus=400"));
    assertThat(String.join("\n", lines))
        .doesNotContain(
            "canary-private-idempotency-key",
            "synthetic-event-password",
            "SESSION=",
            "X-CSRF-TOKEN");
  }

  @Test
  void activeHttpRequestRemainsInFlightUntilTransactionAndResponseComplete() throws Exception {
    long ticket = ticket(2);
    var user = login("demo-user-1");
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    doAnswer(
            call -> {
              entered.countDown();
              if (!release.await(5, TimeUnit.SECONDS))
                throw new AssertionError("Release deadline exceeded");
              return call.callRealMethod();
            })
        .when(repository)
        .decrementStock(anyLong());
    var before = metrics.snapshot();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var response = executor.submit(() -> buy(user, ticket, "metrics-in-flight"));
      try {
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        var active = metrics.snapshot();
        assertThat(active.requests() - before.requests()).isEqualTo(1);
        assertThat(active.inFlight()).isEqualTo(1);
        assertThat(active.newOrders()).isEqualTo(before.newOrders());
        assertThat(active.latencyCount()).isEqualTo(before.latencyCount());
      } finally {
        release.countDown();
      }
      assertThat(response.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
    } finally {
      reset(repository);
    }
    assertThat(settled(before.requests() + 1).newOrders() - before.newOrders()).isEqualTo(1);
    invariant(ticket, 2, 1);
  }

  private PurchaseMetrics.Snapshot settled(long expectedRequests) {
    long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    PurchaseMetrics.Snapshot snapshot;
    do {
      snapshot = metrics.snapshot();
      if (snapshot.requests() == expectedRequests && snapshot.inFlight() == 0) return snapshot;
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
    } while (System.nanoTime() < deadline);
    assertThat(snapshot.requests()).isEqualTo(expectedRequests);
    assertThat(snapshot.inFlight()).isZero();
    return snapshot;
  }
}
