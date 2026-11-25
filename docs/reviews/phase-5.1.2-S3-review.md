# Phase 5.1.2-S3 — targeted DeepSeek compatibility review

## Result and scope

A real DeepSeek non-thinking Function Calling round completed with the registered order-statistics tool and synthetic isolated data. First request: HTTP 200, one valid `get_order_statistics` call with `index=0`; the existing ToolExecutor executed once, and independent isolated SQL and the sanitized result agreed. Second request: HTTP 200, complete `stop` text correctly described one CONFIRMED and zero CANCELLED current-status orders in the specified creation window, including the cancellation-event caveat. The test exited 0 and fixture cleanup assertions passed. The actual response observed in **this** round had index zero; the prior S2 response was not retained and its specific unexpected field remains **UNKNOWN**. The fixed parser rejects all unapproved extra fields and invalid index values.

F13 verdict and Phase 5.1.3 admission are conditional on the final full regression below. This is one bounded real round, not evidence of production reliability or model-selection accuracy.

## Baseline and authorization

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`, with pre-existing tracked S/S1 changes in `OpenAiCompatibleLlmClient.java`, `DeepSeekToolRoundRealIT.java`, `LlmClientHttpIT.java`, `docs/28-function-calling.md`; untracked S1 diagnostics/tests and S/S1/S2 reviews. They were preserved. The ignored `.local/llm.env.ps1` existed, `git check-ignore` returned its path, and `git ls-files -- .local/llm.env.ps1` was empty. Its contents/key were never printed.

The user authorized at most three real DeepSeek calls this round with a fixed synthetic question, five existing schemas, and only independently verified sanitized synthetic order aggregates. One test made **two** calls; no third call or automatic application retry. Before call 1 the test recorded budget 3; before call 2 it recorded 2; one remains unused. The same PowerShell process dot-sourced the ignored file, injected the existing isolated DB/read-only credentials and removed the API-key environment variable in `finally`.

## Protocol basis and implementation

On 2026-11-25, [DeepSeek Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/) described non-streaming tool call `id`, `type`, `function` and streaming index; [DeepSeek Tool Calls](https://api-docs.deepseek.com/guides/tool_calls/) and [Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/) describe the flow. The thinking-mode documentation's example shows a tool-call representation containing `index=0`. The separately supplied sample URL returned 404 when opened, although the search index also showed the same example. [Spring AI's DeepSeek ToolCall](https://github.com/spring-projects/spring-ai/blob/main/models/spring-ai-deepseek/src/main/java/org/springframework/ai/deepseek/api/DeepSeekApi.java) declares nullable Integer index. These sources support the bounded compatibility choice; they do **not** identify S2's unretained field. No Spring AI dependency was introduced.

`ToolCallFields` retains field allowlists and accepts an optional integral zero `index` only on the DeepSeek call object with one tool call. Missing index remains accepted; null, string, float, negative/nonzero, object, function-level index, unknown fields and generic-provider index remain rejected. Index is not forwarded as an argument, identity, permission or query component. Function remains restricted to `name`/`arguments`; strict JSON, duplicate/trailing detection, size/time limits, single choice/call, registry validation, two-stage ADMIN authorization and evidence filtering remain. `ResponseDiagnostics` now includes fixed index presence/type/category, call/function extra-field location and count bucket. No unknown field names or values enter ordinary application logs.

A separate `TestFieldNameProbe` can return at most eight additional call/function property **names**, each restricted to 64-character ASCII identifiers; illegal or sensitivity-marked names are replaced with `REDACTED`; output is JSON-escaped, values are never included. It requires an explicit `pulsepass.deepseek.test-fields=true` JVM flag, a test-provided sink, DeepSeek provider, one exact fixed synthetic prompt and either the official DeepSeek target or loopback test server; the normal Spring bean supplies no sink. The callback is diagnostic only and never feeds parsing/execution. As with any allowed-name reporting, a syntactically valid unknown property name could itself carry information not caught by the heuristic; keep this opt-in confined to the synthetic experiment. In the successful real run no unknown fields were detected and no name list was emitted.

## Local test evidence

Before changing the parser, the synthetic zero-index local HTTP test failed as expected: `backend/target/phase512s3-index-red.log`, exit 1, expected OK but got INVALID_RESPONSE. This is a synthetic protocol example, **not** a reproduction of S2's unretained response. After the minimal change, `ResponseDiagnosticsTest,LlmClientHttpIT,LlmClientPropertiesTest,ToolCallingContractsTest,SingleRoundToolCallingIT` passed **26 tests**, 0 failures/errors/skips, exit 0 (`backend/target/phase512s3-targeted-final.log`). Coverage includes absent index, zero, string/null/object/negative/nonzero/float, generic provider, function extra index, unknown execution field, multiple calls, invalid argument type, text-mode refusal, location/bucket diagnostics, default-off flag and sentinel redaction. Existing `ToolCallingContractsTest` and actual service integration enforce strict argument parsing/whitelist and real admin checks.

The real test below executed after the core DeepSeek zero-index compatibility and test sink were added, but before the final narrowing that requires the exact prompt and official/loopback target for the optional name sink. That narrowing does not change the production parser or the actual successful wire exchange; the final targeted and complete regression cover the final source. No paid retest was performed after this test-only diagnostic hardening.

## Actual real round

Endpoint `https://api.deepseek.com/v1/chat/completions`, provider `deepseek`, model `deepseek-flash`, non-streaming, `thinking.type=disabled`. An isolated test ADMIN was loaded from the isolated DB. Before fixture creation, independent SQL asserted the UTC `[2040-01-01T12:00:00Z, 2040-01-01T13:00:00Z)` window empty; after inserting one synthetic CONFIRMED order, independent SQL asserted total=1 and CONFIRMED=1. The guard rechecked total=1 and the specific synthetic CONFIRMED fixture before the second external request; its sanitized aggregate required CONFIRMED=1 and CANCELLED=0. No names, order IDs, database connection details or real business data were sent.

| Real request | HTTP / LlmStatus | Response model / finish | Tokens input / output / total | Client elapsed |
|---|---|---|---|---|
| 1 | 200 / OK | deepseek-flash / tool_calls | 614 / 88 / 702 | 11941 ms |
| 2 | 200 / OK | deepseek-flash / stop | 248 / 173 / 421 | 1383 ms |

First response safe shape: `choices=ONE`, `toolCallsCount=ONE`, `indexPresent=true`, `indexNodeType=NUMBER`, `indexCategory=ZERO`, `extraLocation=NONE`, `reason=NONE`. Local request ID `c5bc7647-44d6-4601-88f4-e6d874c2128d`; actual model tool-call ID `call_00_83mPYfa0mdCEQHmIw0sK9277`; tool `get_order_statistics`, exact expected from/to validated. Existing executor returned `ToolStatus.OK`, execution ID `c6b993fc-1454-481d-bfe4-37615baf352a`, elapsed **48 ms**. Service recorded two model calls, one executor call and **13427 ms** total. The sanitized evidence contained status OK, counts CONFIRMED=1/CANCELLED=0, the two UTC bounds and the current-status/not-cancellation-events scope. Continuation is produced by the existing service with the matching model call ID; local HTTP protocol tests independently check message ordering and ID matching. The real API did not return a separate independent echo of that ID.

The actual second model text reports one order created in the one-hour window, currently confirmed, none currently cancelled; it correctly states these are current statuses of orders created in the window, not cancellation events in the window. This was manually compared with the SQL and sanitized aggregate; it is not a general automated factuality evaluation. Test `finally` independently asserted the synthetic window empty and fixture user/activity removed; log `REAL_FIXTURE_CLEANUP window_empty=true fixture_deleted=true`.

Actual paid command after dot-sourcing the ignored credentials and setting isolated DB/read-only variables in the same PowerShell process:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=DeepSeekToolRoundRealIT' '-Dpulsepass.deepseek.tool.smoke=true' '-Dpulsepass.deepseek.test-fields=true'
```

Exit 0, one real IT passed; raw sanitized evidence log `backend/target/phase512s3-real.log`, budget log `backend/target/phase512s3-budget.log`, Surefire reports in `backend/target/surefire-reports/` (may be overwritten). The actual final synthetic text is in the log; no raw response JSON, original arguments, unknown field values, credentials or authentication header were intentionally logged. The key environment variable was removed in `finally`.

## Full regression and admission

First full 30-class run `backend/target/phase512s3-regression.log` passed 170 tests, but was started before tightening the optional test-name hook and is intermediate. After that hardening, final targeted 26 tests passed. The same 30-class S1 selection, excluding paid IT, was rerun with isolated test/benchmark DB, read-only and RabbitMQ variables using the same Maven settings: `backend/target/phase512s3-regression-final.log`: exit 0, BUILD SUCCESS, 170 tests, 0 failures, 0 errors, 0 skipped, completed 2026-11-25 19:15 +08:00.

**F13 PASS** within this single authorized synthetic real-model round. With the final 30-class core regression passing, Phase 5.1.3 may proceed within its separately authorized scope. No production deployment, autonomous actions or general multi-round safety is implied.

The historical S/S1/S2 reviews retain their FAIL/UNKNOWN statements. The S2 extra field was not logged; current index observation does not establish that historical root cause. Authorization freshness still has a post-check race, dependency waits do not establish strict end-to-end SLA, and this one real request pair is not a production load or comprehensive security audit. This review is a documented source/test audit, not a separate external security audit.

## Final Git state

Final branch `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`; existing S/S1/S2 changes retained, additional S3 client/diagnostic and test changes plus this untracked review. Nothing was staged, committed or pushed. `git diff --check` reports no whitespace errors, with CRLF normalization warnings; tracked diff stat excludes untracked files.

Full regression command from `backend` after injecting existing ignored isolated environment credentials:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

The separately selected paid IT was not included in this regular selection. `phase512s3-targeted-final.log` holds the final targeted five-class run. The initial red test failure and its actual fix are retained; no real-test failure or retry occurred in S3.
