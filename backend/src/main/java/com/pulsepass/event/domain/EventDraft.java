package com.pulsepass.event.domain;

public record EventDraft(String name, String description, String location, EventSchedule schedule) {
  public EventDraft {
    if (name == null
        || name.isBlank()
        || name.length() > 200
        || description == null
        || description.length() > 4000
        || location == null
        || location.isBlank()
        || location.length() > 255
        || schedule == null) {
      throw new EventRuleViolation("INVALID_EVENT_FIELDS", "活动名称、描述、地点或时间不合法");
    }
    name = name.strip();
    location = location.strip();
  }
}
