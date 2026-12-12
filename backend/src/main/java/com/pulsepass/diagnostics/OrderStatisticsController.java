package com.pulsepass.diagnostics;

import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderStatisticsController {
  private static final Set<String> PARAMETERS = Set.of("eventId", "ticketTypeId", "page", "size");
  private final OrderStatisticsService statistics;

  public OrderStatisticsController(OrderStatisticsService statistics) {
    this.statistics = statistics;
  }

  @GetMapping("/api/admin/order-statistics")
  public ResponseEntity<OrderStatistics> read(
      @RequestParam MultiValueMap<String, String> parameters) {
    if (parameters.entrySet().stream()
        .anyMatch(entry -> !PARAMETERS.contains(entry.getKey()) || entry.getValue().size() != 1)) {
      throw new StatisticsQueryException();
    }
    StatisticsQuery query;
    try {
      query =
          new StatisticsQuery(
              optionalId(parameters.getFirst("eventId")),
              optionalId(parameters.getFirst("ticketTypeId")),
              Integer.parseInt(decimal(parameters.getFirst("page"), "0")),
              Integer.parseInt(decimal(parameters.getFirst("size"), "20")));
    } catch (NumberFormatException invalid) {
      throw new StatisticsQueryException();
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(statistics.read(query));
  }

  private Long optionalId(String value) {
    return value == null ? null : Long.parseLong(decimal(value, null));
  }

  private String decimal(String value, String fallback) {
    if (value == null) return fallback;
    if (!value.matches("[0-9]+")) throw new StatisticsQueryException();
    return value;
  }
}
