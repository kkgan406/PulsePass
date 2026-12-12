package com.pulsepass.auth;

public record CurrentUser(long id, String username, String role) {
  static CurrentUser from(AccountPrincipal account) {
    return new CurrentUser(account.accountId(), account.getUsername(), account.role());
  }
}
