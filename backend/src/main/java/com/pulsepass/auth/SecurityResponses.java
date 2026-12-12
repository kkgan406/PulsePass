package com.pulsepass.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class SecurityResponses {
  private final ObjectMapper json;

  public SecurityResponses(ObjectMapper json) {
    this.json = json;
  }

  void currentUser(HttpServletResponse response, Authentication authentication) throws IOException {
    write(response, 200, CurrentUser.from((AccountPrincipal) authentication.getPrincipal()));
  }

  void loggedOut(HttpServletResponse response) throws IOException {
    write(response, 200, Map.of("status", "LOGGED_OUT"));
  }

  void error(HttpServletResponse response, int status, String code, String message)
      throws IOException {
    String requestId = UUID.randomUUID().toString();
    response.setHeader("X-Request-Id", requestId);
    write(response, status, new ErrorBody(code, message, requestId));
  }

  private void write(HttpServletResponse response, int status, Object body) throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    json.writeValue(response.getOutputStream(), body);
  }

  private record ErrorBody(String code, String message, String requestId) {}
}
