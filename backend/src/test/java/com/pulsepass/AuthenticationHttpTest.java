package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;

import com.pulsepass.auth.AccountDetailsService;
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
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationHttpTest extends SecurityHttpTestSupport {
  private static final String PASSWORD = "synthetic-auth-password";
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;
  @MockitoSpyBean private AccountDetailsService accounts;

  @BeforeEach
  void prepareIsolatedAccounts() {
    jdbc.update("DELETE FROM app_user");
    seeder.seed(new SeedOptions(PASSWORD, 0));
  }

  @Test
  void internalAuthenticationFailureReturnsUnavailableWithoutLeakingPrivateDetails()
      throws Exception {
    doThrow(new InternalAuthenticationServiceException("synthetic-private-database-detail"))
        .when(accounts)
        .loadUserByUsername("fault-account");
    var browser = browser();

    var response =
        browser.form(
            "/api/auth/login", Map.of("username", "fault-account", "password", PASSWORD), true);

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(body(response).path("code").asText()).isEqualTo("AUTH_UNAVAILABLE");
    assertThat(response.body()).doesNotContain("synthetic-private-database-detail", PASSWORD);
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(401);
  }

  @Test
  void anonymousCurrentUserReturnsJsonUnauthorizedWithRequestId() throws Exception {
    var response = browser().get("/api/auth/me");

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(body(response).path("code").asText()).isEqualTo("UNAUTHENTICATED");
    assertThat(body(response).path("requestId").asText()).isNotBlank();
    assertThat(response.headers().firstValue("X-Request-Id"))
        .hasValue(body(response).path("requestId").asText());
    assertThat(response.body()).doesNotContain("password", "exception", "stackTrace");
  }

  @Test
  void validCredentialsAuthenticateAndCurrentUserComesFromServer() throws Exception {
    var browser = browser();
    var response =
        browser.form(
            "/api/auth/login", Map.of("username", "demo-user-1", "password", PASSWORD), true);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("username").asText()).isEqualTo("demo-user-1");
    assertThat(body(response).path("role").asText()).isEqualTo("USER");
    assertThat(body(response).path("id").asLong())
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT id FROM app_user WHERE username = ?", Long.class, "demo-user-1"));
    var current = browser.get("/api/auth/me");
    assertThat(current.statusCode()).isEqualTo(200);
    assertThat(body(current)).isEqualTo(body(response));
    assertThat(response.body()).doesNotContain("password", PASSWORD, "$2a$");
  }

  @ParameterizedTest
  @ValueSource(strings = {"demo-user-1", "missing-account", "' OR 1=1 --"})
  void incorrectCredentialsFailWithoutAuthenticatingOrDisclosingAccountExistence(String username)
      throws Exception {
    var browser = browser();
    var response =
        browser.form(
            "/api/auth/login",
            Map.of("username", username, "password", "incorrect-password"),
            true);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(body(response).path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
    assertThat(body(response).path("message").asText()).isEqualTo("账号或密码错误");
    assertThat(response.body()).doesNotContain(username, "incorrect-password", "$2a$");
    assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(401);
  }

  @Test
  void submittedIdentityAndRoleCannotOverrideAuthenticatedAccount() throws Exception {
    var browser = browser();
    var response =
        browser.form(
            "/api/auth/login",
            Map.of(
                "username", "demo-user-2",
                "password", PASSWORD,
                "userId", "1",
                "role", "ADMIN"),
            true);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(body(response).path("role").asText()).isEqualTo("USER");
    assertThat(body(response).path("id").asLong())
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT id FROM app_user WHERE username = ?", Long.class, "demo-user-2"));
  }
}
