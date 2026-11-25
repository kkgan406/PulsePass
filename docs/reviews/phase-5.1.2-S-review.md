# Phase 5.1.2-S — DeepSeek Function Calling verification

## Verdict: F13 FAIL

A real authorized request was executed and received HTTP 200, but the production client returned `INVALID_RESPONSE`; no tool was executed and no second request was sent. The real Function Calling round is therefore not complete and Phase 5.1.3 is not admitted. This result does not establish whether DeepSeek chose the expected tool or whether the response was valid under the provider's protocol: the original body was not retained, and the parser collapses its structural failures into one safe error code. A provider incompatibility is possible but its cause is **unknown**. We did not loosen parsing or guess a fix.

## Baseline, environment and authorization

Start on branch `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`, clean worktree, no configured remote. This differs from the historical `f725843`: the preceding 5.1.2 candidate had already been committed. `.local/llm.env.ps1` existed, was reported by `git check-ignore`, and `git ls-files -- .local/llm.env.ps1` returned no paths. Its contents were never printed. The user explicitly authorized at most two requests to DeepSeek with a fixed synthetic question, five registered read-only schemas, and only allowed synthetic aggregate evidence. The script was dot-sourced in the same PowerShell process as Maven; the API key environment variable was removed in `finally`.

Runtime: repository-local Temurin 21.0.13.1, Maven Wrapper distribution 3.9.16, Spring Boot 3.5.7, Docker 29.9.2, Compose 5.6.1; isolated MySQL `127.0.0.1:3308/pulsepass_test`, isolated read-only credentials and existing RabbitMQ. Both containers were healthy before the experiment. The real test hard-codes `https://api.deepseek.com`, `deepseek-flash`, `/v1/chat/completions`, `thinking.type=disabled`, non-streaming; it calls the existing production HTTP client and single-round service. Opt-in property: `pulsepass.deepseek.tool.smoke=true`.

The only source edit is in `DeepSeekToolRoundRealIT`: safe evidence logging for a validated call ID/tool/window, execution ID, sanitized evidence and fixture cleanup verification. No production code, security policy, tool, transaction or runtime configuration was changed. The ordinary tests explicitly selected this paid test without the opt-in and it was skipped, with no external request.

## Actual experiment

The test checked the isolated UTC `[2040-01-01T12:00:00Z, 2040-01-01T13:00:00Z)` window was empty, created one synthetic CONFIRMED order and a real test administrator, and independently asserted both the window total and CONFIRMED count were one. These assertions completed before the request. The prompt was the fixed instruction to inspect this window using `get_order_statistics`; it contained no real business data. Five registry-derived tool schemas accompanied the first request.

| Field | First real request | Second request |
|---|---|---|
| HTTP status | 200 | NOT RUN |
| LlmStatus | INVALID_RESPONSE | NOT RUN |
| Response model | unavailable after parser rejection | NOT RUN |
| Finish reason | unavailable after parser rejection | NOT RUN |
| Prompt / completion / total tokens | unavailable after parser rejection; not proof provider omitted usage | NOT RUN |
| Client elapsed | 751 ms | NOT RUN |
| Safe error | INVALID_RESPONSE | NOT RUN |

Service result: `MODEL_ERROR`, 1 client invocation, 0 ToolExecutor invocations, 770 ms total. Model tool name, tool call ID, arguments, execution ID and ToolStatus are unavailable because parsing failed; no claim is made about model selection. No tool-result evidence, order aggregate, account identifier or order row was sent to DeepSeek. The test's `finally` cleanup completed: independent SQL asserted the synthetic window empty and fixture user/activity removed (`REAL_FIXTURE_CLEANUP window_empty=true fixture_deleted=true`). The first external request used one of the two authorized requests. No automatic or manual second request was attempted after failure.

Real test command, after safely dot-sourcing the ignored credentials and setting the isolated test DB/read-only environment in the same PowerShell process:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=DeepSeekToolRoundRealIT' '-Dpulsepass.deepseek.tool.smoke=true'
```

Actual exit 1, one test failed (`expected OK but was MODEL_ERROR`); sanitized log `backend/target/phase512s-real.log` and Surefire report `backend/target/surefire-reports/TEST-com.pulsepass.agent.calling.DeepSeekToolRoundRealIT.xml` (reports may be overwritten). No raw upstream body, authorization header or key was logged. Because the first response bytes were not retained, additional field-level diagnosis cannot be performed from this evidence. The official [Chat Completions specification](https://api-docs.deepseek.com/api/create-chat-completion/) and [Tool Calls guide](https://api-docs.deepseek.com/guides/tool_calls/) were inspected; their documented examples alone do not identify which real response field caused the rejection.

## Local validation and regression

Local command (same Maven settings, with isolated test credentials injected):

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=DeepSeekToolRoundRealIT,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest'
```

Exit 0, 19 selected tests, 0 failures/errors, 1 skipped: the opt-in real test was skipped, 18 local tests ran (`backend/target/phase512s-local.log`). This result is not added to the separate real request or historical counts.

Because a test file changed, the entire 29-class Phase 5.1.2 core combination was rerun with the selection and isolated environment in `phase-5.1.2-review.md`, excluding the paid test. `backend/target/phase512s-regression.log`: exit 0, BUILD SUCCESS, 162 tests, 0 failures, 0 errors, 0 skipped, completed 2026-11-25 09:26 +08:00. This run excludes the real paid test and is separate from it.

## Remaining limitations

Do not claim real Function Calling success, model selection, second-round generation, provider Token Usage or a tool/SQL reconciliation for this real request; none was observed. The earlier 162-test result and local stubs cannot substitute for F13. Safe next steps require a concrete way to collect only bounded, non-sensitive response-structure diagnostics without weakening duplicate-field, tool-count, authorization or data-protection checks; any further paid requests require the applicable authorization and request budget. No real retry was made automatically. Review reflects the observed run and is not an external independent security audit.

Final Git state: branch `feat/phase-5-llm-agent-orchestrator` at `095e99b`; modified `DeepSeekToolRoundRealIT.java` and `docs/28-function-calling.md`, new untracked review `docs/reviews/phase-5.1.2-S-review.md`. No staging, commit or push; `git diff --check` had no whitespace errors (Git warned about CRLF normalization). A targeted secret-pattern search found no matching literals; this is not a comprehensive secret audit.
