package com.pulsepass;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class DatabaseMigrationTest extends MySqlIntegrationTest {
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Flyway flyway;

  @BeforeEach
  void clearIsolatedTestUsers() {
    jdbc.update("DELETE FROM app_user");
  }

  @Test
  void emptyDatabaseMigratesAndRepeatedMigrationPreservesExistingUser() {
    insertUser("migration-user", "USER");

    var result = flyway.migrate();

    assertThat(result.migrationsExecuted).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT role FROM app_user WHERE username = ?", String.class, "migration-user"))
        .isEqualTo("USER");
  }

  @Test
  void usernameMustBeUnique() {
    insertUser("same-user", "USER");

    assertThatThrownBy(() -> insertUser("same-user", "ADMIN"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void roleOutsideUserAndAdminIsRejectedByDatabase() {
    assertThatThrownBy(() -> insertUser("invalid-role", "SUPERUSER"))
        .hasRootCauseInstanceOf(SQLException.class)
        .rootCause()
        .satisfies(cause -> assertThat(((SQLException) cause).getErrorCode()).isEqualTo(3819));

    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE username = ?", Integer.class, "invalid-role"))
        .isZero();
  }

  private void insertUser(String username, String role) {
    jdbc.update(
        "INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, ?)",
        username,
        "test-only-noncredential",
        role);
  }
}
