package com.pulsepass.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EventReadRulesTest {
  private static final Instant START = Instant.parse("2030-01-01T10:00:00Z");
  private static final EventSchedule SCHEDULE =
      new EventSchedule(START, START.plusSeconds(3600), START.plusSeconds(7200));

  @ParameterizedTest
  @MethodSource("saleCases")
  void derivesSalesStatusFromStateTimeAndRealStock(
      EventStatus state, Instant now, boolean stock, SalesStatus expected) {
    assertThat(SalesStatus.observe(state, SCHEDULE, now, stock)).isEqualTo(expected);
  }

  static Stream<Arguments> saleCases() {
    return Stream.of(
        Arguments.of(EventStatus.DRAFT, START, true, SalesStatus.DRAFT),
        Arguments.of(EventStatus.CLOSED, START, true, SalesStatus.CLOSED),
        Arguments.of(EventStatus.PUBLISHED, START.minusNanos(1), true, SalesStatus.NOT_STARTED),
        Arguments.of(EventStatus.PUBLISHED, START, true, SalesStatus.ON_SALE),
        Arguments.of(EventStatus.PUBLISHED, START, false, SalesStatus.SOLD_OUT),
        Arguments.of(
            EventStatus.PUBLISHED,
            START.plusSeconds(3600).minusNanos(1),
            true,
            SalesStatus.ON_SALE),
        Arguments.of(EventStatus.PUBLISHED, START.plusSeconds(3600), true, SalesStatus.ENDED),
        Arguments.of(EventStatus.PUBLISHED, START.plusSeconds(7200), false, SalesStatus.ENDED));
  }

  @ParameterizedTest
  @MethodSource("invalidPages")
  void rejectsInvalidPagination(int page, int size) {
    assertThatThrownBy(() -> new EventPageRequest(page, size))
        .isInstanceOf(EventRuleViolation.class)
        .satisfies(
            failure ->
                assertThat(((EventRuleViolation) failure).code()).isEqualTo("INVALID_PAGINATION"));
  }

  static Stream<Arguments> invalidPages() {
    return Stream.of(
        Arguments.of(-1, 20), Arguments.of(0, 0), Arguments.of(0, -1), Arguments.of(0, 101));
  }

  @Test
  void calculatesOffsetWithoutIntegerOverflow() {
    assertThat(new EventPageRequest(0, 20).offset()).isZero();
    assertThat(new EventPageRequest(Integer.MAX_VALUE, 100).offset()).isEqualTo(214748364700L);
  }
}
