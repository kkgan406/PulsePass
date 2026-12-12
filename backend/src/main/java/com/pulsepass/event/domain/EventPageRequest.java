package com.pulsepass.event.domain;

public record EventPageRequest(int page, int size) {
  public EventPageRequest {
    if (page < 0 || size < 1 || size > 100) {
      throw new EventRuleViolation("INVALID_PAGINATION", "分页页码须非负，每页数量须在 1 到 100 之间");
    }
  }

  public long offset() {
    return (long) page * size;
  }
}
