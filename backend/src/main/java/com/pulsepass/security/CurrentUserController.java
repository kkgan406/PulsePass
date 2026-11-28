package com.pulsepass.security;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CurrentUserController {
    public record UserView(long userId, String username, String role) { }
    @GetMapping("/api/v1/auth/me")
    public UserView me(@AuthenticationPrincipal AccountPrincipal principal) {
        return new UserView(principal.userId(), principal.getUsername(), principal.role());
    }
}
