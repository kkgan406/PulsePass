package com.pulsepass.activity;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/activities")
public class ActivityController {
    private final ActivityService service;
    public ActivityController(ActivityService service) { this.service = service; }
    @PostMapping public ResponseEntity<ActivityDto.View> create(@Valid @RequestBody ActivityDto.Create input) {
        var created = service.create(input);
        return ResponseEntity.created(URI.create("/api/v1/activities/" + created.id())).body(created);
    }
    @GetMapping("/{id}") public ActivityDto.View get(@PathVariable long id) { return service.get(id); }
    @GetMapping public List<ActivityDto.View> list(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int pageSize) { return service.page(page,pageSize); }
}
