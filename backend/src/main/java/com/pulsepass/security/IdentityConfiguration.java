package com.pulsepass.security;

import com.pulsepass.common.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

@Configuration
public class IdentityConfiguration {
    @Bean @ConditionalOnMissingBean(TrustedIdentity.class)
    TrustedIdentity noIdentity() { return () -> null; }
    public static long require(TrustedIdentity identity) {
        Long user=identity.currentUserId();
        if(user==null || user<=0) throw new ApiException(HttpStatus.UNAUTHORIZED,"Authentication required");
        return user;
    }
}
