package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class LedgerProbe {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate snapshot;

  public LedgerProbe(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
    this.jdbc = jdbc;
    snapshot = new TransactionTemplate(transactions);
    snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    snapshot.setReadOnly(true);
    snapshot.setTimeout(5);
  }

  public Snapshot read() {
    return Objects.requireNonNull(
        snapshot.execute(
            transaction -> {
              var balances =
                  jdbc.query(
                      "SELECT t.id, t.total_stock, t.available_stock, COALESCE(o.confirmed, 0) AS confirmed, COALESCE(o.cancelled, 0) AS cancelled FROM ticket_type t LEFT JOIN (SELECT ticket_type_id, SUM(status = 'CONFIRMED') AS confirmed, SUM(status = 'CANCELLED') AS cancelled FROM purchase_order GROUP BY ticket_type_id) o ON o.ticket_type_id = t.id ORDER BY t.id",
                      (row, index) ->
                          new Balance(
                              row.getLong("id"),
                              row.getLong("total_stock"),
                              row.getLong("available_stock"),
                              row.getLong("confirmed"),
                              row.getLong("cancelled")));
              long duplicates =
                  jdbc.queryForObject(
                      "SELECT COUNT(*) FROM (SELECT user_id, ticket_type_id FROM purchase_order WHERE status = 'CONFIRMED' GROUP BY user_id, ticket_type_id HAVING COUNT(*) > 1) duplicate_groups",
                      Long.class);
              return new Snapshot(balances, duplicates);
            }));
  }

  public record Balance(
      long ticketId, long total, long available, long confirmed, long cancelled) {}

  public record Snapshot(List<Balance> balances, long duplicateActiveGroups) {
    public Snapshot {
      balances = List.copyOf(balances);
    }

    public void assertValid() {
      assertThat(balances).as("Scenario must contain real ticket rows").isNotEmpty();
      assertThat(duplicateActiveGroups).as("Duplicate confirmed ownership groups").isZero();
      for (var row : balances) {
        assertThat(row.total()).as("Ticket %s total", row.ticketId()).isPositive();
        assertThat(row.available())
            .as("Ticket %s stock bounds", row.ticketId())
            .isBetween(0L, row.total());
        assertThat(row.confirmed()).isNotNegative();
        assertThat(row.cancelled()).isNotNegative();
        assertThat(row.available() + row.confirmed())
            .as("Ticket %s inventory plus confirmed orders", row.ticketId())
            .isEqualTo(row.total());
      }
    }

    public Balance ticket(long id) {
      return balances.stream()
          .filter(row -> row.ticketId() == id)
          .findFirst()
          .orElseThrow(
              () -> new AssertionError("Expected ticket " + id + " missing from ledger snapshot"));
    }
  }
}
