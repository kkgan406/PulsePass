package com.pulsepass.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class DeepSeekModelAdapter implements ModelAdapter, AutoCloseable {
  private static final int MAX_BYTES = 1_048_576;
  private final URI endpoint;
  private final String key;
  private final String model;
  private final ToolCatalog catalog;
  private final ObjectMapper json;
  private final ObjectReader responseReader =
      new ObjectMapper(
              JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
          .reader()
          .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private final HttpClient client;

  public DeepSeekModelAdapter(String key, String model, ToolCatalog catalog, ObjectMapper json) {
    this(URI.create("https://api.deepseek.com/chat/completions"), key, model, catalog, json);
  }

  DeepSeekModelAdapter(
      URI endpoint, String key, String model, ToolCatalog catalog, ObjectMapper json) {
    if (key == null
        || !key.matches("[!-~]{1,4096}")
        || model == null
        || !model.matches("[A-Za-z0-9._:-]{1,128}"))
      throw new ModelCallException("MODEL_CONFIGURATION_ERROR");
    this.endpoint = endpoint;
    this.key = key;
    this.model = model;
    this.catalog = catalog;
    this.json = json;
    this.client =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  @Override
  public void close() {
    client.shutdownNow();
  }

  @Override
  public Mode mode() {
    return Mode.REAL;
  }

  @Override
  public Turn complete(List<Message> messages, Duration budget) {
    if (Thread.currentThread().isInterrupted()) throw new ModelCallException("MODEL_INTERRUPTED");
    if (budget == null || budget.isNegative() || budget.isZero())
      throw new ModelCallException("MODEL_TIMEOUT");
    long nanos =
        budget.compareTo(Duration.ofSeconds(60)) > 0
            ? TimeUnit.SECONDS.toNanos(60)
            : budget.toNanos();
    long started = System.nanoTime();
    byte[] body = encode(messages);
    long remaining = nanos - (System.nanoTime() - started);
    if (remaining <= 0) throw new ModelCallException("MODEL_TIMEOUT");
    var request =
        HttpRequest.newBuilder(endpoint)
            .timeout(Duration.ofNanos(remaining))
            .header("Authorization", "Bearer " + key)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();
    var pending = client.sendAsync(request, info -> new LimitedBody());
    try {
      remaining = nanos - (System.nanoTime() - started);
      if (remaining <= 0) throw new TimeoutException();
      var response = pending.get(remaining, TimeUnit.NANOSECONDS);
      if (response.statusCode() != 200) throw new ModelCallException("MODEL_UNAVAILABLE");
      return decode(response.body());
    } catch (TimeoutException timeout) {
      throw new ModelCallException("MODEL_TIMEOUT");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ModelCallException("MODEL_INTERRUPTED");
    } catch (ExecutionException failure) {
      Throwable cause = failure.getCause();
      while (cause.getCause() != null && !(cause instanceof ModelCallException))
        cause = cause.getCause();
      if (cause instanceof ModelCallException safe) throw safe;
      throw new ModelCallException(
          cause instanceof java.net.http.HttpTimeoutException
              ? "MODEL_TIMEOUT"
              : "MODEL_UNAVAILABLE");
    } finally {
      if (!pending.isDone()) pending.cancel(true);
    }
  }

  private byte[] encode(List<Message> messages) {
    if (messages == null || messages.isEmpty() || messages.size() > 64)
      throw new ModelCallException("MODEL_INVALID_REQUEST");
    var request =
        json.createObjectNode().put("model", model).put("stream", false).put("tool_choice", "auto");
    var history = request.putArray("messages");
    for (var message : messages) {
      if (message == null
          || !List.of("system", "user", "assistant", "tool").contains(message.role()))
        throw new ModelCallException("MODEL_INVALID_REQUEST");
      var item = history.addObject().put("role", message.role()).put("content", message.content());
      if (message.toolCallId() != null) item.put("tool_call_id", message.toolCallId());
      if (!message.toolCalls().isEmpty()) {
        var calls = item.putArray("tool_calls");
        for (var call : message.toolCalls()) {
          var encoded = calls.addObject().put("id", call.id()).put("type", "function");
          encoded.putObject("function").put("name", call.name()).put("arguments", call.arguments());
        }
      }
    }
    var tools = request.putArray("tools");
    for (var definition : catalog.definitions()) {
      var function = tools.addObject().put("type", "function").putObject("function");
      function
          .put("name", definition.name())
          .put("description", definition.description())
          .set("parameters", definition.parameters());
    }
    try {
      byte[] bytes = json.writeValueAsBytes(request);
      if (bytes.length > MAX_BYTES) throw new ModelCallException("MODEL_INVALID_REQUEST");
      return bytes;
    } catch (IOException invalid) {
      throw new ModelCallException("MODEL_INVALID_REQUEST");
    }
  }

  private Turn decode(byte[] body) {
    try {
      JsonNode root = responseReader.readTree(body);
      var choices = root.path("choices");
      if (!choices.isArray() || choices.size() != 1) throw invalidResponse();
      var choice = choices.get(0);
      String finish = choice.path("finish_reason").asText();
      if (List.of("length", "content_filter").contains(finish))
        throw new ModelCallException("MODEL_INCOMPLETE");
      var message = choice.path("message");
      if (!"assistant".equals(message.path("role").asText())) throw invalidResponse();
      var content = message.path("content");
      if (!content.isMissingNode() && !content.isNull() && !content.isTextual())
        throw invalidResponse();
      String text = content.isTextual() ? content.textValue() : null;
      var calls = message.path("tool_calls");
      if (!calls.isMissingNode() && !calls.isArray()) throw invalidResponse();
      if ("stop".equals(finish)) {
        if (text == null || text.isBlank() || calls.size() != 0) throw invalidResponse();
        return new Turn(text, List.of());
      }
      if (!"tool_calls".equals(finish) || !calls.isArray() || calls.isEmpty() || calls.size() > 10)
        throw invalidResponse();
      var parsed = new ArrayList<ToolCall>();
      var ids = new HashSet<String>();
      for (var call : calls) {
        String id = string(call, "id", 128);
        String name = string(call.path("function"), "name", 128);
        String arguments = string(call.path("function"), "arguments", 4096);
        if (!"function".equals(call.path("type").asText())
            || !id.matches("[A-Za-z0-9_-]+")
            || !ids.add(id)) throw invalidResponse();
        parsed.add(new ToolCall(id, name, arguments));
      }
      return new Turn(text, parsed);
    } catch (IOException | NullPointerException malformed) {
      throw invalidResponse();
    }
  }

  private String string(JsonNode object, String field, int maximum) {
    var value = object.path(field);
    if (!value.isTextual() || value.textValue().isEmpty() || value.textValue().length() > maximum)
      throw invalidResponse();
    return value.textValue();
  }

  private ModelCallException invalidResponse() {
    return new ModelCallException("MODEL_INVALID_RESPONSE");
  }

  private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
    private final HttpResponse.BodySubscriber<byte[]> delegate =
        HttpResponse.BodySubscribers.ofByteArray();
    private Flow.Subscription subscription;
    private long received;

    @Override
    public CompletionStage<byte[]> getBody() {
      return delegate.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription upstream) {
      subscription = upstream;
      delegate.onSubscribe(upstream);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
      for (var buffer : buffers) received += buffer.remaining();
      if (received > MAX_BYTES) {
        subscription.cancel();
        delegate.onError(new ModelCallException("MODEL_RESPONSE_TOO_LARGE"));
      } else delegate.onNext(buffers);
    }

    @Override
    public void onError(Throwable error) {
      delegate.onError(error);
    }

    @Override
    public void onComplete() {
      delegate.onComplete();
    }
  }
}
