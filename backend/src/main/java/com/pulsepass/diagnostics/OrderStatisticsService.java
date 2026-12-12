package com.pulsepass.diagnostics;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderStatisticsService {
  private final OrderStatisticsRepository repository;

  public OrderStatisticsService(OrderStatisticsRepository repository) {
    this.repository = repository;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 3)
  public OrderStatistics read(StatisticsQuery query) {
    var summary = repository.summary(query);
    var rows = repository.page(query);
    return new OrderStatistics(
        Instant.now(),
        query.page(),
        query.size(),
        summary.ticketTypes(),
        summary.totals(),
        List.copyOf(rows));
  }
}
