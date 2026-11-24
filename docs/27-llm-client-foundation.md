# Phase 5.1.1 — LLM client foundation

The internal `LlmClient` offers one non-streaming text completion; it is not an HTTP endpoint or an agent loop. The OpenAI-compatible adapter has no dependency on the existing Tool executor and never executes model output. Treat all generated text as untrusted. `tool_calls` and `function_call` responses are rejected.

## Configuration

Spring Boot binds `pulsepass.llm.*` (for example `PULSEPASS_LLM_ENABLED`, `PULSEPASS_LLM_BASE_URL`, `PULSEPASS_LLM_MODEL`, `PULSEPASS_LLM_API_KEY`). It defaults to disabled, with no credential requirement, network probe or external connection. Enabled configuration requires a model, key and valid base URL; credentials are deployment configuration only. Use HTTPS remotely; HTTP is limited to explicit numeric loopback `127.0.0.1` or `::1`. The base URL path must be empty, `/`, `/v1`, or `/v1/`; userinfo, query and fragment are prohibited. All forms resolve to `/v1/chat/completions`. Redirects and retries are disabled. No provider compatibility is assumed beyond the protocol tested locally.

Defaults: connect timeout 3s, request timeout 20s, output 512 tokens, request 32768 bytes, response 65536 bytes, two concurrent calls, 16 messages and 8192 characters per message. Configuration validates finite bounds. Requests contain an immutable message list and server-controlled system instruction; callers cannot provide system messages. Response usage is null when absent and `length` is INCOMPLETE. Non-success status bodies are never returned or logged. Configure secrets outside version control.

The adapter uses a long-lived HTTP client and separate bounded executors; saturation returns BUSY. Response bytes are bounded while receiving, including chunked bodies, and a deadline covers complete body reading. Cancellation and interruption release resources; the caller's interrupt flag is restored. Logs include local request ID, status, duration, safe error code and available usage, never prompt, response or credentials. Micrometer tags are limited to fixed provider and status values.

## Verification and limits

`LlmClientHttpIT` uses a random-port JDK HTTP server with synthetic messages and a fake key. It is a protocol stub, not an LLM. It exercises protocol, status handling, malformed and oversized bodies, delayed headers/body, resource recovery, redirect rejection and log sentinels. `LlmClientPropertiesTest` verifies configuration; `PulsePassApplicationTests` checks disabled application startup. See [the review](reviews/phase-5.1.1-review.md) for executed commands and results. At the Phase 5.1.1 review, no authorized real external model configuration had been provided, so external inference was not tested then. The later Phase 5.1.1-S smoke review records the subsequent authorized test. No business data was sent to an external model.

## DeepSeek mode

For an administrator-controlled DeepSeek deployment, set `pulsepass.llm.provider=deepseek` (environment variable `PULSEPASS_LLM_PROVIDER=deepseek`); the default `openai-compatible` leaves provider-specific fields out. DeepSeek mode adds `thinking: {type: disabled}` to the fixed, non-streaming chat completion request. The provider mode is deployment configuration, not part of user messages. `LlmResponse.httpStatus` is the upstream HTTP status when a complete HTTP response was received, otherwise null. HTTP 402 is an upstream error and never indicates inference success. See [the DeepSeek smoke review](reviews/phase-5.1.1-S-review.md) for actual results and limitations.

