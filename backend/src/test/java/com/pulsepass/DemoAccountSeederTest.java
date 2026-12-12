package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pulsepass.seed.DemoAccountSeeder;
import com.pulsepass.seed.SeedOptions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootTest
class DemoAccountSeederTest extends MySqlIntegrationTest {
  private static final String SYNTHETIC_PASSWORD = "synthetic-test-password";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private DemoAccountSeeder seeder;
  @Autowired private PasswordEncoder passwords;

  @BeforeEach
  void clearIsolatedTestUsers() {
    jdbc.update("DELETE FROM app_user");
  }

  @Test
  void createsAdminAndTwoUsersWithDistinctVerifiablePasswordHashes() {
    seeder.seed(new SeedOptions(SYNTHETIC_PASSWORD, 0));

    assertThat(jdbc.queryForMap("SELECT username, role FROM app_user WHERE role = 'ADMIN'"))
        .containsEntry("username", "demo-admin");
    assertThat(
            jdbc.queryForList(
                "SELECT username FROM app_user WHERE role = 'USER' ORDER BY username",
                String.class))
        .containsExactly("demo-user-1", "demo-user-2");
    var hashes = jdbc.queryForList("SELECT password_hash FROM app_user", String.class);
    assertThat(hashes).hasSize(3).doesNotHaveDuplicates();
    assertThat(hashes)
        .allSatisfy(
            hash -> {
              assertThat(hash).startsWith("$2a$10$").isNotEqualTo(SYNTHETIC_PASSWORD);
              assertThat(passwords.matches(SYNTHETIC_PASSWORD, hash)).isTrue();
            });
  }

  @Test
  void rerunAndReducedCountPreserveExistingRowsAndIncreasedCountOnlyAddsMissingUsers() {
    seeder.seed(new SeedOptions(SYNTHETIC_PASSWORD, 1));
    jdbc.update(
        "INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, ?)",
        "unrelated-account",
        "test-only-unrelated-hash",
        "USER");
    var originalRows = snapshot();

    seeder.seed(new SeedOptions("another-synthetic-password", 0));

    assertThat(snapshot()).isEqualTo(originalRows);

    seeder.seed(new SeedOptions("another-synthetic-password", 3));

    assertThat(snapshot()).containsAll(originalRows).hasSize(7);
    assertThat(
            passwords.matches(
                "another-synthetic-password",
                jdbc.queryForObject(
                    "SELECT password_hash FROM app_user WHERE username = ?",
                    String.class,
                    "load-user-00003")))
        .isTrue();
  }

  @Test
  void generatesTwoHundredIndependentLoadUsers() {
    seeder.seed(new SeedOptions(SYNTHETIC_PASSWORD, 200));

    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user", Integer.class)).isEqualTo(203);
    var users =
        jdbc.queryForList(
            "SELECT username FROM app_user WHERE username LIKE 'load-user-%' AND role = 'USER'"
                + " ORDER BY username",
            String.class);
    assertThat(users)
        .hasSize(200)
        .doesNotHaveDuplicates()
        .startsWith("load-user-00001")
        .endsWith("load-user-00200");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(DISTINCT password_hash) FROM app_user", Integer.class))
        .isEqualTo(203);
  }

  @Test
  void conflictingReservedRoleFailsAndRollsBackNewAccountsWithoutChangingExistingData() {
    jdbc.update(
        "INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, ?)",
        "demo-user-2",
        "existing-test-hash",
        "ADMIN");
    var originalRows = snapshot();

    assertThatThrownBy(() -> seeder.seed(new SeedOptions(SYNTHETIC_PASSWORD, 0)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Existing seed account has a different role");

    assertThat(snapshot()).isEqualTo(originalRows);
  }

  private List<Map<String, Object>> snapshot() {
    return jdbc.queryForList(
        "SELECT id, username, password_hash, role, created_at FROM app_user ORDER BY id");
  }
}
