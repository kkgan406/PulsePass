package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.pulsepass.diagnostics.OrderStatistics;
import com.pulsepass.diagnostics.OrderStatisticsRepository;
import com.pulsepass.diagnostics.OrderStatisticsService;
import com.pulsepass.diagnostics.StatisticsQuery;
import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import java.sql.Connection;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderStatisticsIntegrationTest extends OrderHttpTestSupport {
  @Autowired OrderStatisticsService statistics;
  @MockitoSpyBean OrderStatisticsRepository repository;

  @Test
  void genuinelyEmptyDatabaseReturnsAnEmptySuccessfulSnapshot() {
    var result = statistics.read(query(null, null, 0, 20));
    assertThat(result.totalElements()).isZero();
    assertThat(result.items()).isEmpty();
    assertThat(result.totals()).isEqualTo(new OrderStatistics.Totals(0, 0, 0, 0));
    assertThat(result.observedAt()).isNotNull();
  }

  @Test
  void persistedHistoryIsCountedOnceAndTotalsAreNotLimitedToCurrentPage() throws Exception {
    var f = fixture();
    var user = login("demo-user-1");
    var order = purchased(user, f.one(), "statistics-original");
    assertThat(buy(user, f.one(), "statistics-original").statusCode()).isEqualTo(200);
    assertThat(
            user.sendJson(
                    "POST",
                    "/api/orders/" + order.path("orderId").asText() + "/cancel",
                    java.util.Map.of(),
                    true)
                .statusCode())
        .isEqualTo(200);
    assertThat(buy(user, f.one(), "statistics-new").statusCode()).isEqualTo(201);
    var first = statistics.read(query(null, null, 0, 1));
    assertThat(first.totalElements()).isEqualTo(3);
    assertThat(first.totals()).isEqualTo(new OrderStatistics.Totals(15, 14, 1, 1));
    assertThat(first.items()).hasSize(1);
    assertThat(first.items().getFirst().ticketTypeId()).isEqualTo(f.one());
    assertThat(first.items().getFirst().confirmedOrders()).isEqualTo(1);
    assertThat(first.items().getFirst().cancelledOrders()).isEqualTo(1);
    assertThat(first.items().getFirst().availableStock()).isEqualTo(2);
    var second = statistics.read(query(null, null, 1, 1));
    assertThat(second.items().getFirst().ticketTypeId()).isEqualTo(f.two());
    assertThat(second.totals()).isEqualTo(first.totals());
    var beyond = statistics.read(query(null, null, Integer.MAX_VALUE, 100));
    assertThat(beyond.items()).isEmpty();
    assertThat(beyond.totalElements()).isEqualTo(3);
    assertThat(beyond.totals()).isEqualTo(first.totals());
    invariant(f.one(), 3, 1);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void eventAndTicketFiltersIntersectAndIncludeDraftAndClosedInventory() {
    var f = fixture();
    events.close(f.event());
    var event = statistics.read(query(f.event(), null, 0, 20));
    assertThat(event.totalElements()).isEqualTo(2);
    assertThat(event.totals()).isEqualTo(new OrderStatistics.Totals(8, 8, 0, 0));
    assertThat(event.items()).allSatisfy(row -> assertThat(row.eventStatus()).isEqualTo("CLOSED"));
    var draft = statistics.read(query(null, f.three(), 0, 20));
    assertThat(draft.items()).hasSize(1);
    assertThat(draft.items().getFirst().eventStatus()).isEqualTo("DRAFT");
    assertThat(draft.totals().totalStock()).isEqualTo(7);
    assertThat(statistics.read(query(f.event(), f.three(), 0, 20)).items()).isEmpty();
    assertThat(statistics.read(query(Long.MAX_VALUE, null, 0, 20)).totalElements()).isZero();
  }

  @Test
  void inconsistentPersistedInventoryIsReportedWithoutRepairOrInventedOrder() {
    long ticket = ticket(3);
    jdbc.update("UPDATE ticket_type SET available_stock = 2 WHERE id = ?", ticket);
    var result = statistics.read(query(null, ticket, 0, 20));
    assertThat(result.items()).hasSize(1);
    assertThat(result.totals()).isEqualTo(new OrderStatistics.Totals(3, 2, 0, 0));
    assertThat(result.items().getFirst().confirmedOrders()).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT available_stock FROM ticket_type WHERE id = ?", Integer.class, ticket))
        .isEqualTo(2);
  }

  @Test
  void summaryAndRowsShareReadOnlyRepeatableSnapshotAcrossAConcurrentCommit() throws Exception {
    long ticket = ticket(3);
    var user = login("demo-user-1");
    var summarized = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var readOnly = new AtomicBoolean();
    var isolation = new AtomicReference<Integer>();
    doAnswer(
            call -> {
              var result = call.callRealMethod();
              readOnly.set(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
              isolation.set(
                  TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
              summarized.countDown();
              if (!release.await(5, TimeUnit.SECONDS))
                throw new AssertionError("Snapshot release deadline exceeded");
              return result;
            })
        .when(repository)
        .summary(any());
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var pending = executor.submit(() -> statistics.read(query(null, ticket, 0, 20)));
      try {
        assertThat(summarized.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(buy(user, ticket, "snapshot-concurrent-commit").statusCode()).isEqualTo(201);
      } finally {
        release.countDown();
      }
      var old = pending.get(5, TimeUnit.SECONDS);
      assertThat(readOnly.get()).isTrue();
      assertThat(isolation.get()).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ);
      assertThat(old.totals()).isEqualTo(new OrderStatistics.Totals(3, 3, 0, 0));
      assertThat(old.items().getFirst().availableStock()).isEqualTo(3);
      assertThat(old.items().getFirst().confirmedOrders()).isZero();
    } finally {
      release.countDown();
      reset(repository);
    }
    var fresh = statistics.read(query(null, ticket, 0, 20));
    assertThat(fresh.totals()).isEqualTo(new OrderStatistics.Totals(3, 2, 1, 0));
    assertThat(fresh.items().getFirst().confirmedOrders()).isEqualTo(1);
  }

  private StatisticsQuery query(Long event, Long ticket, int page, int size) {
    return new StatisticsQuery(event, ticket, page, size);
  }

  private Fixture fixture() {
    var now = Instant.now();
    long event =
        events
            .create(
                new EventPatch(
                    "Statistics event",
                    "Synthetic",
                    "Venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    long one = events.addTicket(event, new TicketPatch("One", 19900L, 3)).id();
    long two = events.addTicket(event, new TicketPatch("Two", 29900L, 5)).id();
    events.publish(event);
    long draft =
        events
            .create(
                new EventPatch(
                    "Draft event",
                    "Synthetic",
                    "Venue",
                    now.plusSeconds(7200),
                    now.minusSeconds(3600),
                    now.plusSeconds(3600)))
            .id();
    long three = events.addTicket(draft, new TicketPatch("Draft ticket", 0L, 7)).id();
    return new Fixture(event, one, two, three);
  }

  private record Fixture(long event, long one, long two, long three) {}
}
