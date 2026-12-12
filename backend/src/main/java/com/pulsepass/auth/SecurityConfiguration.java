package com.pulsepass.auth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfException;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfiguration {
  @Bean
  SecurityFilterChain security(HttpSecurity http, SecurityResponses responses) throws Exception {
    return http.authorizeHttpRequests(
            rules ->
                rules
                    .requestMatchers("/api/auth/csrf", "/api/auth/login")
                    .permitAll()
                    .requestMatchers("/actuator/**")
                    .denyAll()
                    .requestMatchers("/api/admin", "/api/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/orders", "/api/orders/**")
                    .hasRole("USER")
                    .requestMatchers(HttpMethod.GET, "/api/events", "/api/events/**")
                    .permitAll()
                    .requestMatchers("/api/**")
                    .authenticated()
                    .anyRequest()
                    .permitAll())
        .requestCache(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(
            logout ->
                logout
                    .logoutUrl("/api/auth/logout")
                    .invalidateHttpSession(true)
                    .clearAuthentication(true)
                    .deleteCookies("SESSION")
                    .logoutSuccessHandler(
                        (request, response, authentication) -> {
                          if (authentication == null) {
                            responses.error(response, 401, "UNAUTHENTICATED", "请先登录");
                          } else {
                            responses.loggedOut(response);
                          }
                        }))
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(
                        (request, response, failure) ->
                            responses.error(response, 401, "UNAUTHENTICATED", "请先登录"))
                    .accessDeniedHandler(
                        (request, response, failure) -> {
                          var authentication =
                              SecurityContextHolder.getContext().getAuthentication();
                          boolean anonymous =
                              authentication == null
                                  || authentication instanceof AnonymousAuthenticationToken;
                          if (anonymous
                              && request.getServletPath().startsWith("/api/")
                              && !request.getServletPath().equals("/api/auth/login")
                              && !request.getServletPath().equals("/api/auth/csrf")) {
                            responses.error(response, 401, "UNAUTHENTICATED", "请先登录");
                            return;
                          }
                          responses.error(
                              response,
                              403,
                              failure instanceof CsrfException ? "CSRF_INVALID" : "FORBIDDEN",
                              "请求无权限或安全校验失败");
                        }))
        .formLogin(
            login ->
                login
                    .loginPage("/api/auth/login")
                    .loginProcessingUrl("/api/auth/login")
                    .successHandler(
                        (request, response, authentication) ->
                            responses.currentUser(response, authentication))
                    .failureHandler(
                        (request, response, failure) -> {
                          if (failure instanceof AuthenticationServiceException) {
                            responses.error(response, 503, "AUTH_UNAVAILABLE", "认证服务暂不可用");
                          } else {
                            responses.error(response, 401, "INVALID_CREDENTIALS", "账号或密码错误");
                          }
                        }))
        .build();
  }
}
