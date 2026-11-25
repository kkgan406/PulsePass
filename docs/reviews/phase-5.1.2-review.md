# Phase 5.1.2 review — local candidate, real model pending

## Baseline and scope

Start branch `feat/phase-5-llm-agent-orchestrator`, HEAD `f725843`, clean worktree, no configured remote. Phase 5.1.1/S files had already been committed; the historical 156-test result is not this round's result. The prior interrupted Phase 5.1.2 work added untracked schema/parser/sanitizer and documents; those were retained and extended. No Git staging, commit, push or destructive Git command was performed.

The candidate adds explicit text/tool/result modes to the existing Java HTTP client; a registry-derived schema adapter; strict call parser; evidence allowlist; a bounded `SingleRoundToolCallingService`; and local integration tests. The five existing tools, SecurityConfiguration, database transaction code, schema and dependencies are unchanged. No chat API, new tool or general multi-round loop was added. Tool messages require a package-constructed trusted continuation. See [design](../28-function-calling.md) for the exact flow and constraints.

## Acceptance matrix

| ID | Evidence | Status |
|---|---|---|
| F01 | Actual registry definitions are sent to a local HTTP stub; integration test compares names and parameter JSON with the registry. Semantics descriptions are fixed in `ToolSchemaAdapter`. | PASS (local) |
| F02 | Local `LlmClientHttpIT`: text mode rejects `tool_calls`; explicit tool mode accepts one; result mode rejects another. | PASS (local) |
| F03 | Local HTTP 200, assistant null content and one function call; ID/name/arguments parsed. | PASS (local) |
| F04 | Unit and local stub reject unknown tool, duplicate JSON, invalid type, missing ID, inconsistent finish, multiple calls and malformed argument types. A multiple-choice response is also explicitly rejected by the parser test. | PASS (local) |
| F05 | Strict duplicate/trailing arguments parsing and registered `parseArguments`; actual executor validates again. Injection tests reject SQL/unknown fields. | PASS (local) |
| F06 | Actual isolated MySQL admin, no identity, disabled account and revocation during model response; existing executor performs second check. No claim of closing the post-check authorization race. | PASS (limited) |
| F07 | HTTP stub plus actual `ToolExecutor` and actual Micrometer `get_purchase_metrics`; created value compared independently to MeterRegistry. No fake tool substituted for that check. | PASS (limited) |
| F08 | Stub checks assistant tool call followed by tool role, matching ID and JSON content; second request contains no tool definitions. | PASS (local) |
| F09 | Service is straight-line, one executor invocation and at most two client invocations; integration test confirms counts on success and second failure. | PASS (local) |
| F10 | Second HTTP 500 retains evidence; controlled injection covers FORBIDDEN, TIMEOUT, BUSY, UNAVAILABLE and PARTIAL. Injected failures are not real database faults. | PASS (limited) |
| F11 | Fixed field allowlists, synthetic secret sentinels and no direct serialization of ToolResult; independent security review not performed. | PASS (limited) |
| F12 | Existing client log sentinel and new service injected-secret log test; service metrics use fixed status and tool labels. Not an exhaustive third-party logging audit. | PASS (limited) |
| F13 | Separate real DeepSeek Function Calling authorization has not yet been supplied and no request was made. `DeepSeekToolRoundRealIT` is explicit opt-in only. | NOT RUN |
| F14 | Seven isolated tables' row dumps had matching before/after SHA-256 around the targeted suite with no concurrent business writes. This is not a production-database guarantee. | PASS (limited) |
| F15 | Final current-source 29-class combination: 162 tests, zero failures, errors or skips, exit 0. | PASS |

## Actual local evidence

The local server is a protocol stub, not model inference. `SingleRoundToolCallingIT` creates a real temporary ADMIN in the isolated database, authenticates using `JdbcAccountDetails`, then runs actual `ToolExecutor` against registered purchase metrics. It compares created against the actual Micrometer counter. The same suite tests a disabled account during model wait, and an HTTP 500 on the second model call after a real successful tool read. Other failure statuses use explicitly injected ToolExecutor responses.

Targeted command, from `backend`, with isolated DB variables and Java 21 configured:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest'
```

`backend/target/phase512-targeted-candidate.log`: 18 tests, exit 0, zero failures/errors/skips for the current candidate. `backend/target/phase512-snapshot-candidate.log` records SHA-256 `e838e1b1b1a9af6bf01b03e755e69a7640acccdc626cd24d1d9d80126264d1db` before and after the isolated targeted run. Dumps contain row data only for `orders`, `inventories`, `purchase_requests`, `users`, `user_credentials`, `activities`, `ticket_types`, sorted by primary key and streamed directly into SHA-256; no dump file was retained. A test fixture is inserted and deleted, so sequence/auto-increment metadata is outside this row-data check. This snapshot used the current candidate; the later full regression intentionally changes its own isolated fixtures.

First full combination `phase512-combined.log` exited 0 with 161 tests, but preceded further changes. Second `phase512-combined-final.log` also had 161 tests, but preceded final code/test changes; neither is the final-source result. The final 29-class run includes the original 27 classes and `SingleRoundToolCallingIT,ToolCallingContractsTest`, excludes the paid IT, uses the same isolated project DB/readonly/RabbitMQ environment and settings as the Phase 5.1.1-S review, and logs to `backend/target/phase512-combined-candidate.log`. Final current-source run exited 0, BUILD SUCCESS: 162 tests, 0 failures, 0 errors and 0 skipped at 2026-11-25 09:04 +08:00.

## Real paid test and admission

The ignored `.local/llm.env.ps1` exists and is not tracked; its content has not been displayed or loaded during this phase. A dedicated, explicit opt-in `DeepSeekToolRoundRealIT` is prepared. It would make at most two requests to `https://api.deepseek.com`, only with the specified synthetic question and an aggregate from one synthetic order in an initially empty isolated test window. It stops before the second request if the model selects a different tool/window or evidence is not the expected aggregate. It is not automatically selected by regular Maven tests. There has been no real model Function Calling result, usage, or duration this round. The Phase 5.1.1-S text smoke is historical and is not evidence for F13.

Authentication database waits and executor operations do not establish a strict end-to-end SLA. Independent security audit, real provider behavior, comprehensive model selection, production-scale data performance and real multi-round agent integration are outside demonstrated scope. Local candidate verdict: PASS WITH LIMITATIONS; F13 remains NOT RUN. Real multi-round integration is not admitted before the separately authorized real-model verification. Review is based on the author's test and source inspection, not a separate external audit.


## Environment and reproducibility

This run used Windows, Temurin 21.0.13.1, Maven Wrapper 3.9.16, Spring Boot 3.5.7, Docker 29.9.2 and Compose 5.6.1. Tests used the existing isolated MySQL at port 3308, benchmark database 3309, and isolated RabbitMQ; the existing fault tests intentionally stop/start isolated containers. The Windows CIM version query was unavailable in the current sandbox; Windows 11 and MySQL 8.4.7 are recorded in the previous environment review, not independently re-established by that query. The final application startup/Flyway log records the actual test DB product/version family. Credentials came from ignored project-local test configuration; no credential values are recorded here.

The 29-class final Maven selection is:

```text
SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT
```

Run the command in the prior section with this selection in `-Dtest=`, the isolated `TEST_DB_*`, `BENCH_DB_*`, `PHASE5_RO_*`, and `PHASE43_RABBIT_*` environment variables, and the stated Maven settings. Surefire reports are under `backend/target/surefire-reports/`; they may be overwritten by subsequent runs. Earlier local compile and targeted runs and their logs remain in ignored `backend/target/`. No failed test was observed in this continuation; an earlier Windows CIM environment query failed due to sandbox access. The prior context's 5-test result was incomplete and is not added to any later total.


Final Git state: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `f725843`; four tracked LLM files modified and the calling implementation, tests and two phase documents untracked. No staging or commit. `git diff --check` reported no whitespace errors; Git warned that CRLF will be normalized to LF. Diff stat excludes untracked files. Both isolated MySQL and RabbitMQ containers were healthy after regression.

The explicit paid-test class was selected without the opt-in property: one test was skipped, exit 0, and no external request was made (`backend/target/phase512-optin-disabled.log`). This skipped test is separate from, and not added to, the 162-test regression.
