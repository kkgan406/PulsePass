package com.pulsepass.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class JdbcAccountDetails implements UserDetailsService {
    private final JdbcTemplate jdbc;
    public JdbcAccountDetails(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public UserDetails loadUserByUsername(String username) {
        var rows=jdbc.query("SELECT user_id,username,password_hash,role,enabled,auth_version FROM user_credentials WHERE username=?",(r,n)->new AccountPrincipal(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getBoolean(5),r.getLong(6)),username);
        if(rows.isEmpty())throw new UsernameNotFoundException("Invalid credentials");
        return rows.getFirst();
    }
    public boolean stillCurrent(AccountPrincipal principal) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM user_credentials WHERE user_id=? AND username=? AND enabled=1 AND role=? AND auth_version=?)",Boolean.class,principal.userId(),principal.getUsername(),principal.role(),principal.version()));
    }
}
