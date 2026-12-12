package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CsrfHttpTest extends SecurityHttpTestSupport {
  private static final String PASSWORD = "synthetic-csrf-password";
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;

  @BeforeEach
  void prepareIsolatedAccounts() {
    jdbc.update("DELETE FROM app_user");
    seeder.seed(new SeedOptions(PASSWORD, 0));
  }

  @Test
  void csrfBootstrapUsesNonCacheableResponseAndHttpOnlySameSiteSessionCookie() throws Exception {
    var response = browser().get("/api/auth/csrf");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("token").asText()).isNotBlank();
    assertThat(body(response).path("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
    assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
    assertThat(response.headers().allValues("Set-Cookie"))
        .anySatisfy(cookie -> assertThat(cookie).contains("SESSION=", "HttpOnly", "SameSite=Lax"));
  }

  @Test
  void missingLoginTokenRejectsCredentialsWithoutAuthenticating() throws Exception {
    var browser = browser();
    var response = browser.form("/api/auth/login", credentials(), false);

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(body(response).path("code").asText()).isEqualTo("CSRF_INVALID");
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(401);
  }

  @Test
  void missingAndInvalidLogoutTokensDoNotInvalidateAuthenticatedSession() throws Exception {
    var browser = browser();
    assertThat(browser.form("/api/auth/login", credentials(), true).statusCode()).isEqualTo(200);

    assertThat(browser.form("/api/auth/logout", Map.of(), false).statusCode()).isEqualTo(403);
    var invalid =
        browser.form("/api/auth/logout", Map.of(), Map.of("X-CSRF-TOKEN", "invalid-test-token"));
    assertThat(invalid.statusCode()).isEqualTo(403);
    assertThat(body(invalid).path("code").asText()).isEqualTo("CSRF_INVALID");
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(200);
    assertThat(browser.form("/api/auth/logout", Map.of(), true).statusCode()).isEqualTo(200);
  }

  @Test
  void preLoginTokenIsInvalidAfterAuthenticationAndFreshTokenAllowsLogout() throws Exception {
    var browser = browser();
    var oldToken = body(browser.get("/api/auth/csrf")).path("token").asText();
    assertThat(browser.form("/api/auth/login", credentials(), true).statusCode()).isEqualTo(200);

    var response = browser.form("/api/auth/logout", Map.of(), Map.of("X-CSRF-TOKEN", oldToken));

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(200);
    assertThat(browser.form("/api/auth/logout", Map.of(), true).statusCode()).isEqualTo(200);
  }

  @Test
  void getLogoutCannotChangeAuthenticatedSession() throws Exception {
    var browser = browser();
    assertThat(browser.form("/api/auth/login", credentials(), true).statusCode()).isEqualTo(200);

    assertThat(browser.get("/api/auth/logout").statusCode()).isIn(404, 405);
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/orders", "/api/admin/agent/chat", "/api/auth/logout"})
  void anonymousProtectedWriteReturnsUnauthorizedEvenWithoutCsrf(String path) throws Exception {
    var response = browser().form(path, Map.of(), false);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(body(response).path("code").asText()).isEqualTo("UNAUTHENTICATED");
  }

  @Test
  void anonymousLogoutWithValidTokenStillRequiresAuthentication() throws Exception {
    var response = browser().form("/api/auth/logout", Map.of(), true);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(body(response).path("code").asText()).isEqualTo("UNAUTHENTICATED");
  }

  private Map<String, String> credentials() {
    return Map.of("username", "demo-user-1", "password", PASSWORD);
  }
}
