package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = "pulsepass.seed.password=synthetic-startup-password")
class SeedStartupTest extends MySqlIntegrationTest {
  @Autowired private JdbcTemplate jdbc;

  @AfterEach
  void clearIsolatedTestUsers() {
    jdbc.update("DELETE FROM app_user");
  }

  @Test
  void ordinaryStartupLeavesAccountsEmptyEvenWhenSeedPasswordIsConfigured() {
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user", Integer.class)).isZero();
  }

  @Test
  void explicitSeedStartupCreatesConfiguredUsersAndSecondStartupPreservesRows() {
    try (var first = startSeedApplication()) {
      assertThat(first.isActive()).isTrue();
      assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user", Integer.class)).isEqualTo(5);
    }
    var originalRows = jdbc.queryForList("SELECT * FROM app_user ORDER BY id");

    try (var second = startSeedApplication()) {
      assertThat(second.isActive()).isTrue();
      assertThat(jdbc.queryForList("SELECT * FROM app_user ORDER BY id")).isEqualTo(originalRows);
    }
  }

  private ConfigurableApplicationContext startSeedApplication() {
    return new SpringApplicationBuilder(PulsePassApplication.class)
        .web(WebApplicationType.NONE)
        .profiles("seed")
        .properties(
            "DB_URL=" + MYSQL.getJdbcUrl(),
            "DB_USERNAME=" + MYSQL.getUsername(),
            "DB_PASSWORD=" + MYSQL.getPassword(),
            "pulsepass.seed.password=synthetic-startup-password",
            "pulsepass.seed.load-users=2",
            "spring.main.banner-mode=off")
        .run();
  }
}
