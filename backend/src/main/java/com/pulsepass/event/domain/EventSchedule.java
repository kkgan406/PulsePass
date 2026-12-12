package com.pulsepass.event.domain;

import java.time.Instant;
import java.util.Objects;

public record EventSchedule(Instant saleStartsAt, Instant saleEndsAt, Instant eventStartsAt) {
  public EventSchedule {
    if (saleStartsAt == null
        || saleEndsAt == null
        || eventStartsAt == null
        || !saleStartsAt.isBefore(saleEndsAt)
        || saleEndsAt.isAfter(eventStartsAt)) {
      throw new EventRuleViolation("INVALID_EVENT_SCHEDULE", "售票开始必须早于结束，售票结束不得晚于活动开始，且时间均为必填");
    }
  }

  public boolean isOnSaleAt(Instant now) {
    Objects.requireNonNull(now, "Current server time is required");
    return !now.isBefore(saleStartsAt) && now.isBefore(saleEndsAt);
  }
}
