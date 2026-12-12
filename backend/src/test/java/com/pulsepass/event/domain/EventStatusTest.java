package com.pulsepass.event.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class EventStatusTest {
  private static final Instant START = Instant.parse("2030-01-01T10:00:00Z");
  private static final EventSchedule SCHEDULE =
      new EventSchedule(START, START.plusSeconds(3600), START.plusSeconds(7200));

  @Test
  void draftWithValidTicketTypeCanPublish() {
    assertThat(EventStatus.DRAFT.publish(true)).isEqualTo(EventStatus.PUBLISHED);
  }

  @Test
  void draftWithoutValidTicketTypeCannotPublish() {
    rejects(() -> EventStatus.DRAFT.publish(false), "NO_VALID_TICKET_TYPE");
  }

  @ParameterizedTest
  @EnumSource(
      value = EventStatus.class,
      names = {"PUBLISHED", "CLOSED"})
  void nonDraftCannotPublishAgain(EventStatus status) {
    rejects(() -> status.publish(true), "INVALID_EVENT_STATE");
  }

  @Test
  void publishedEventCanClose() {
    assertThat(EventStatus.PUBLISHED.close()).isEqualTo(EventStatus.CLOSED);
  }

  @Test
  void draftCannotSkipPublishingAndClose() {
    rejects(() -> EventStatus.DRAFT.close(), "INVALID_EVENT_STATE");
  }

  @Test
  void repeatedCloseReturnsExistingClosedState() {
    assertThat(EventStatus.CLOSED.close()).isEqualTo(EventStatus.CLOSED);
  }

  @ParameterizedTest
  @EnumSource(EventStatus.class)
  void onlyDraftAllowsEditing(EventStatus status) {
    if (status == EventStatus.DRAFT) {
      assertThatCode(status::requireDraftEdit).doesNotThrowAnyException();
    } else {
      rejects(status::requireDraftEdit, "EVENT_FIELDS_FROZEN");
    }
  }

  @ParameterizedTest
  @EnumSource(EventStatus.class)
  void draftIsHiddenAndBothPublishedAndClosedArePublic(EventStatus status) {
    assertThat(status.isPubliclyVisible()).isEqualTo(status != EventStatus.DRAFT);
  }

  @ParameterizedTest
  @MethodSource("purchaseCases")
  void purchaseRequiresBothPublishedStateAndCurrentSaleWindow(
      EventStatus status, Instant now, boolean allowed) {
    if (allowed) {
      assertThatCode(() -> status.requirePurchasable(SCHEDULE, now)).doesNotThrowAnyException();
    } else {
      rejects(() -> status.requirePurchasable(SCHEDULE, now), "EVENT_NOT_ON_SALE");
    }
  }

  static Stream<Arguments> purchaseCases() {
    return Stream.of(
        Arguments.of(EventStatus.DRAFT, START, false),
        Arguments.of(EventStatus.CLOSED, START, false),
        Arguments.of(EventStatus.PUBLISHED, START.minusNanos(1), false),
        Arguments.of(EventStatus.PUBLISHED, START, true),
        Arguments.of(EventStatus.PUBLISHED, START.plusSeconds(3600).minusNanos(1), true),
        Arguments.of(EventStatus.PUBLISHED, START.plusSeconds(3600), false),
        Arguments.of(EventStatus.PUBLISHED, START.plusSeconds(7200), false));
  }

  private void rejects(Runnable operation, String code) {
    assertThatThrownBy(operation::run)
        .isInstanceOf(EventRuleViolation.class)
        .satisfies(failure -> assertThat(((EventRuleViolation) failure).code()).isEqualTo(code));
  }
}
