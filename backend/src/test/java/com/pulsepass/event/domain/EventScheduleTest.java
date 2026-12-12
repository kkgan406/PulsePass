package com.pulsepass.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EventScheduleTest {
  private static final Instant START = Instant.parse("2030-01-01T10:00:00Z");
  private static final Instant END = START.plusSeconds(3600);

  @ParameterizedTest
  @MethodSource("invalidSchedules")
  void rejectsMissingOrInconsistentSchedule(Instant start, Instant end, Instant eventStart) {
    assertThatThrownBy(() -> new EventSchedule(start, end, eventStart))
        .isInstanceOf(EventRuleViolation.class)
        .satisfies(
            failure ->
                assertThat(((EventRuleViolation) failure).code())
                    .isEqualTo("INVALID_EVENT_SCHEDULE"));
  }

  static Stream<Arguments> invalidSchedules() {
    return Stream.of(
        Arguments.of(null, END, END),
        Arguments.of(START, null, END),
        Arguments.of(START, END, null),
        Arguments.of(START, START, END),
        Arguments.of(END, START, END),
        Arguments.of(START, END, END.minusNanos(1)));
  }

  @Test
  void allowsSaleToEndExactlyWhenEventStarts() {
    var schedule = new EventSchedule(START, END, END);

    assertThat(schedule.eventStartsAt()).isEqualTo(END);
  }

  @ParameterizedTest
  @MethodSource("saleWindowCases")
  void saleWindowIncludesStartAndExcludesEnd(Instant time, boolean expected) {
    var schedule = new EventSchedule(START, END, END.plusSeconds(3600));

    assertThat(schedule.isOnSaleAt(time)).isEqualTo(expected);
  }

  static Stream<Arguments> saleWindowCases() {
    return Stream.of(
        Arguments.of(START.minusNanos(1), false),
        Arguments.of(START, true),
        Arguments.of(END.minusNanos(1), true),
        Arguments.of(END, false),
        Arguments.of(END.plusNanos(1), false));
  }
}
