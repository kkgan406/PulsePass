package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

class SessionRestartTest extends SecurityHttpTestSupport {
  @Test
  void httpsDeploymentCanRequireSecureHttpOnlySameSiteCookie() throws Exception {
    try (var application = startApplication("--server.servlet.session.cookie.secure=true")) {
      var browser = new Browser(application.getWebServer().getPort());
      var response = browser.get("/api/auth/csrf");

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.headers().allValues("Set-Cookie"))
          .anySatisfy(
              cookie ->
                  assertThat(cookie).contains("SESSION=", "Secure", "HttpOnly", "SameSite=Lax"));
    }
  }

  @Test
  void persistedCookieAuthenticatesAfterFirstApplicationHasStopped() throws Exception {
    Browser original;
    try (var first = startApplication()) {
      json = first.getBean(ObjectMapper.class);
      first.getBean(DemoAccountSeeder.class).seed(new SeedOptions("synthetic-restart-password", 0));
      original = new Browser(first.getWebServer().getPort());
      assertThat(
              original
                  .form(
                      "/api/auth/login",
                      Map.of("username", "demo-user-1", "password", "synthetic-restart-password"),
                      true)
                  .statusCode())
          .isEqualTo(200);
    }

    try (var restarted = startApplication()) {
      var restored = new Browser(restarted.getWebServer().getPort());
      for (var cookie : original.cookies.getCookieStore().getCookies()) {
        restored.cookies.getCookieStore().add(URI.create("http://127.0.0.1"), cookie);
      }

      var response = restored.get("/api/auth/me");

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(body(response).path("username").asText()).isEqualTo("demo-user-1");
      assertThat(body(response).path("role").asText()).isEqualTo("USER");
    }
  }

  private ServletWebServerApplicationContext startApplication(String... overrides) {
    var arguments = new ArrayList<>(List.of("--server.port=0"));
    arguments.addAll(List.of(overrides));
    return (ServletWebServerApplicationContext)
        new SpringApplicationBuilder(PulsePassApplication.class)
            .web(WebApplicationType.SERVLET)
            .properties(
                "DB_URL=" + MYSQL.getJdbcUrl(),
                "DB_USERNAME=" + MYSQL.getUsername(),
                "DB_PASSWORD=" + MYSQL.getPassword(),
                "spring.main.banner-mode=off")
            .run(arguments.toArray(String[]::new));
  }
}
