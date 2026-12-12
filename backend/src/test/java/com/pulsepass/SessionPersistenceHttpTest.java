package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionPersistenceHttpTest extends SecurityHttpTestSupport {
  private static final String PASSWORD = "synthetic-session-password";
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;

  @BeforeEach
  void prepareIsolatedAccounts() {
    jdbc.update("DELETE FROM app_user");
    seeder.seed(new SeedOptions(PASSWORD, 0));
  }

  @Test
  void loginRotatesSessionAndPersistsAuthenticationInMySql() throws Exception {
    var browser = browser();
    assertThat(browser.get("/api/auth/csrf").statusCode()).isEqualTo(200);
    var before = sessionId(browser);

    login(browser);

    var after = sessionId(browser);
    assertThat(after).isNotEqualTo(before);
    assertThat(
            jdbc.queryForObject(
                "SELECT PRINCIPAL_NAME FROM SPRING_SESSION WHERE SESSION_ID = ?",
                String.class,
                after))
        .isEqualTo("demo-user-1");
    assertThat(sessionCount(before)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES a JOIN SPRING_SESSION s"
                    + " ON a.SESSION_PRIMARY_ID = s.PRIMARY_ID"
                    + " WHERE s.SESSION_ID = ? AND a.ATTRIBUTE_NAME = ?",
                Integer.class,
                after,
                "SPRING_SECURITY_CONTEXT"))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT MAX_INACTIVE_INTERVAL FROM SPRING_SESSION WHERE SESSION_ID = ?",
                Integer.class,
                after))
        .isEqualTo(1800);
  }

  @Test
  void logoutDeletesPersistedSessionAndCopiedCookieCannotAuthenticate() throws Exception {
    var browser = browser();
    login(browser);
    var sessionId = sessionId(browser);
    var copiedCookie =
        browser.cookies.getCookieStore().getCookies().stream()
            .filter(cookie -> cookie.getName().equals("SESSION"))
            .findFirst()
            .orElseThrow();
    var staleBrowser = browser();
    staleBrowser
        .cookies
        .getCookieStore()
        .add(java.net.URI.create("http://127.0.0.1"), copiedCookie);

    var logout = browser.form("/api/auth/logout", Map.of(), true);

    assertThat(logout.statusCode()).isEqualTo(200);
    assertThat(body(logout).path("status").asText()).isEqualTo("LOGGED_OUT");
    assertThat(sessionCount(sessionId)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE SESSION_PRIMARY_ID NOT IN"
                    + " (SELECT PRIMARY_ID FROM SPRING_SESSION)",
                Integer.class))
        .isZero();
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(401);
    assertThat(staleBrowser.get("/api/auth/me").statusCode()).isEqualTo(401);
  }

  @Test
  void expiredSessionIsRejectedUsingPersistedExpiryWithoutSleeping() throws Exception {
    var browser = browser();
    login(browser);
    var sessionId = sessionId(browser);
    long expiredAt = System.currentTimeMillis() - 60000;
    jdbc.update(
        "UPDATE SPRING_SESSION SET LAST_ACCESS_TIME = ?, MAX_INACTIVE_INTERVAL = 1, EXPIRY_TIME = ?"
            + " WHERE SESSION_ID = ?",
        expiredAt - 1000,
        expiredAt,
        sessionId);

    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(401);
    assertThat(sessionCount(sessionId)).isZero();
  }

  private void login(Browser browser) throws Exception {
    assertThat(
            browser
                .form(
                    "/api/auth/login",
                    Map.of("username", "demo-user-1", "password", PASSWORD),
                    true)
                .statusCode())
        .isEqualTo(200);
  }

  private String sessionId(Browser browser) {
    var cookie =
        browser.cookies.getCookieStore().getCookies().stream()
            .filter(value -> value.getName().equals("SESSION"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected persisted SESSION cookie"));
    return new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.UTF_8);
  }

  private int sessionCount(String sessionId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?", Integer.class, sessionId);
  }
}
