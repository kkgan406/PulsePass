package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AgentChatController {
  private static final Logger LOG = LoggerFactory.getLogger(AgentChatController.class);
  private static final String REQUEST_ID = AgentChatController.class.getName() + ".requestId";
  private final AgentChat chat;
  private final ObjectReader reader =
      new ObjectMapper(
              JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
          .reader()
          .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public AgentChatController(AgentChat chat) {
    this.chat = chat;
  }

  @PostMapping("/api/admin/agent/chat")
  public ResponseEntity<TrustedAnswerAssembler.Answer> chat(HttpServletRequest request) {
    String requestId = requestId(request);
    String question = question(request);
    var answer = chat.ask(question);
    LOG.info(
        "event=agent_completed requestId={} executionId={} status={} modelMode={} answerMode={} evidenceCount={}",
        requestId,
        answer.executionId(),
        answer.status(),
        answer.modelMode(),
        answer.answerMode(),
        answer.evidence().size());
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header("X-Request-Id", requestId)
        .body(answer);
  }

  private String question(HttpServletRequest request) {
    try {
      if (request.getContentType() == null
          || !MediaType.APPLICATION_JSON.equalsTypeAndSubtype(
              MediaType.parseMediaType(request.getContentType())))
        throw new AgentRequestException(415, "UNSUPPORTED_MEDIA_TYPE");
    } catch (org.springframework.http.InvalidMediaTypeException invalid) {
      throw new AgentRequestException(415, "UNSUPPORTED_MEDIA_TYPE");
    }
    if (request.getQueryString() != null)
      throw new AgentRequestException(400, "INVALID_AGENT_QUESTION");
    if (request.getContentLengthLong() > 8192)
      throw new AgentRequestException(413, "AGENT_REQUEST_TOO_LARGE");
    try {
      byte[] bytes = request.getInputStream().readNBytes(8193);
      if (bytes.length > 8192) throw new AgentRequestException(413, "AGENT_REQUEST_TOO_LARGE");
      JsonNode data = reader.readTree(bytes);
      if (data == null
          || !data.isObject()
          || data.size() != 1
          || !data.path("question").isTextual())
        throw new AgentRequestException(400, "INVALID_AGENT_QUESTION");
      String question = data.path("question").textValue();
      if (question.isBlank() || question.length() > 2000)
        throw new AgentRequestException(400, "INVALID_AGENT_QUESTION");
      return question;
    } catch (IOException invalid) {
      throw new AgentRequestException(400, "INVALID_AGENT_QUESTION");
    }
  }

  static String requestId(HttpServletRequest request) {
    if (request.getAttribute(REQUEST_ID) instanceof String id) return id;
    String id = UUID.randomUUID().toString();
    request.setAttribute(REQUEST_ID, id);
    return id;
  }
}
