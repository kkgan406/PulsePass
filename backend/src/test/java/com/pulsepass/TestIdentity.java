package com.pulsepass;

import com.pulsepass.security.TrustedIdentity;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Test-only server-side fixture; never reads an HTTP field. */
@TestConfiguration
public class TestIdentity {
    private static final ThreadLocal<Long> USER=new ThreadLocal<>();
    public static void set(long user) { USER.set(user); }
    public static void clear() { USER.remove(); }
    @Bean @Primary TrustedIdentity fixtureIdentity() { return USER::get; }
}
