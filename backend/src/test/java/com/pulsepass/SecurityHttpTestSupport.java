package com.pulsepass;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

abstract class SecurityHttpTestSupport extends MySqlIntegrationTest {
  @LocalServerPort protected int port;
  @Autowired protected ObjectMapper json;

  protected Browser browser() {
    return new Browser(port);
  }

  protected JsonNode body(HttpResponse<String> response) throws Exception {
    return json.readTree(response.body());
  }

  protected final class Browser {
    final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    final HttpClient client =
        HttpClient.newBuilder()
            .cookieHandler(cookies)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final int serverPort;

    Browser(int serverPort) {
      this.serverPort = serverPort;
    }

    HttpResponse<String> get(String path) throws Exception {
      return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> form(String path, Map<String, String> fields, boolean withCsrf)
        throws Exception {
      if (withCsrf) {
        var csrf = get("/api/auth/csrf");
        if (csrf.statusCode() != 200) {
          throw new AssertionError("CSRF bootstrap expected 200, got " + csrf.statusCode());
        }
        var token = body(csrf);
        return form(
            path, fields, Map.of(token.path("headerName").asText(), token.path("token").asText()));
      }
      return form(path, fields, Map.of());
    }

    HttpResponse<String> form(String path, Map<String, String> fields, Map<String, String> headers)
        throws Exception {
      var request = request(path).header("Content-Type", "application/x-www-form-urlencoded");
      headers.forEach(request::header);
      var encoded =
          fields.entrySet().stream()
              .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
              .collect(Collectors.joining("&"));
      return client.send(
          request.POST(HttpRequest.BodyPublishers.ofString(encoded)).build(),
          HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
      return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
          .timeout(Duration.ofSeconds(15))
          .header("Accept", "application/json");
    }

    HttpResponse<String> sendJson(String method, String path, Object payload, boolean withCsrf)
        throws Exception {
      return sendJson(method, path, payload, withCsrf, Map.of());
    }

    HttpResponse<String> sendJson(
        String method, String path, Object payload, boolean withCsrf, Map<String, String> headers)
        throws Exception {
      var request = request(path).header("Content-Type", "application/json");
      headers.forEach(request::header);
      if (withCsrf) {
        var response = get("/api/auth/csrf");
        if (response.statusCode() != 200) throw new AssertionError("CSRF bootstrap failed");
        var token = body(response);
        request.header(token.path("headerName").asText(), token.path("token").asText());
      }
      return client.send(
          request
              .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
              .build(),
          HttpResponse.BodyHandlers.ofString());
    }

    private String encode(String value) {
      return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
  }
}
