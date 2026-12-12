package com.pulsepass.event.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

public record EventPatch(
    String name,
    String description,
    String location,
    Instant eventStartsAt,
    Instant saleStartsAt,
    Instant saleEndsAt) {
  public EventPatch {
    eventStartsAt = precise(eventStartsAt);
    saleStartsAt = precise(saleStartsAt);
    saleEndsAt = precise(saleEndsAt);
  }

  public EventDraft complete() {
    return new EventDraft(
        name, description, location, new EventSchedule(saleStartsAt, saleEndsAt, eventStartsAt));
  }

  public EventDraft applyTo(EventDraft existing) {
    var schedule = existing.schedule();
    return new EventPatch(
            name == null ? existing.name() : name,
            description == null ? existing.description() : description,
            location == null ? existing.location() : location,
            eventStartsAt == null ? schedule.eventStartsAt() : eventStartsAt,
            saleStartsAt == null ? schedule.saleStartsAt() : saleStartsAt,
            saleEndsAt == null ? schedule.saleEndsAt() : saleEndsAt)
        .complete();
  }

  private static Instant precise(Instant value) {
    return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
  }
}
