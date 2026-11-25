# Phase 5.1.2-S2 — real response diagnostics review

## Verdict

**F13 FAIL.** One authorized production-client invocation returned HTTP 200 but `INVALID_RESPONSE`; no tool execution or second model request occurred. The safe diagnostic identifies `UNEXPECTED_CALL_FIELDS` at fixed path `TOOL_CALL`, but does not reveal the extra field name or whether it is in the call or function object. It therefore does not establish whether that particular field is legitimate provider metadata or an unsupported execution structure. No protocol compatibility fix is justified by this evidence, and no acceptance, authorization or security restriction was weakened. Phase 5.1.3 remains **not admitted**.

The previous Phase 5.1.2-S failure remains historically **UNKNOWN**: this is a new response and cannot prove what happened in the earlier unretained response. The current rejection category is confirmed; the identity, meaning and legitimacy of the extra field remain **UNKNOWN**. We did not guess an `index`, `null` or any other field.

## Baseline, authorization and execution

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `095e99b`, with the pre-existing S/S1 modified and untracked files listed by Git. Those changes were retained. The ignored `.local/llm.env.ps1` exists and `git check-ignore` returned its path; `git ls-files -- .local/llm.env.ps1` returned nothing. Its contents and API key were not printed. User authorization was a total of at most three DeepSeek requests using the project key, a fixed synthetic prompt and five registered read-only schemas; only sanitized synthetic aggregates may be sent after a correct real tool call and independent SQL check. Budget before the test: **3**; observed production client invocations: **1**; remaining unused authorization ceiling: **2**. No automatic retry, second request, tool execution or ToolResult transmission occurred.

Windows environment, local Temurin 21.0.13.1, Maven Wrapper 3.9.16, Spring Boot 3.5.7, Docker 29.9.2 and Compose 5.6.1; isolated MySQL `127.0.0.1:3308/pulsepass_test` and separate read-only account. MySQL and RabbitMQ containers were healthy before the experiment. Base URL `https://api.deepseek.com`, model `deepseek-flash`, path `/v1/chat/completions`, non-streaming, thinking disabled. The test uses the existing `OpenAiCompatibleLlmClient`, `SingleRoundToolCallingService`, real test administrator and existing `ToolExecutor`. The latter was not invoked because the first response was rejected. It is separately opt-in with `pulsepass.deepseek.tool.smoke=true`; ordinary regression does not select it.

The test first asserted the isolated `[2040-01-01T12:00:00Z, 2040-01-01T13:00:00Z)` window empty, inserted one synthetic CONFIRMED order and independently asserted total=1 and CONFIRMED=1 before the network call. It then sent the fixed question asking for that time range and the five registry schemas. The response failed before any tool or sanitized aggregate was sent. The test finally deleted the isolated fixture and asserted the window, user and activity were removed (`REAL_FIXTURE_CLEANUP window_empty=true fixture_deleted=true`). No production business data, personal information, order rows, database credentials or ToolResult was intentionally transmitted.

## Actual request and safe shape

`backend/target/phase512s2-budget.log` recorded `budget_before_first=3; maximum_this_test=2; automatic_retry=disabled` before Maven was invoked. The following is the safe, fixed-enum diagnostic from the **new** request, correlated to local `request_id=4e0328ff-77e9-468a-a092-4a646efcebf3` in `backend/target/phase512s2-real-first.log`:

```text
httpStatus=200 provider=deepseek responseBytes=723 choices=ONE
messageObject=true contentType=STRING contentLength=WITHIN_LIMIT finish=TOOL_CALLS
toolCallsType=ARRAY toolCallsCount=ONE callIdLength=WITHIN_LIMIT
functionName=KNOWN argumentsType=STRING argumentsLength=WITHIN_LIMIT
usageType=OBJECT promptTokensType=NUMBER completionTokensType=NUMBER totalTokensType=NUMBER
reasoningContent=MISSING serverExecutionStructure=false
reason=UNEXPECTED_CALL_FIELDS path=TOOL_CALL
```

Production `LlmStatus=INVALID_RESPONSE`, safe error `INVALID_RESPONSE`, client elapsed **978 ms**, service status `MODEL_ERROR`, service elapsed **1021 ms**, `model_calls=1`, `tool_calls=0`. The shape shows a single choice, a single call, a known-name category and numeric usage field types; it does **not** show the actual tool name, exact ID, argument values, response model name or actual token counts. The production parser discarded these on rejection; the test's `model=other` is a redacted fallback for the unavailable parsed model and is not evidence of another model. All actual token values are **unavailable**, not zero. No final model text, executionId, ToolStatus or tool/SQL aggregate comparison exists for this response. HTTP 200 or a known-name category alone is not a completed Function Calling round.

The S1 classifier's `UNEXPECTED_CALL_FIELDS` is emitted if the parser's `onlyFields` fails for either the tool-call object or its function object. The fixed path intentionally does not reveal the unknown field. The current [DeepSeek Chat Completions documentation](https://api-docs.deepseek.com/api/create-chat-completion/) describes the non-streaming function-call `id`, `type` and `function` fields, with function `name` and `arguments`; [Tool Calls](https://api-docs.deepseek.com/guides/tool_calls/) and [Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode/) describe the related flow. The documentation and this shape do not jointly identify the extra field or prove it safe. The application policy rejects unknown call/function fields, multiple calls, server execution, duplicate/trailing JSON and invalid arguments; this test supplies no basis to relax those checks.

## Commands, result and regression

The actual command dot-sourced the ignored credentials and injected existing isolated test DB/read-only credentials in the **same** PowerShell process, fixed the official endpoint and model, then ran from `backend`:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=DeepSeekToolRoundRealIT' '-Dpulsepass.deepseek.tool.smoke=true'
```

Exit **1**, one real-test failure (`expected OK but was MODEL_ERROR`); sanitized output `backend/target/phase512s2-real-first.log`, Surefire XML `backend/target/surefire-reports/TEST-com.pulsepass.agent.calling.DeepSeekToolRoundRealIT.xml`. The API-key environment variable was removed in the process `finally`. No raw response body, unknown field values, raw arguments, reasoning content, Authorization header or API key was recorded. Test failure was preserved; no retry was made. The test's JDK HTTP body is size bounded by the existing client.

S2 made **no executable source, test, dependency or runtime configuration changes**. The existing S1 final 30-class regression is therefore applicable as historical evidence for the same candidate: `backend/target/phase512s1-combined-final.log`, exit 0, **167 tests**, 0 failures/errors/skips. At S2 inspection, the modified/untracked S1 executable files had last-write times preceding that log, and no executable files were edited during S2; file timestamps are not a cryptographic source manifest. The history is not presented as a new S2 execution, nor added to the single failed paid test. No local compatibility reproduction or repair was attempted because the diagnostic is insufficient to identify an allowed field.

## Remaining limits and Git

The test did not establish provider protocol invalidity, actual tool selection, exact argument values, token usage, independent tool/SQL reconciliation, second-call behavior or final-text consistency. More detailed diagnostics would need a separately reviewed finite allowlist that can identify a documented field without recording arbitrary unknown names or values; a new paid request would require the applicable authorization and budget. The S/S1 historical reviews are preserved and not rewritten. This report is a documented source/test audit, not an external independent security audit.

Start and end branch remain `feat/phase-5-llm-agent-orchestrator` at `095e99b`; pre-existing S/S1 tracked modifications and untracked files remain. The only S2 deliverable is this new untracked review. No Git add, commit, push, merge, rebase, tag, reset or clean was performed. `git diff --check` had no whitespace errors, with Git CRLF normalization warnings; diff stat does not include untracked files.
