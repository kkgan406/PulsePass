package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.pulsepass.security.JdbcAccountDetails;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class AgentToolController {
    private final int requestLimit, responseLimit;
    private final ToolRegistry registry;
    private final ToolExecutor executor;
    private final JdbcAccountDetails accounts;
    private final ObjectMapper mapper;
    public AgentToolController(ToolRegistry registry, ToolExecutor executor, JdbcAccountDetails accounts, ObjectMapper mapper, AgentToolProperties properties) {
        this.registry = registry; this.executor = executor; this.accounts = accounts;
        this.requestLimit = properties.maxRequestBytes(); this.responseLimit = properties.maxResponseBytes();
        this.mapper = mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
    @GetMapping(value = "/api/v1/admin/agent/tools", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> list() throws IOException {
        if (!AgentToolConfiguration.authorized(accounts)) return response(403, Map.of("errorCode", "FORBIDDEN"));
        return response(200, registry.definitions());
    }
    @PostMapping(value = "/api/v1/admin/agent/tools/execute", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> execute(HttpServletRequest request) throws IOException {
        if (!AgentToolConfiguration.authorized(accounts)) return response(403, Map.of("errorCode", "FORBIDDEN"));
        byte[] body = request.getInputStream().readNBytes(requestLimit + 1);
        if (body.length > requestLimit) return response(413, Map.of("errorCode", "REQUEST_TOO_LARGE"));
        try {
            JsonNode root = mapper.readTree(body);
            ToolArgumentValidator.objectWithFields(root, Set.of("tool", "arguments"));
            if (!root.has("tool") || !root.get("tool").isTextual() || !root.has("arguments")) throw new IllegalArgumentException();
            ToolResult result = executor.execute(root.get("tool").textValue(), root.get("arguments"), MDC.get("correlation_id"));
            int status = switch (result.status()) {
                case FORBIDDEN -> 403; case NOT_FOUND -> 404; case INVALID_ARGUMENT -> 400;
                case BUSY -> 429; case TIMEOUT -> 504; case ERROR -> 500; default -> 200;
            };
            return response(status, result);
        } catch (IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
            return response(400, Map.of("errorCode", "INVALID_ARGUMENT"));
        }
    }
    private ResponseEntity<byte[]> response(int status, Object value) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(value);
        if (bytes.length > responseLimit) { status = 500; bytes = mapper.writeValueAsBytes(Map.of("errorCode", "RESPONSE_TOO_LARGE")); }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(bytes);
    }
}
