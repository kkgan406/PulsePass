package com.pulsepass.security;

import java.util.Collection;
import java.util.List;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public final class AccountPrincipal implements UserDetails, CredentialsContainer {
    private final long userId, version;
    private final String username, role;
    private String password;
    private final boolean enabled;
    public AccountPrincipal(long userId,String username,String password,String role,boolean enabled,long version) {
        this.userId=userId;this.username=username;this.password=password;this.role=role;this.enabled=enabled;this.version=version;
    }
    public long userId(){return userId;}
    public long version(){return version;}
    public String role(){return role;}
    @Override public Collection<? extends GrantedAuthority> getAuthorities(){return List.of(new SimpleGrantedAuthority("ROLE_"+role));}
    @Override public String getPassword(){return password;}
    @Override public String getUsername(){return username;}
    @Override public boolean isEnabled(){return enabled;}
    @Override public void eraseCredentials(){password=null;}
}
