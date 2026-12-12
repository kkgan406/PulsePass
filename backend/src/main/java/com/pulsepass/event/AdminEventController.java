package com.pulsepass.event;

import com.pulsepass.event.domain.EventPatch;
import com.pulsepass.event.domain.TicketPatch;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/events")
public class AdminEventController {
  private final EventService events;

  public AdminEventController(EventService events) {
    this.events = events;
  }

  @PostMapping
  public ResponseEntity<EventView> create(@RequestBody EventPatch request) {
    var result = events.create(request);
    return ResponseEntity.created(URI.create("/api/admin/events/" + result.id())).body(result);
  }

  @GetMapping("/{eventId}")
  public EventView detail(@PathVariable long eventId) {
    return events.adminDetail(eventId);
  }

  @PatchMapping("/{eventId}")
  public EventView edit(@PathVariable long eventId, @RequestBody EventPatch request) {
    return events.edit(eventId, request);
  }

  @GetMapping
  public EventPage list(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    return events.adminList(page, size);
  }

  @PostMapping("/{eventId}/publish")
  public EventView publish(@PathVariable long eventId) {
    return events.publish(eventId);
  }

  @PostMapping("/{eventId}/close")
  public EventView close(@PathVariable long eventId) {
    return events.close(eventId);
  }

  @PostMapping("/{eventId}/ticket-types")
  @ResponseStatus(HttpStatus.CREATED)
  public TicketView addTicket(@PathVariable long eventId, @RequestBody TicketPatch request) {
    return events.addTicket(eventId, request);
  }

  @PatchMapping("/{eventId}/ticket-types/{ticketId}")
  public TicketView editTicket(
      @PathVariable long eventId, @PathVariable long ticketId, @RequestBody TicketPatch request) {
    return events.editTicket(eventId, ticketId, request);
  }
}
