package com.pulsepass.ticket;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class TicketTypeController {
    private final TicketTypeService service;
    public TicketTypeController(TicketTypeService service) { this.service=service; }
    @PostMapping("/activities/{id}/ticket-types") public ResponseEntity<TicketDto.View> create(@PathVariable long id, @Valid @RequestBody TicketDto.Create input) {
        var created=service.create(id,input);
        return ResponseEntity.created(URI.create("/api/v1/ticket-types/"+created.id())).body(created);
    }
    @GetMapping("/activities/{id}/ticket-types") public List<TicketDto.View> list(@PathVariable long id) { return service.list(id); }
    @GetMapping("/ticket-types/{id}") public TicketDto.View get(@PathVariable long id) { return service.get(id); }
}
