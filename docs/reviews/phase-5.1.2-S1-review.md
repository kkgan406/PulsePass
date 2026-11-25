# Phase 5.1.2-S1 — response compatibility diagnostics review

## Scope and result

S1-A local diagnostic work; no real DeepSeek request was authorized or made in this phase. The previous 5.1.2-S HTTP 200 / `INVALID_RESPONSE` remains F13 FAIL and its response body was not retained. **The cause of that historical failure is UNKNOWN**. No inference is made from the synthetic cases below about that response, its tool selection, usage or provider compliance. Phase 5.1.3 is not admitted.

Start: `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`. Existing user changes in `DeepSeekToolRoundRealIT.java`, `docs/28-function-calling.md` and untracked `phase-5.1.2-S-review.md` were retained. The ignored `.local/llm.env.ps1` exists and is untracked; it was not loaded or displayed. No Git staging, commit or push. S1 adds `ResponseDiagnostics`, changes the HTTP client only to emit a safe shape after its existing parse result completes, adds local tests, and adds this review. The original parse method, its acceptance/rejection conditions, limits, authorization and tool execution are unchanged. No raw response dump is created.

Official documents checked 2026-11-25: [Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/), [Tool Calls](https://api-docs.deepseek.com/guides/tool_calls/), [Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/). The documentation specifies nullable assistant content, function-call `id`, `type=function`, name and JSON-string arguments, and optional extensions such as `reasoning_content` and `server_tool_calls`; its tool example sends the assistant call followed by a matching tool message. It also documents non-thinking mode explicitly. The application intentionally requires one choice and at most one function call, rejects server-executed tools and limits ID/name/argument sizes. These are local safety policies, not claims that the provider forbids other valid forms. Empty string content in a tool-call response is accepted by the unchanged implementation and is covered by a synthetic test; documentation describes a nullable string without stating that it must be nonempty. Unknown optional root/message metadata is ignored unless it represents a server execution structure. Strict allowlists on fields inside a function call remain unchanged; potential compatibility of extra call-level metadata is not established without concrete provider evidence.

## Rejection matrix

All rows concern the current code, not the previous real response. `IR` means public `LlmStatus.INVALID_RESPONSE` / `INVALID_RESPONSE`; `UR` means `UNSUPPORTED_RESPONSE`. The classifier is advisory and does not authorize or execute tools. It performs a separate strict parse of the same size-bounded bytes; it never supplies data to the real parser.

| Location / condition | Existing outcome | Protocol check / local safety policy | Local test evidence |
|---|---|---|---|
| malformed or empty JSON / non-object root | IR | JSON structure | HTTP malformed/empty; diagnostic INVALID_JSON and ROOT_INVALID paths |
| duplicate JSON field | IR | local strict JSON safety | HTTP and diagnostic DUPLICATE_JSON_FIELD |
| trailing JSON token | IR | local strict JSON safety | HTTP and diagnostic TRAILING_JSON_DATA; malformed suffix is classified INVALID_JSON |
| non-null HTTP 200 error object | IR | upstream error, not a text result | HTTP and diagnostic UPSTREAM_ERROR_OBJECT |
| choices missing, non-array, empty, or not exactly one | IR | response structure; exactly-one is local policy | HTTP missing/empty; parser and diagnostic multiple choice |
| message missing/non-object, role not assistant, or legacy function_call | IR | role/structure and unsupported legacy operation | HTTP missing message; MESSAGE_INVALID classification exists; role and legacy variants not separately asserted |
| `tool_results`/`server_tool_calls` field exists | IR | rejects unsupported server execution; even null is currently rejected | HTTP and diagnostic UNSUPPORTED_SERVER_TOOL |
| tool_calls present outside TOOL_CALLING | UR / UNSUPPORTED_TOOL_CALL | local mode isolation | HTTP TEXT_ONLY and TOOL_RESULT |
| tool_calls present but finish reason not tool_calls | IR | consistency | HTTP and FINISH_REASON_MISMATCH |
| tool_calls not array or count not one | IR | structure; count limit is local policy | multiple call HTTP and TOOL_CALL_COUNT_INVALID; non-array classifier not separately asserted |
| call not object, type not function, or function not object | IR | structure and no server tool type | HTTP unknown type; classifiers for other cases not separately asserted |
| unknown fields inside call/function | IR | local strict field allowlist | classifier UNEXPECTED_CALL_FIELDS; no separate local test for each extra field |
| call id missing/not string/invalid chars or over 128 | IR | required ID and local length/character policy | HTTP missing ID; parser empty ID; classifier TOOL_CALL_ID_INVALID |
| function name missing/not string/invalid chars or over 128 | IR | structure and local length/character policy; allowed registry name checked later | sentinel HTTP; FUNCTION_NAME_INVALID classifier |
| arguments not string or UTF-8 bytes >8192 | IR | protocol type and local resource cap | HTTP and ARGUMENTS_TYPE_INVALID; over-limit classifier not separately asserted |
| tool content missing or non-null non-string | IR | message structure | CONTENT_TYPE_INVALID classifier; null, empty string and text accepted in tool mode are tested |
| text content non-string/blank | IR | local usable-text contract | HTTP missing content and blank rejection path; CONTENT_TYPE_INVALID/CONTENT_EMPTY classifier |
| model missing, non-string or blank | IR | response metadata contract | MODEL_INVALID classifier; no separate diagnostic test |
| missing/non-string finish for text | IR | required finish metadata | FINISH_REASON_INVALID classifier; no separate diagnostic test |
| text finish other than stop/length | UR / UNSUPPORTED_FINISH | local supported-result policy | HTTP and diagnostic test; unknown value maps to OTHER |
| invalid usage object or negative/non-integral/overflow token count | IR | typed usage contract | HTTP and USAGE_INVALID diagnostic test |
| arguments string invalid JSON, unknown fields/tool, invalid time window | service INVALID_RESPONSE / INVALID_CALL after adapter | registered tool validation and local whitelist | `ToolCallingContractsTest` and real executor tests; **not** classified by response-shape logger |

The classifier's duplicate distinction uses the Jackson duplicate-field exception category internally without logging exception messages; other malformed input is INVALID_JSON. A valid second JSON token is TRAILING_JSON_DATA. For malformed, duplicate, trailing, empty or non-object input, the emitted log contains only request ID, HTTP status, controlled provider, bounded byte length, fixed reason and fixed path; it does not claim unobserved structural fields are absent. The public client may return UNSUPPORTED_RESPONSE for mode/finish conditions; diagnostics never changes that status.

## Safe shape and local tests

For 2xx bodies only, the completed client response is accompanied by an `event=llm_response_shape` log using a record of bounded byte length; fixed provider; choices count bucket; message presence; content node type and length bucket; normalized finish enum; tool-call node type/count bucket; ID length bucket; known/unknown function category; argument node type/length bucket; usage and token node types; reasoning-content presence/null category; server-execution presence; fixed reason and fixed path enum. It does not include model name, tool ID, function text, content, reasoning text, arguments, error text, request, unknown field names, cookies, API key, headers, or third-party exception messages. Counts are `NONE/ONE/MULTIPLE/NOT_ARRAY`; unknown finish is OTHER and unknown name is UNKNOWN. No raw response is written to disk. The parser still enforces the response byte/time limit before diagnostics. Oversized/incomplete bodies and non-2xx statuses do not have a shape log. Shape extraction happens after the existing bounded worker completes; its CPU/logging time is outside `LlmResponse.elapsedMillis`, so it is not an end-to-end latency measurement. Runtime diagnostic exceptions are swallowed and cannot replace the already completed response; JSON parsing is repeated over the bounded bytes solely for classification.

`ResponseDiagnosticsTest` exercises normal text, one tool with null/empty content, optional metadata, unknown finish, multiple choice/call, wrong argument type, duplicate fields, trailing token, error object, bad usage and server tool structures. `LlmClientHttpIT` checks actual HTTP client status against duplicate/trailing/error/usage reasons, preserves text/tool mode behavior, and captures logs containing unique synthetic content, reasoning, unknown name, call ID and argument sentinels; none appears in the logs. This is a bounded sentinel test, not a proof about every third-party logger. The regular tool validation tests remain separate. There was no genuine local reproduction of the previous real response; no compatibility acceptance condition was changed.

Actual targeted command from `backend` using repository Temurin 21 and Maven Wrapper 3.9.16:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ResponseDiagnosticsTest,LlmClientHttpIT,LlmClientPropertiesTest,ToolCallingContractsTest'
```

Exit 0: 21 tests, 0 failures/errors/skips, `backend/target/phase512s1-targeted-verified.log`. An earlier targeted run also passed 20 tests (`phase512s1-targeted-first.log`), before an additional actual-client comparison test. The first full combination `phase512s1-combined.log` passed 167 tests but was started before the malformed-JSON log-minimization fix; it is an intermediate result. Totals are separate, not additive. No paid IT is in either selection.

## Full regression and admission

The original 29 classes plus `ResponseDiagnosticsTest` are run against the existing isolated `TEST_DB_*`, `BENCH_DB_*`, `PHASE5_RO_*` and `PHASE43_RABBIT_*` services with the same Maven settings. Real model tests are excluded. `backend/target/phase512s1-combined-final.log`: exit 0, BUILD SUCCESS, 167 tests, 0 failures, 0 errors, 0 skipped, completed 2026-11-25 18:41 +08:00. The 30-class selection is the 29 historical classes plus `ResponseDiagnosticsTest`.

Local diagnostic verdict: PASS within the documented local test scope. Actual compatibility cause: UNKNOWN. Historical F13 remains FAIL; S1-A does not prove a real model call or complete Function Calling. A new real diagnostic request, if desired, requires separate explicit authorization and must be first-response-only, with no ToolExecutor or second request. No such request was made in this phase. Independent review here means a documented source/test audit; no separate external security audit was performed. Authentication and external dependency waits still do not establish a strict end-to-end SLA.

## Final state

Final branch `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`. S1 changes the tracked client and HTTP test, and adds the untracked diagnostic class, diagnostic test and this review. The pre-existing tracked `DeepSeekToolRoundRealIT.java` and `docs/28-function-calling.md` modifications and untracked 5.1.2-S review remain intact. No staging, commit or push. `git diff --check` has no whitespace errors; Git reports CRLF normalization warnings. Diff stat excludes untracked files. A targeted secret-pattern scan found no matching literals, which is not a comprehensive secret audit.

The exact final selection is the 29-class list in `phase-5.1.2-review.md` plus `ResponseDiagnosticsTest`; the paid DeepSeek tests are excluded. Logs and Surefire reports are generated under `backend/target/`, which is ignored and may be overwritten. No real diagnostic output exists for the prior failed response.
