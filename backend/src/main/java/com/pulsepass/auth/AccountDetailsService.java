package com.pulsepass.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class AccountDetailsService implements UserDetailsService {
  private final JdbcTemplate jdbc;

  public AccountDetailsService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public UserDetails loadUserByUsername(String username) {
    return jdbc
        .query(
            "SELECT id, username, password_hash, role FROM app_user WHERE username = ?",
            (row, index) ->
                new AccountPrincipal(
                    row.getLong("id"),
                    row.getString("username"),
                    row.getString("password_hash"),
                    row.getString("role")),
            username)
        .stream()
        .findFirst()
        .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
  }
}
