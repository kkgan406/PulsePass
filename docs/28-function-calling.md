# Phase 5.1.2 — bounded single-round tool calling

The internal `SingleRoundToolCallingService` accepts a question in an existing Spring Security context. It checks a current enabled ADMIN before the first model call; the existing `ToolExecutor` captures and rechecks that identity at execution time; the service rechecks before sending evidence. No chat HTTP endpoint or new tool is exposed. The remaining race after an authorization check and the authentication-database availability limitation remain as in Phase 5.0-R3.

`ToolSchemaAdapter` projects the five `ToolRegistry` definitions and adds explanatory semantics without changing parameter schemas. The client defaults to TEXT_ONLY; TOOL_CALLING offers the five projected definitions with `tool_choice=auto`, and accepts one function call. TOOL_RESULT sends the assistant call and a matching `role=tool` result; no tools are offered. `TrustedToolContinuation` has package-private construction, so an ordinary external caller cannot inject a trusted tool message. Text mode and the second call reject tool calls. Parsing rejects duplicate/trailing JSON, multiple choices/calls, invalid call structures, unknown function types and unsupported tool-call structures. `ToolCallParser` checks the registry and delegates argument parsing to the registered implementation; the executor validates again and applies its two-stage authorization.

`ModelEvidenceSanitizer` constructs fixed aggregate/health/status fields and fixed semantics. It does not serialize `ToolResult`, exceptions, source names, arbitrary strings, or credentials. Diagnostic facts are recursively projected from a fixed set. The final model text is marked as an unverified explanation, and failed second calls retain sanitized evidence. Missing token usage is null per model call.

There is no model loop: at most two requests, one executor invocation, and no retries. With default 20s model timeout the nominal service budget is 46s; configured budget is twice the model request timeout plus 6s. Before tool submission the service checks remaining time against that tool's configured deadline and the second request allowance; before the second request it checks again. Authentication checks and other external dependency waits do not have a proven strict end-to-end SLA. Existing per-call HTTP and executor limits remain in force.

The real DeepSeek test `DeepSeekToolRoundRealIT` is disabled unless explicitly opted in. It requires separately authorized paid calls, an empty isolated 2040 time window, an actual current test ADMIN, and one synthetic order. A guard allows only the exact specified order-statistics call and verifies aggregate evidence before the second network request. It never runs during the normal regression. Actual evidence and remaining limitations are in [the review](reviews/phase-5.1.2-review.md).

Protocol references: [DeepSeek Tool Calls](https://api-docs.deepseek.com/guides/tool_calls/), [Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/), and [Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/).

## Phase 5.1.2-S real-provider result

The authorized DeepSeek experiment received HTTP 200 but the client returned INVALID_RESPONSE on the first request. No tool was executed and no second request was sent; the real Function Calling round is not verified. The response body was not retained, so the precise incompatibility is unknown. See [the 5.1.2-S review](reviews/phase-5.1.2-S-review.md).

## Phase 5.1.2-S3 real-provider result

The separately authorized S3 experiment completed a single real DeepSeek tool-calling round with one isolated synthetic order. Its first response contained call-level `index=0`; the bounded DeepSeek-specific compatibility rule accepted it, the existing ToolExecutor returned an aggregate matching isolated SQL, and the second model response correctly explained it. See [the S3 review](reviews/phase-5.1.2-S3-review.md) for actual usage, regression and limits. The unexpected field in the earlier S2 response was not retained and remains unknown.
