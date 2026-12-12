package com.pulsepass.event;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
public class PublicEventController {
  private final EventService events;

  public PublicEventController(EventService events) {
    this.events = events;
  }

  @GetMapping("/{eventId}")
  public EventView detail(@PathVariable long eventId) {
    return events.publicDetail(eventId);
  }

  @GetMapping
  public EventPage list(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    return events.publicList(page, size);
  }
}
