package com.pulsepass.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import java.util.Map;

@Configuration
public class SecurityConfiguration {
    @Bean PasswordEncoder passwordEncoder(){return new DelegatingPasswordEncoder("bcrypt",Map.of("bcrypt",new BCryptPasswordEncoder()));}
    @Bean SecurityFilterChain security(HttpSecurity http,JdbcAccountDetails accounts) throws Exception {
        http.authorizeHttpRequests(a->a
            .requestMatchers(HttpMethod.GET,"/api/v1/auth/csrf","/actuator/health","/api/v1/activities","/api/v1/activities/*","/api/v1/activities/*/ticket-types","/api/v1/ticket-types/*").permitAll()
            .requestMatchers(HttpMethod.POST,"/api/v1/auth/login").permitAll()
            .requestMatchers(HttpMethod.POST,"/api/v1/activities","/api/v1/activities/*/ticket-types").hasRole("ADMIN")
            .requestMatchers(HttpMethod.POST,"/api/v1/purchases","/api/v1/orders/*/cancel").authenticated()
            .requestMatchers(HttpMethod.GET,"/api/v1/orders/*").authenticated()
            .anyRequest().denyAll())
          .formLogin(f->f.loginProcessingUrl("/api/v1/auth/login").successHandler((q,r,a)->r.setStatus(204)).failureHandler((q,r,e)->{r.setStatus(401);r.setContentType("application/json");r.getWriter().write("{\"error\":\"Invalid credentials\"}");}))
          .logout(l->l.logoutUrl("/api/v1/auth/logout").invalidateHttpSession(true).clearAuthentication(true).deleteCookies("JSESSIONID").logoutSuccessHandler((q,r,a)->r.setStatus(204)))
          .sessionManagement(s->s.sessionFixation(f->f.changeSessionId()))
          .exceptionHandling(e->e.authenticationEntryPoint((q,r,x)->{r.setStatus(401);r.setContentType("application/json");r.getWriter().write("{\"error\":\"Authentication required\"}");})
              .accessDeniedHandler((q,r,x)->{var a=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();int code=a==null || a instanceof org.springframework.security.authentication.AnonymousAuthenticationToken ? 401 : 403;r.setStatus(code);r.setContentType("application/json");r.getWriter().write(code==401?"{\"error\":\"Authentication required\"}":"{\"error\":\"Forbidden\"}");}))
          .csrf(Customizer.withDefaults())
          .addFilterAfter(new AccountFreshnessFilter(accounts),SecurityContextHolderFilter.class);
        return http.build();
    }
}
