package com.pulsepass.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LoadObservationTest {
  @TempDir Path directory;
  ObjectMapper json = new ObjectMapper();

  String snapshot(String status, Instant time) {
    return """
      {"status":"%s","stage":"FINISHED","mode":"SMOKE","vus":2,
       "runId":"de775882-14f4-45cf-9d25-a6e805a43b96","elapsedSeconds":4,
       "observedAt":"%s","counts":{"NEW_ORDER":7,"REPLAY":1,"BUSINESS_REJECTION":0,"IN_PROGRESS":0,"SYSTEM_FAILURE":0},
       "measured":{"totalRequests":8,"p95Millis":12.5},"failureCode":null,"password":"secret"}
      """
        .formatted(status, time);
  }

  LoadObservation service() {
    return new LoadObservation(directory.toString(), json);
  }

  void write(String text) throws Exception {
    Files.writeString(directory.resolve("admin-state.json"), text);
  }

  @Test
  void absentAndUnconfiguredNeverBecomeZeroMetrics() {
    assertThat(service().read().reason()).isEqualTo("NO_RUN");
    assertThat(new LoadObservation("", json).read().reason()).isEqualTo("NOT_CONFIGURED");
    assertThat(service().read().snapshot()).isNull();
  }

  @Test
  void exposesOnlyAllowedFieldsAndActualMeasurement() throws Exception {
    write(snapshot("PASS", Instant.now()));
    var state = service().read();
    assertThat(state.available()).isTrue();
    assertThat(state.snapshot().path("counts").path("NEW_ORDER").asInt()).isEqualTo(7);
    assertThat(state.snapshot().path("measured").path("p95Millis").asDouble()).isEqualTo(12.5);
    assertThat(state.snapshot().has("password")).isFalse();
  }

  @Test
  void staleRunningIsExplicitButFinishedArchiveRemainsUsable() throws Exception {
    write(snapshot("RUNNING", Instant.now().minusSeconds(20)));
    assertThat(service().read().stale()).isTrue();
    write(snapshot("PASS", Instant.now().minusSeconds(3600)));
    assertThat(service().read().stale()).isFalse();
  }

  @Test
  void malformedOversizedAndUnsafeCountsAreUnavailable() throws Exception {
    for (var text :
        new String[] {
          "{",
          "x".repeat(65537),
          snapshot("PASS", Instant.now()).replace("\"NEW_ORDER\":7", "\"NEW_ORDER\":-1"),
          snapshot("UNTRUSTED", Instant.now())
        }) {
      write(text);
      assertThat(service().read().available()).isFalse();
      assertThat(service().read().snapshot()).isNull();
    }
  }
}
