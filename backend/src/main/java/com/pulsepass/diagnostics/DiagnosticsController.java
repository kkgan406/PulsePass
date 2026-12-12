package com.pulsepass.diagnostics;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DiagnosticsController {
  private final RuntimeDiagnostics runtime;
  private final PurchaseMetrics purchases;

  public DiagnosticsController(RuntimeDiagnostics runtime, PurchaseMetrics purchases) {
    this.runtime = runtime;
    this.purchases = purchases;
  }

  @GetMapping("/api/admin/diagnostics")
  public ResponseEntity<Snapshot> diagnostics() {
    var health = runtime.health();
    var pool = runtime.pool();
    var purchase = purchases.snapshot();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            new Snapshot(
                health, pool, purchase, "SINCE_COLLECTOR_START", "MILLISECONDS", true, false));
  }

  public record Snapshot(
      RuntimeDiagnostics.Health health,
      RuntimeDiagnostics.Pool pool,
      PurchaseMetrics.Snapshot purchase,
      String purchaseWindow,
      String latencyUnit,
      boolean successRateIncludesReplay,
      boolean p95Available) {}
}
