# Phase 5.1.1-S — DeepSeek real model smoke review

## Baseline and scope

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `db29af9`; no tracked changes, with the Phase 5.1.1 `backend/src/main/java/com/pulsepass/agent/llm/`, matching tests, `docs/27-llm-client-foundation.md` and `docs/reviews/phase-5.1.1-review.md` already untracked. They were inherited and retained. `git remote -v` produced no output. `.local/llm.env.ps1` existed, `git check-ignore` identified it as ignored, and `git ls-files -- .local/llm.env.ps1` was empty. Its contents were not displayed. The existing script was dot-sourced only in the smoke-test PowerShell process, and the API key environment variable was removed in `finally`.

Changes this round: add a validated, administrator-controlled `provider` property (default `openai-compatible`, alternative `deepseek`); DeepSeek mode alone sends `thinking.type=disabled`. Add nullable upstream HTTP status to the internal response, with null when no complete response was obtained. HTTP 402 maps to UPSTREAM_ERROR and does not expose its body. Add one local HTTP test and explicit opt-in `DeepSeekRealSmokeIT`. Update the foundation document and add this review. Strict duplicate/trailing JSON, error object, invalid structure and tool-call rejection remain in place. No tool execution, Function Calling, business endpoint or transaction change was introduced.

DeepSeek's [model documentation](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/) lists `deepseek-flash`, and its [thinking mode guide](https://api-docs.deepseek.com/zh-cn/guides/thinking_mode/) documents the disabled parameter. The [Chat Completions API](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/) and [Tool Calls guide](https://api-docs.deepseek.com/zh-cn/guides/tool_calls/) were inspected. The existing endpoint maps the configured base to `/v1/chat/completions`, without duplicated `/v1`.

## Actual L13 smoke: PASS

One authorized client invocation; the application performs no retry; provider DeepSeek, base `https://api.deepseek.com`, model `deepseek-flash`, path `/v1/chat/completions`. The script loaded the project's ignored credentials; the command fixed enabled/base/model to the explicitly authorized values and the test uses the DeepSeek adapter mode. Fixed synthetic user prompt: `In fewer than 60 words, explain what a database connection pool is.` Alongside the existing server-controlled system instruction, the request contained `max_tokens=128`, `stream=false`, `thinking.type=disabled`, and no tools. No business data or application credentials were intentionally supplied. Redirects remain disabled.

Actual HTTP status **200**, LlmStatus **OK**, response model **deepseek-flash**, finish reason **stop**, error code **null**, elapsed **12359 ms**, prompt tokens **36**, completion tokens **55**, total tokens **91**. Actual sanitized output:

> A database connection pool is a cache of reusable database connections kept open by an application. Instead of opening and closing a connection for every request, the app borrows one from the pool and returns it when done, reducing overhead, limiting concurrent connections, and improving performance and scalability.

The result is complete, nonempty text. The production `OpenAiCompatibleLlmClient` made the call; the local HTTP stub was used only for protocol tests and is not this inference. Real smoke exit 0, one test passed; raw sanitized evidence `backend/target/phase511s-real-smoke.log` and Surefire report `backend/target/surefire-reports/TEST-com.pulsepass.agent.llm.DeepSeekRealSmokeIT.xml` (subsequent runs may overwrite Surefire reports). No key or Authorization header is recorded here.

## Executions

All Maven runs used Temurin 21 at `.local/jdk21/jdk-21.0.13.1+2`, Maven Wrapper 3.9.16 and offline settings `F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml`.

1. Test-first attempt `mvnw.cmd ... test -Dtest=LlmClientHttpIT,LlmClientPropertiesTest` exited 1 at test compilation, because the new provider constructor and HTTP status accessor did not yet exist (`backend/target/phase511s-red.log`). The compatibility change was then implemented.
2. `mvnw.cmd ... test-compile` exit 0 (`backend/target/phase511s-compile.log`).
3. `mvnw.cmd ... test -Dtest=LlmClientHttpIT,LlmClientPropertiesTest` exit 0, **12 tests**, no failures/errors/skips (`backend/target/phase511s-targeted.log`). This covers local stub non-thinking payload, generic payload without thinking, extension metadata, HTTP 402, existing error/tool-call handling, logging redaction, size, timeout, and concurrency. An initial sandbox escalation review failed due to transport disconnection; the command was not executed in that attempt, and the subsequent normal review succeeded.
4. For smoke: from repository root dot-source `. .\.local\llm.env.ps1`, check only whether the key is present, set the fixed authorized target/model and enabled flag, then in the same PowerShell process run `backend\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=DeepSeekRealSmokeIT -Dpulsepass.deepseek.smoke=true`. In the actual command, Maven ran from `backend`, output was redirected to the log, and `finally` removed the process API-key environment variable. The IT suffix and explicit system-property guard prevent regular Maven test discovery from making a paid call.
5. Full 27-class Phase 5.1.1 regression, including both local test classes and excluding the real smoke, uses the same exact class list and isolated test environment documented in `phase-5.1.1-review.md`; output `backend/target/phase511s-combined.log`. Exit 0, BUILD SUCCESS, **156 tests**, 0 failures, 0 errors, 0 skipped (2026-11-24 21:51 +08:00). This count is from this run and excludes the separate paid smoke.

## Admission and limits

L13 PASS on this single authorized real text request. Real text inference does not verify Function Calling; no tools were sent or executed. Provider compatibility and availability are established only for the observed request and response, and no sustained load or real connection-timeout fault was tested. With L13 PASS and the core regression passing, Phase 5.1.2 may proceed within its authorized scope; this does not authorize production deployment or autonomous actions.

## Final Git and regression

Final branch `feat/phase-5-llm-agent-orchestrator`, HEAD `db29af9`; no tracked changes or staged changes. The inherited LLM source and tests and Phase 5.1.1 documents remain untracked; this round also adds the untracked smoke test and this review. `git diff --check` reports no tracked whitespace errors; Git remote remains unset. No Git add, commit or push was performed. The real test credential was not added to Git.


