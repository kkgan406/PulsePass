package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "PULSEPASS_LLM_MODE=MOCK")
class LoginBrowserIT extends MySqlIntegrationTest {
  @LocalServerPort private int port;
  @Autowired private DemoAccountSeeder seeder;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void browserAuthenticationFlowsAgainstIsolatedMySql() throws Exception {
    var frontend = Path.of(System.getProperty("pulsepass.frontend")).toRealPath();
    var runId = System.getProperty("browser.run-id", "current");
    assertThat(runId).matches("[A-Za-z0-9_-]{1,40}");
    var evidence = frontend.getParent().resolve(".local/evidence/m1.5/browser").resolve(runId);
    Files.createDirectories(evidence);
    var output = evidence.resolve("browser-run.log");
    var password = "synthetic-browser-" + UUID.randomUUID();
    seeder.seed(new SeedOptions(password, 0));

    var arguments =
        new ArrayList<>(
            List.of(
                System.getenv().getOrDefault("NODE_BINARY", "node"),
                frontend.resolve("node_modules/@playwright/test/cli.js").toString(),
                "test"));
    var grep = System.getProperty("browser.grep");
    if (grep != null) arguments.addAll(List.of("--grep", grep));
    var builder =
        new ProcessBuilder(arguments)
            .directory(frontend.toFile())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile());
    builder.environment().put("E2E_BACKEND_URL", "http://127.0.0.1:" + port);
    builder.environment().put("E2E_PASSWORD", password);
    builder.environment().put("E2E_OUTPUT_DIR", evidence.toString());
    var process = builder.start();
    boolean finished;
    try {
      finished = process.waitFor(150, TimeUnit.SECONDS);
    } finally {
      if (process.isAlive()) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        process.waitFor(10, TimeUnit.SECONDS);
      }
      var sanitized = Files.readString(output).replace(password, "[REDACTED]");
      Files.writeString(output, sanitized);
      try (var artifacts = Files.walk(evidence)) {
        for (var artifact : artifacts.filter(Files::isRegularFile).toList()) {
          var name = artifact.getFileName().toString();
          if (name.endsWith(".json") || name.endsWith(".md") || name.endsWith(".txt")) {
            Files.writeString(artifact, Files.readString(artifact).replace(password, "[REDACTED]"));
          }
        }
      }
      System.out.println(sanitized);
    }
    assertThat(finished).as("Browser execution completed within budget").isTrue();
    assertThat(process.exitValue()).as("Playwright result; see %s", output).isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user", Integer.class)).isEqualTo(3);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM ticket_type t WHERE t.available_stock < 0 OR t.available_stock > t.total_stock OR t.available_stock + (SELECT COUNT(*) FROM purchase_order o WHERE o.ticket_type_id = t.id AND o.status = 'CONFIRMED') <> t.total_stock",
                Integer.class))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM (SELECT user_id, ticket_type_id FROM purchase_order WHERE status = 'CONFIRMED' GROUP BY user_id, ticket_type_id HAVING COUNT(*) > 1) duplicates",
                Integer.class))
        .isZero();
  }
}
