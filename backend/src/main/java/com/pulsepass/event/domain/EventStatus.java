package com.pulsepass.event.domain;

import java.time.Instant;

public enum EventStatus {
  DRAFT,
  PUBLISHED,
  CLOSED;

  public EventStatus publish(boolean hasValidTicketType) {
    if (this != DRAFT) {
      throw new EventRuleViolation("INVALID_EVENT_STATE", "只有草稿活动可以发布");
    }
    if (!hasValidTicketType) {
      throw new EventRuleViolation("NO_VALID_TICKET_TYPE", "发布前至少配置一个有效票种");
    }
    return PUBLISHED;
  }

  public EventStatus close() {
    if (this == DRAFT) {
      throw new EventRuleViolation("INVALID_EVENT_STATE", "草稿活动不能直接关闭");
    }
    return CLOSED;
  }

  public boolean isPubliclyVisible() {
    return this != DRAFT;
  }

  public void requireDraftEdit() {
    if (this != DRAFT) {
      throw new EventRuleViolation("EVENT_FIELDS_FROZEN", "发布后不能编辑活动或票种配置");
    }
  }

  public void requirePurchasable(EventSchedule schedule, Instant now) {
    if (this != PUBLISHED || !schedule.isOnSaleAt(now)) {
      throw new EventRuleViolation("EVENT_NOT_ON_SALE", "活动当前不可购票");
    }
  }
}
