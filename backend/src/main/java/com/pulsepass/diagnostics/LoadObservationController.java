package com.pulsepass.diagnostics;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LoadObservationController {
  private final LoadObservation observation;

  public LoadObservationController(LoadObservation observation) {
    this.observation = observation;
  }

  @GetMapping("/api/admin/load-test")
  public ResponseEntity<LoadObservation.State> state() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(observation.read());
  }
}
