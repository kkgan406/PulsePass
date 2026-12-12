package com.pulsepass.seed;

import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoAccountSeeder {
  private final JdbcTemplate jdbc;
  private final PasswordEncoder passwordEncoder;

  public DemoAccountSeeder(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
    this.jdbc = jdbc;
    this.passwordEncoder = passwordEncoder;
  }

  @Transactional
  public void seed(SeedOptions options) {
    createIfMissing("demo-admin", "ADMIN", options.password());
    createIfMissing("demo-user-1", "USER", options.password());
    createIfMissing("demo-user-2", "USER", options.password());
    for (int index = 1; index <= options.loadUsers(); index++) {
      createIfMissing(
          String.format(Locale.ROOT, "load-user-%05d", index), "USER", options.password());
    }
  }

  private void createIfMissing(String username, String role, String password) {
    var existingRoles =
        jdbc.queryForList("SELECT role FROM app_user WHERE username = ?", String.class, username);
    if (!existingRoles.isEmpty()) {
      if (!existingRoles.getFirst().equals(role)) {
        throw new IllegalStateException("Existing seed account has a different role");
      }
      return;
    }
    jdbc.update(
        "INSERT INTO app_user (username, password_hash, role) VALUES (?, ?, ?)",
        username,
        passwordEncoder.encode(password),
        role);
  }
}
