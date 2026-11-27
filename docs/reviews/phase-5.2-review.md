# Phase 5.2 independent review — incomplete

## Baseline and authorization

Start: clean worktree on `feat/phase-5-llm-agent-orchestrator`, HEAD `270aaa9`; earlier `98a6d59` was superseded by the committed Phase 5.1.4 baseline. No Git staging or history operation. The user did not give the separate Phase 5.2-B authorization; real request count is **0**. Prior 190-test regression is historical, not this phase's result.

## Delivered local work

The frozen local catalog, its hash, case definitions and method-level scoring are in `docs/evaluation/protocol.md`. `results-local.csv` and its computed JSON summary are generated from current targeted Surefire reports, not fabricated. In the targeted run, the 24 distinct referenced contract tests all passed; the final selected Maven combination ran 41 tests, all passed. These are not 24 independent A/B/C model-task runs. The separate three-entry-point same-task local smoke and five-claim synthetic grounding contrast are described in `docs/evaluation/summary.md`, with a sanitized `strategy-smoke.jsonl` and the raw `backend/target/phase52-targeted-v4.log`. `python -m unittest discover -s backend/src/test/evaluation -p test_*.py` exited 0 (three metric/denominator tests). Real case file is a draft; SHA-256 is in the protocol.

## E01–E15

| Item | Actual state |
|---|---|
| E01 | PARTIAL: local JUnit probe catalog fixed before execution; real drafts lack complete fixture-specific scoring and preflight freeze. |
| E02 | PARTIAL: all three production entry points exercised on one local shared task, not reusable full 24-run evaluation runners. |
| E03 | PARTIAL: 24 existing deterministic method probes executed, not 24 purpose-built benchmark tasks; conditional decision task not independently evaluated. |
| E04 | PARTIAL: tested aggregation primitives exist; no complete per-task selection or argument observations are wired to the three strategies. |
| E05 | NOT COMPLETE: no complete task-success/evidence-coverage evaluation. Local assertion pass counts are not substituted. |
| E06 | PARTIAL: fixed synthetic five-claim comparison runs and reports 1 retained / 4 rejected; not model hallucination rate. |
| E07 | PARTIAL: tested aggregation primitives preserve attempted failures and distinguish unavailable selection; complete evaluation integration is not present. |
| E08 | PARTIAL: local synthetic stub usage and elapsed values are recorded and basic descriptive-statistic functions are tested; real model/tool latency collection and full aggregation remain absent. |
| E09 | NOT COMPLETE: test-only persistent 56-request ledger and evidence/tool gate prototypes are unit-tested but are not wired to a real runner; cross-process contention and full per-request SQL/fixture controls are not yet demonstrated. No real request was made. |
| E10 | NOT RUN: no authorization and no safe complete real runner. |
| E11 | NOT RUN: real conditional multi-round decision. |
| E12 | NOT RUN: real structured-output compatibility and factuality review. |
| E13 | PARTIAL: 24 local-probe CSV and computed summary exist; comparable per-task machine records and full metric aggregation are missing. |
| E14 | Existing security tests rerun locally; no real egress was attempted. This does not substitute for a real-run safety gate. |
| E15 | Final regular regression result is recorded below; independent audit exists but complete evaluation acceptance is not achieved. |

The R06 draft requires an actual first observation of A before selecting B or C; querying both candidates first cannot pass. No real response, token use, timing, factual accuracy or task success is invented. A user authorization alone would not resolve the missing safety gate and runner. Phase 5.3 admission remains deferred until the local evaluation, guarded runner and requested metrics are completed.

## Commands and evidence

The final targeted command from `backend` used `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,SingleRoundToolCallingIT,ToolCallingContractsTest,OperationalDiagnosticServiceTest,AgentAuthorizationIT,ToolFrameworkTest` with isolated DB/RO settings. Exit 0, 41 tests, 0 failures/errors/skips. `backend/target/phase52-targeted-v4.log` and copied `backend/target/evaluation/targeted-reports-v4` are the source of the CSV; generated records and frozen case files are in the repository. No raw API key or production data was sent to a model.

Catalog correction: first local version misidentified the L01 tool; it was a metadata error, corrected transparently before the replacement run. Original catalog and raw report remain in `backend/target/evaluation/*-v1*`; see the protocol for both hashes. The first run is not presented as the replacement run.

The first full-combination attempt `backend/target/phase52-regression.log` exited 1: 186 tests, 0 failures, 2 errors, 0 skipped; late `PurchaseIT` and `SchemaConstraintsIT` saw MySQL `Too many connections`. The added evaluation Spring context was retained alongside other contexts. `EvaluationStrategiesIT` was changed to close its own context after the class; targeted v2/v3 logs show both pools shutting down. The final full combination was rerun after this test-only fix and all later test/resource changes; its result is recorded below.

An intermediate full run after the context-lifecycle fix (`backend/target/phase52-regression-final.log`) exited 0 with 194 tests; it predates the later evaluation-gate source/tests and is not the final full regression. The final run after those additions is recorded below.

## Final regression and ending state

Final regular combination: exit 0; **196 tests, 0 failures, 0 errors, 0 skipped**, 37 selected classes, 04:14. Raw log `backend/target/phase52-regression-final2.log`; Surefire reports `backend/target/surefire-reports/`. It ran after the last production/test source modification and excludes real paid tests. Exact command from `backend` was the wrapper/settings invocation above with this `-Dtest=` selection:

`EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`.

The existing isolated TEST_DB, BENCH_DB, PHASE5_RO and PHASE43_RABBIT settings were used without printing credentials. Test MySQL, bench MySQL and RabbitMQ were healthy after the run. End branch and HEAD remain `feat/phase-5-llm-agent-orchestrator` / `270aaa9`. Changes are newly created test-only evaluation sources/resources and evaluation/review documents; no tracked production source was changed. `git diff --check` passed. No add, commit, push or real model call occurred.

**Final status: INCOMPLETE.** Passing local contract probes and regression do not establish the requested full benchmark. Complete the missing local task runners/metric integration and prove a complete, SQL-guarded, globally bounded real runner before considering separate real-call authorization or Phase 5.3 admission.
