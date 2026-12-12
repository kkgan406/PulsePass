package com.pulsepass.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.PulsePassApplication;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Test-owned production JVM; test classes are deliberately excluded from its classpath. */
public final class ApplicationChild implements AutoCloseable {
  private final Process process;
  private final Path output;
  private final String secret;
  private int port;

  private ApplicationChild(Process process, Path output, String secret) {
    this.process = process;
    this.output = output;
    this.secret = secret;
  }

  public static ApplicationChild start(
      Path directory,
      String name,
      String url,
      String username,
      String password,
      String seedPassword,
      boolean seed)
      throws Exception {
    Files.createDirectories(directory);
    var main =
        Path.of(
                PulsePassApplication.class
                    .getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI())
            .toRealPath();
    var entries = new ArrayList<String>();
    entries.add(main.toString());
    Arrays.stream(
            Objects.requireNonNull(
                    System.getProperty("surefire.test.class.path"),
                    "Surefire test classpath required")
                .split(Pattern.quote(File.pathSeparator)))
        .map(Path::of)
        .filter(Files::isRegularFile)
        .filter(path -> path.toString().endsWith(".jar"))
        .map(Path::toString)
        .forEach(entries::add);
    if (entries.size() < 2 || !Files.isDirectory(main))
      throw new AssertionError("Compiled main classes and runtime dependencies required");
    String classpath = String.join(File.pathSeparator, entries);
    var arguments = directory.resolve(name + ".args");
    Files.writeString(
        arguments,
        "-cp\n"
            + quote(classpath)
            + "\ncom.pulsepass.PulsePassApplication\n"
            + "--spring.config.location=classpath:/application.yaml\n--server.address=127.0.0.1\n--server.port=0\n--spring.main.banner-mode=off\n"
            + "--spring.profiles.active="
            + (seed ? "seed" : "restart-test")
            + "\n--pulsepass.seed.load-users=0\n");
    var java =
        Path.of(
            System.getProperty("java.home"),
            "bin",
            System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
    var output = directory.resolve(name + ".log");
    var builder =
        new ProcessBuilder(java.toString(), "@" + arguments.toAbsolutePath())
            .directory(main.getParent().getParent().toFile())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile());
    builder.environment().put("DB_URL", url);
    builder.environment().put("DB_USERNAME", username);
    builder.environment().put("DB_PASSWORD", password);
    builder.environment().put("PULSEPASS_SEED_PASSWORD", seedPassword);
    var child = new ApplicationChild(builder.start(), output, seedPassword);
    try {
      child.awaitReady(seed);
      return child;
    } catch (Exception | AssertionError failure) {
      child.close();
      throw failure;
    }
  }

  public int port() {
    return port;
  }

  public long pid() {
    return process.pid();
  }

  public boolean alive() {
    return process.isAlive();
  }

  public void crash() throws InterruptedException {
    process.destroyForcibly();
    if (!process.waitFor(10, TimeUnit.SECONDS))
      throw new AssertionError("Test-owned JVM did not terminate");
    if (process.isAlive()) throw new AssertionError("Old JVM still alive");
  }

  private void awaitReady(boolean seeded) throws Exception {
    var deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
    var pattern = Pattern.compile("Tomcat started on port (\\d+) \\(http\\)");
    var json = new ObjectMapper();
    try (var probe = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()) {
      while (System.nanoTime() < deadline) {
        if (!process.isAlive())
          throw new AssertionError("Application child stopped before readiness; inspect " + output);
        var log = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
        var match = pattern.matcher(log);
        if (match.find()) {
          port = Integer.parseInt(match.group(1));
          try {
            var response =
                probe.send(
                    HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + port + "/api/events?page=0&size=1"))
                        .timeout(Duration.ofSeconds(1))
                        .GET()
                        .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200
                && (!seeded || json.readTree(response.body()).path("totalElements").asLong() >= 1))
              return;
          } catch (IOException notReady) {
            // Bounded polling observes real HTTP readiness; no fixed startup delay.
          }
        }
        Thread.sleep(100);
      }
    }
    throw new AssertionError("Application child readiness deadline exceeded; inspect " + output);
  }

  private static String quote(String value) {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  @Override
  public void close() throws Exception {
    try {
      if (process.isAlive()) {
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) crash();
      }
    } finally {
      Files.writeString(output, Files.readString(output).replace(secret, "[REDACTED]"));
    }
  }
}
