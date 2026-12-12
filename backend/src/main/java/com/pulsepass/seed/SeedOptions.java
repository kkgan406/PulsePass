package com.pulsepass.seed;

import java.nio.charset.StandardCharsets;

public final class SeedOptions {
  private final String password;
  private final int loadUsers;

  public SeedOptions(String password, int loadUsers) {
    if (password == null
        || password.isBlank()
        || password.codePointCount(0, password.length()) < 12
        || password.getBytes(StandardCharsets.UTF_8).length > 72) {
      throw new IllegalArgumentException(
          "Seed password must have at least 12 characters and at most 72 UTF-8 bytes");
    }
    if (loadUsers < 0 || loadUsers > 10000) {
      throw new IllegalArgumentException("Load user count must be between 0 and 10000");
    }
    this.password = password;
    this.loadUsers = loadUsers;
  }

  String password() {
    return password;
  }

  public int loadUsers() {
    return loadUsers;
  }
}
