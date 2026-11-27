# Phase 5.3.1 independent review

## Starting state and implementation

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `270aaa9`; tracked working tree clean, with the existing evaluation work and Phase 5.2 reports untracked. The previous Phase 5.2, 5.2-R and 5.2-R2 INCOMPLETE conclusions remain unchanged. No Git staging or history operations were performed.

The new `POST /api/admin/agent/query` integrates the existing `AgentOrchestrator.runGrounded` and `ToolExecutor` through an explicitly mapped bounded HTTP DTO. `SecurityConfiguration` requires ADMIN and retains the existing session, CSRF and freshness filters; the controller additionally checks a current database-backed ADMIN before and after the run. Defaults are disabled. Only explicit LOCAL_DEMO with a direct loopback HTTP model endpoint and isolated test datasource is permitted; EXTERNAL_APPROVED is rejected. As documented in `docs/31-admin-agent-api.md`, the local process itself must be controlled and the post-check revocation race remains. No real API key was loaded and real external model requests: **0**.

The response exposes only sanitizer-projected observation values, numbered evidence, verified findings, unverified summaries/hypotheses, non-executable recommendations, explicit stop status and nullable usage. It does not serialize the raw AgentRunResult or ToolResult. A response containing the configured model key is rejected. The bounded response does not provide a universal detector for unrelated secrets volunteered by a user or local model; deployment is restricted to a controlled synthetic environment.

## Finite verification

The local MockMvc test uses the real Spring Security chain, an actual test-database ADMIN and USER, an obtained CSRF token, production LLM client against a JDK loopback Stub, the real grounded orchestrator and real ToolExecutor. Its SQL query independently established zero orders in the tested 2040 UTC window. The resulting observation was `E01`, status OK, with one verified zero-count finding, three model calls, one tool call and 45 reported synthetic tokens. A second Stub result asserted an incorrect count and produced zero verified findings and one rejected finding. A separate scenario causes test account demotion after an actual tool observation: the HTTP response is 403 and contains no evidence; the stale session subsequently receives 401 from the existing freshness filter. An additional controlled response attempts to echo the synthetic key and must be rejected. No real inference occurred.

Targeted tests also exercise disabled, EXTERNAL_APPROVED, non-loopback and non-isolated database configurations with zero agent invocations; a controlled agent double covers model-error/nullable usage and concurrency BUSY mapping. The test proves only those finite configurations and does not prove the behavior of an independently operated model proxy, all network failures or all revocation races.

## Acceptance matrix

| Item | Evidence and scope |
| --- | --- |
| A01 | Default values disable the API; disabled configuration tested without invoking the agent. Existing disabled LLM client needs no key. |
| A02 | Anonymous, USER and missing/invalid CSRF rejected with real Spring Security in the local integration test. |
| A03 | Real test ADMIN logged in and executed the local mode. |
| A04 | Blank, long, non-string, extra role and history fields rejected; strict parser rejects duplicate and trailing fields; body byte cap is implemented. |
| A05 | Real HTTP controller, production client to local Stub, actual orchestrator and tool executor, SQL checked. |
| A06 | Evidence, status, usage and verified finding mapped in the local run. |
| A07 | Incorrect local Stub number is not returned as verified. |
| A08 | EXTERNAL_APPROVED and non-loopback model settings rejected before agent invocation; no real request. |
| A09 | Model error, budget stop, missing usage and BUSY DTO behavior use controlled Agent results; historical runtime tests cover bounded execution. |
| A10 | USER, forged role header, CSRF and mid-run demotion checked. Key echo rejection is tested with a synthetic key. The shared freshness filter's disabled-account behavior is also covered by `AgentToolHttpIT`; every possible sensitive-string variant has not been exhaustively tested and there is no atomic revocation guarantee. |
| A11 | PASS for the final 41-class selection: 206 tests, 0 failures/errors/skips. |

No conclusion about actual DeepSeek structured outputs or real benchmark results follows from these local results. Phase 5.2-B remains not admitted.

## Commands and attempts

From `backend`, with Java 21, offline Maven settings and isolated TEST_DB/PHASE5_RO variables:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=AdminAgentApiIT,AdminAgentBoundaryTest'
```

The first test compilation (`target/phase531-targeted.log`, exit 1) failed because a test helper shadowed the MockMvc `post` builder; the helper was renamed. The next attempt (`target/phase531-targeted-2.log`, exit 1) expected 403 after a stale session had been invalidated; it was corrected to the existing 401 contract. The subsequent targeted run (`target/phase531-targeted-5.log`, exit 0) passed three tests before the final synthetic-key echo check was added. The final targeted command above exited **0**, with **3 tests, 0 failures/errors/skips**, in `target/phase531-targeted-final.log`.

The initial full regression `target/phase531-regression.log` exited 0 with 206 tests, but preceded the final key-echo guard and is not the final result. The final selection, run with the same wrapper/settings and isolated TEST_DB, BENCH_DB, PHASE5_RO and PHASE43_RABBIT environment, was:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=AdminAgentApiIT,AdminAgentBoundaryTest,CampaignJournalTest,EvaluationBenchmarkIT,EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

The final command exited **0**: **206 tests, 0 failures, 0 errors, 0 skipped**, `backend/target/phase531-regression-final.log`; Surefire reports are in `backend/target/surefire-reports/`. It includes the prior 39-class selection plus the two new API classes and excludes paid real-model tests. Afterward, isolated test and benchmark MySQL and RabbitMQ containers reported healthy.

Ending branch and HEAD remain `feat/phase-5-llm-agent-orchestrator` and `270aaa9`; `git diff --check` exited 0. The tracked change is the security matcher; the new controller, two test classes and two documents are untracked alongside the inherited evaluation work. Tracked-only `git diff --stat` excludes those untracked files. No commit, staging, push or destructive Git action was performed.

## Decision

**PASS WITH LIMITATIONS** for the finite local API scope. Phase 5.3.2 frontend development may proceed using the documented local API contract; this is not approval for external model egress or production deployment. Phase 5.2-B stays not admitted, and real benchmark, real sequential conditional decisions and real structured final-output compatibility remain unverified. The trusted local model process could forward requests independently; a deployment must control it. Authorization is rechecked but not atomic with subsequent response delivery, and the nominal 90-second run budget is not an end-to-end HTTP SLA.
