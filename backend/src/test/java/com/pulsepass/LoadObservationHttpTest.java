package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoadObservationHttpTest extends EventHttpTestSupport {
  static final Path directory;

  static {
    try {
      directory = Files.createTempDirectory("pulsepass-load-http-");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void statusDirectory(DynamicPropertyRegistry properties) {
    properties.add("PULSEPASS_LOAD_STATUS_DIRECTORY", directory::toString);
  }

  @Test
  void adminReadsSnapshotThroughAuthenticatedNoStoreApiWithoutChangingBusinessCounters()
      throws Exception {
    Files.writeString(
        directory.resolve("admin-state.json"),
        """
      {"status":"RUNNING","stage":"DATA_PREPARATION","mode":"SMOKE","vus":2,
      "runId":"de775882-14f4-45cf-9d25-a6e805a43b96","elapsedSeconds":1,"observedAt":"%s",
      "counts":{"NEW_ORDER":7,"REPLAY":0,"BUSINESS_REJECTION":0,"IN_PROGRESS":0,"SYSTEM_FAILURE":0},"measured":null,"failureCode":null,"password":"secret"}
      """
            .formatted(Instant.now()));
    var admin = login("demo-admin");
    var before = body(admin.get("/api/admin/diagnostics")).path("purchase").path("requests");
    var response = admin.get("/api/admin/load-test");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    assertThat(body(response).path("available").asBoolean()).isTrue();
    assertThat(body(response).path("snapshot").path("counts").path("NEW_ORDER").asInt())
        .isEqualTo(7);
    assertThat(response.body()).doesNotContain("password", "secret", directory.toString());
    assertThat(body(admin.get("/api/admin/diagnostics")).path("purchase").path("requests"))
        .isEqualTo(before);
  }

  @Test
  void anonymousAndUserCannotReadLoadStatus() throws Exception {
    assertThat(browser().get("/api/admin/load-test").statusCode()).isEqualTo(401);
    assertThat(login("demo-user-1").get("/api/admin/load-test").statusCode()).isEqualTo(403);
  }
}
