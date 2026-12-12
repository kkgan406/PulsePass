package com.pulsepass.auth;

import java.io.Serial;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

public final class AccountPrincipal extends User {
  @Serial private static final long serialVersionUID = 1L;
  private final long accountId;
  private final String role;

  public AccountPrincipal(long accountId, String username, String passwordHash, String role) {
    super(username, passwordHash, AuthorityUtils.createAuthorityList("ROLE_" + role));
    this.accountId = accountId;
    this.role = role;
  }

  public long accountId() {
    return accountId;
  }

  public String role() {
    return role;
  }
}
