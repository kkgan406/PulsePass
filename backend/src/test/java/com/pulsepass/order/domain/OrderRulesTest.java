package com.pulsepass.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class OrderRulesTest {
  private static final Instant START = Instant.parse("2026-12-11T12:00:00Z");

  @Test
  void firstCancellationBeforeEventStartSucceedsIncludingLastNanosecond() {
    assertThat(OrderStatus.CONFIRMED.cancel(START, START.minusNanos(1)))
        .isEqualTo(OrderStatus.CANCELLED);
  }

  @ParameterizedTest
  @ValueSource(longs = {0, 1, 3600})
  void firstCancellationAtOrAfterEventStartIsRejected(long seconds) {
    assertThatThrownBy(() -> OrderStatus.CONFIRMED.cancel(START, START.plusSeconds(seconds)))
        .isInstanceOfSatisfying(
            PurchaseRuleViolation.class,
            error -> assertThat(error.code()).isEqualTo("CANCELLATION_DEADLINE_PASSED"));
  }

  @ParameterizedTest
  @ValueSource(longs = {-1, 0, 3600})
  void cancelledOrderCanAlwaysReplayExistingCancellation(long seconds) {
    assertThat(OrderStatus.CANCELLED.cancel(START, START.plusSeconds(seconds)))
        .isEqualTo(OrderStatus.CANCELLED);
  }

  @ParameterizedTest
  @CsvSource({"-1,20", "0,0", "0,101"})
  void rejectsInvalidPagination(int page, int size) {
    assertThatThrownBy(() -> new OrderPageRequest(page, size))
        .isInstanceOfSatisfying(
            PurchaseRuleViolation.class,
            error -> assertThat(error.code()).isEqualTo("INVALID_PAGINATION"));
  }

  @Test
  void paginationUsesLongOffsetAndAcceptsBoundarySizes() {
    assertThat(new OrderPageRequest(0, 1).offset()).isZero();
    assertThat(new OrderPageRequest(Integer.MAX_VALUE, 100).offset()).isEqualTo(214748364700L);
  }
}
