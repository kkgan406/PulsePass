package com.pulsepass.support;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pulsepass.support.LedgerProbe.Balance;
import com.pulsepass.support.LedgerProbe.Snapshot;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LedgerProbeRulesTest {
  @Test
  void validSoldOutAndCancelledHistoryBalancesAreAccepted() {
    new Snapshot(List.of(new Balance(1, 50, 0, 50, 0), new Balance(2, 10, 9, 1, 20)), 0)
        .assertValid();
  }

  @ParameterizedTest
  @CsvSource({"50,-1,51", "50,51,0", "50,49,0", "50,50,1"})
  void rejectsBoundsAndInventoryOrderMismatch(long total, long available, long confirmed) {
    assertThatThrownBy(
            () ->
                new Snapshot(List.of(new Balance(1, total, available, confirmed, 0)), 0)
                    .assertValid())
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void duplicateActiveOwnershipCannotPassEvenWhenTotalsBalance() {
    assertThatThrownBy(() -> new Snapshot(List.of(new Balance(1, 50, 48, 2, 0)), 1).assertValid())
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void emptyLedgerCannotCountAsScenarioAcceptance() {
    assertThatThrownBy(() -> new Snapshot(List.of(), 0).assertValid())
        .isInstanceOf(AssertionError.class);
  }
}
