package com.pulsepass.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EventInputTest {
  private static final Instant START = Instant.parse("2030-01-01T10:00:00.123456789Z");

  @Test
  void normalizesNamesAndDatabaseTimePrecision() {
    var draft = request("  展会  ", "", "  展馆  ").complete();

    assertThat(draft.name()).isEqualTo("展会");
    assertThat(draft.location()).isEqualTo("展馆");
    assertThat(draft.description()).isEmpty();
    assertThat(draft.schedule().saleStartsAt())
        .isEqualTo(Instant.parse("2030-01-01T10:00:00.123456Z"));
  }

  @ParameterizedTest
  @MethodSource("invalidEventFields")
  void rejectsInvalidEventFields(String name, String description, String location) {
    rejects(() -> request(name, description, location).complete(), "INVALID_EVENT_FIELDS");
  }

  static Stream<Arguments> invalidEventFields() {
    return Stream.of(
        Arguments.of(null, "description", "venue"),
        Arguments.of(" ", "description", "venue"),
        Arguments.of("n".repeat(201), "description", "venue"),
        Arguments.of("name", null, "venue"),
        Arguments.of("name", "d".repeat(4001), "venue"),
        Arguments.of("name", "description", ""),
        Arguments.of("name", "description", "v".repeat(256)));
  }

  @Test
  void partialEditPreservesUnspecifiedFieldsAndExplicitNullMeansUnchanged() {
    var existing = request("before", "description", "venue").complete();
    var updated = new EventPatch("after", null, null, null, null, null).applyTo(existing);

    assertThat(updated)
        .isEqualTo(new EventDraft("after", "description", "venue", existing.schedule()));
    assertThat(new EventPatch(null, null, null, null, null, null).applyTo(existing))
        .isEqualTo(existing);
  }

  @Test
  void partialScheduleEditStillChecksCompleteTimeOrdering() {
    var existing = request("name", "description", "venue").complete();

    rejects(
        () -> new EventPatch(null, null, null, null, null, START.minusSeconds(1)).applyTo(existing),
        "INVALID_EVENT_SCHEDULE");
  }

  @ParameterizedTest
  @MethodSource("invalidTickets")
  void rejectsInvalidTicketConfiguration(String name, Long price, Integer stock) {
    rejects(() -> new TicketPatch(name, price, stock).complete(), "INVALID_TICKET_TYPE");
  }

  static Stream<Arguments> invalidTickets() {
    return Stream.of(
        Arguments.of(null, 100L, 10),
        Arguments.of(" ", 100L, 10),
        Arguments.of("n".repeat(101), 100L, 10),
        Arguments.of("name", null, 10),
        Arguments.of("name", -1L, 10),
        Arguments.of("name", 100L, null),
        Arguments.of("name", 100L, 0),
        Arguments.of("name", 100L, -1));
  }

  @Test
  void allowsFreeTicketsAndPreservesLargeIntegerCentAmounts() {
    var free = new TicketPatch(" free ", 0L, 1).complete();
    var updated = new TicketPatch(null, 1234567890123L, null).applyTo(free);

    assertThat(free.name()).isEqualTo("free");
    assertThat(free.priceCent()).isZero();
    assertThat(updated).isEqualTo(new TicketDefinition("free", 1234567890123L, 1));
  }

  @Test
  void partialTicketEditCannotIntroduceInvalidStock() {
    var existing = new TicketPatch("name", 100L, 10).complete();

    rejects(() -> new TicketPatch(null, null, 0).applyTo(existing), "INVALID_TICKET_TYPE");
  }

  private EventPatch request(String name, String description, String location) {
    return new EventPatch(
        name, description, location, START.plusSeconds(7200), START, START.plusSeconds(3600));
  }

  private void rejects(Runnable operation, String code) {
    assertThatThrownBy(operation::run)
        .isInstanceOf(EventRuleViolation.class)
        .satisfies(failure -> assertThat(((EventRuleViolation) failure).code()).isEqualTo(code));
  }
}
