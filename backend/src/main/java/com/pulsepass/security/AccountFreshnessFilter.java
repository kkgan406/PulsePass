package com.pulsepass.security;

import java.io.IOException;
import com.pulsepass.observability.OperationalMetrics;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Checks revocation and role changes before using a session's cached authorities. */
final class AccountFreshnessFilter extends OncePerRequestFilter {
    private final JdbcAccountDetails accounts;
    private final OperationalMetrics metrics;
    AccountFreshnessFilter(JdbcAccountDetails accounts,OperationalMetrics metrics){this.accounts=accounts;this.metrics=metrics;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth!=null && auth.isAuthenticated() && auth.getPrincipal() instanceof AccountPrincipal principal) {
            boolean current;
            try {current=accounts.stillCurrent(principal);} catch(DataAccessException e){response.sendError(503);return;}
            if(!current) {
                metrics.security(OperationalMetrics.Security.AUTHENTICATION_REJECTED);SecurityContextHolder.clearContext();var session=request.getSession(false);if(session!=null)session.invalidate();
                response.setStatus(401);response.setContentType("application/json");response.getWriter().write("{\"error\":\"Authentication required\"}");return;
            }
        }
        chain.doFilter(request,response);
    }
}
