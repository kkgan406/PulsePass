package com.pulsepass.event.domain;

import java.time.Instant;

public enum SalesStatus {
  DRAFT,
  CLOSED,
  NOT_STARTED,
  ENDED,
  SOLD_OUT,
  ON_SALE;

  public static SalesStatus observe(
      EventStatus status, EventSchedule schedule, Instant now, boolean hasStock) {
    if (status == EventStatus.DRAFT) return DRAFT;
    if (status == EventStatus.CLOSED) return CLOSED;
    if (now.isBefore(schedule.saleStartsAt())) return NOT_STARTED;
    if (!schedule.isOnSaleAt(now)) return ENDED;
    return hasStock ? ON_SALE : SOLD_OUT;
  }
}
