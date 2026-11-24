package com.pulsepass.security;

import com.pulsepass.common.ApiException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

@Configuration
public class IdentityConfiguration {
    @Bean
    TrustedIdentity authenticatedIdentity() {
        return () -> {
            var a=SecurityContextHolder.getContext().getAuthentication();
            return a!=null && a.isAuthenticated() && a.getPrincipal() instanceof AccountPrincipal p ? p.userId() : null;
        };
    }
    public static long require(TrustedIdentity identity) {
        Long user=identity.currentUserId();
        if(user==null || user<=0) throw new ApiException(HttpStatus.UNAUTHORIZED,"Authentication required");
        return user;
    }
}
