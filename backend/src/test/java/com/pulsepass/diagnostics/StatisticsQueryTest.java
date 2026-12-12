package com.pulsepass.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class StatisticsQueryTest {
  @Test
  void absentFiltersSelectAllTicketsWithZeroBasedPagination() {
    var query = new StatisticsQuery(null, null, 0, 20);
    assertThat(query.eventId()).isNull();
    assertThat(query.ticketTypeId()).isNull();
    assertThat(query.offset()).isZero();
  }

  @Test
  void largePageUsesLongOffsetWithoutIntegerOverflow() {
    assertThat(new StatisticsQuery(null, null, Integer.MAX_VALUE, 100).offset())
        .isEqualTo(214748364700L);
  }

  @Test
  void positiveBigintFiltersRemainExact() {
    var query = new StatisticsQuery(Long.MAX_VALUE, 9L, 1, 1);
    assertThat(query.eventId()).isEqualTo(Long.MAX_VALUE);
    assertThat(query.ticketTypeId()).isEqualTo(9);
  }

  @ParameterizedTest
  @CsvSource({"-1,20", "0,0", "0,101"})
  void invalidPaginationIsRejected(int page, int size) {
    assertThatThrownBy(() -> new StatisticsQuery(null, null, page, size))
        .isInstanceOf(StatisticsQueryException.class);
  }

  @ParameterizedTest
  @ValueSource(longs = {0, -1})
  void nonPositiveIdentifiersAreRejected(long id) {
    assertThatThrownBy(() -> new StatisticsQuery(id, null, 0, 20))
        .isInstanceOf(StatisticsQueryException.class);
    assertThatThrownBy(() -> new StatisticsQuery(null, id, 0, 20))
        .isInstanceOf(StatisticsQueryException.class);
  }
}
