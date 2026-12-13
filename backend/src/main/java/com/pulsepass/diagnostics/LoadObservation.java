package com.pulsepass.diagnostics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class LoadObservation {
  private final Path source;
  private final ObjectMapper json;
  private static final List<String> COUNTS =
      List.of("NEW_ORDER", "REPLAY", "BUSINESS_REJECTION", "IN_PROGRESS", "SYSTEM_FAILURE");
  private static final List<String> MEASURES =
      List.of(
          "totalRequests",
          "uniqueNewOrders",
          "totalRps",
          "newOrdersPerSecond",
          "p50Millis",
          "p95Millis",
          "p99Millis",
          "systemErrorRate",
          "businessRejectionRate",
          "measurementComplete",
          "effectiveTransactionLoad");

  public LoadObservation(
      @Value("${PULSEPASS_LOAD_STATUS_DIRECTORY:}") String directory, ObjectMapper json) {
    this.source = directory.isBlank() ? null : Path.of(directory).resolve("admin-state.json");
    this.json = json;
  }

  public State read() {
    if (source == null) return unavailable("NOT_CONFIGURED");
    if (!Files.exists(source)) return unavailable("NO_RUN");
    try (var input = Files.newInputStream(source)) {
      byte[] bytes = input.readNBytes(65537);
      require(bytes.length <= 65536);
      var raw = json.readTree(bytes);
      require(raw != null && raw.isObject());
      require(List.of("RUNNING", "PASS", "FAIL").contains(raw.path("status").asText()));
      require(
          List.of(
                  "FINISHED",
                  "MEASUREMENT_OR_VALIDATION",
                  "WARMUP_OR_PREPARATION",
                  "DATA_PREPARATION",
                  "BUILD_OR_DATABASE_START")
              .contains(raw.path("stage").asText()));
      require(List.of("SMOKE", "FORMAL").contains(raw.path("mode").asText()));
      require(
          raw.path("vus").isIntegralNumber()
              && raw.path("vus").asInt() >= 1
              && raw.path("vus").asInt() <= 100);
      require(
          UUID.fromString(raw.path("runId").asText())
              .toString()
              .equals(raw.path("runId").asText()));
      var observed = Instant.parse(raw.path("observedAt").asText());
      require(!observed.isAfter(Instant.now().plusSeconds(5)));
      require(number(raw.path("elapsedSeconds")));
      ObjectNode safe = json.createObjectNode();
      for (var key :
          List.of("status", "stage", "mode", "vus", "runId", "elapsedSeconds", "observedAt"))
        safe.set(key, raw.get(key));
      var counts = safe.putObject("counts");
      for (var key : COUNTS) {
        var value = raw.path("counts").path(key);
        require(value.isIntegralNumber() && number(value) && value.asDouble() <= 9007199254740991d);
        counts.set(key, value);
      }
      var measures = raw.path("measured");
      if (measures.isNull()) safe.putNull("measured");
      else {
        require(measures.isObject());
        var output = safe.putObject("measured");
        for (var key : MEASURES) {
          var value = measures.path(key);
          if (value.isMissingNode() || value.isNull()) output.putNull(key);
          else {
            require(
                key.equals("measurementComplete") || key.equals("effectiveTransactionLoad")
                    ? value.isBoolean()
                    : number(value));
            output.set(key, value);
          }
        }
      }
      var failure = raw.path("failureCode");
      require(
          failure.isNull()
              || List.of("MAVEN_FAILED", "EVIDENCE_MISSING", "LOAD_FAILED")
                  .contains(failure.asText()));
      safe.set("failureCode", failure);
      return new State(
          true,
          null,
          raw.path("status").asText().equals("RUNNING")
              && observed.isBefore(Instant.now().minusSeconds(10)),
          safe);
    } catch (Exception failure) {
      return unavailable("STATUS_UNAVAILABLE");
    }
  }

  private static boolean number(JsonNode value) {
    return value.isNumber() && Double.isFinite(value.asDouble()) && value.asDouble() >= 0;
  }

  private static void require(boolean valid) {
    if (!valid) throw new IllegalArgumentException("INVALID_LOAD_STATUS");
  }

  private State unavailable(String reason) {
    return new State(false, reason, false, null);
  }

  public record State(boolean available, String reason, boolean stale, JsonNode snapshot) {}
}
