package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;

/** Test-only access to the fixed-provider adapter's local protocol fixture constructor. */
public final class LocalModelTransport {
  private LocalModelTransport() {}

  public static DeepSeekModelAdapter create(URI endpoint, ObjectMapper json) {
    return new DeepSeekModelAdapter(
        endpoint, "synthetic-protocol-key", "deepseek-chat", new ToolCatalog(), json);
  }
}
