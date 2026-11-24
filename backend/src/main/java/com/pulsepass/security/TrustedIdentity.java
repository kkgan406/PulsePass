package com.pulsepass.security;

/** A server-supplied identity, never derived from request headers or payloads. */
public interface TrustedIdentity {
    Long currentUserId();
}
