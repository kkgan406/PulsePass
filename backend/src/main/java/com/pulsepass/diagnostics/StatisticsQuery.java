package com.pulsepass.diagnostics;

public record StatisticsQuery(Long eventId, Long ticketTypeId, int page, int size) {
  public StatisticsQuery {
    if ((eventId != null && eventId <= 0)
        || (ticketTypeId != null && ticketTypeId <= 0)
        || page < 0
        || size < 1
        || size > 100) throw new StatisticsQueryException();
  }

  public long offset() {
    return (long) page * size;
  }
}
