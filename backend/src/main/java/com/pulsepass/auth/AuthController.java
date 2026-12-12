package com.pulsepass.auth;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
  @GetMapping("/csrf")
  public CsrfView csrf(CsrfToken csrf) {
    return new CsrfView(csrf.getHeaderName(), csrf.getToken());
  }

  @GetMapping("/me")
  public CurrentUser me(@AuthenticationPrincipal AccountPrincipal account) {
    return CurrentUser.from(account);
  }

  public record CsrfView(String headerName, String token) {}
}
