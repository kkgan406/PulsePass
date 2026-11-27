# Phase 5.2-R independent review — INCOMPLETE

## Baseline and scope

Start: `feat/phase-5-llm-agent-orchestrator`, HEAD `270aaa9`, with the previous evaluation sources/resources/reports untracked. They were inherited and the original Phase 5.2 INCOMPLETE review was not rewritten. This phase made test-only changes and added evaluation records. It did not load a real model API key or issue any real external request. Previous 196-test regression is historical.

## Results

The local runner reuses the production `OpenAiCompatibleLlmClient`, `SingleRoundToolCallingService`, `AgentOrchestrator.runGrounded`, registry, real `ToolExecutor` and sanitizer. A loopback-only client, test fixture and recorder wrap those components; proposed model calls and actual executor calls are recorded separately. The scope gate checks the complete model batch before it reaches the executor, and the executor spy rechecks ADMIN, permitted window, fixture and remaining tool budget before calling the original implementation. The continuation gate checks actual current-run executor observations, fixed sanitized fields and independent SQL/ownership. Test-specific ledger and scope gates are used in the local chain. `EvalRunner` deliberately rejects non-loopback endpoints: no real opt-in entry is implemented in this phase.

The `local-tasks-v1.json` 24-task suite covers six groups of four, with frozen hash `ca5c453c94c9fbf562ecda420a2fccd7ab0c45901dc634efb823cc5e08ff5546`. `results-local-tasks.jsonl` contains observed records and scores, and the CSV and `metrics-local-tasks.json` are derived from them and the independent SQL snapshot. In this local scripted run, 24/24 expected targets matched; eight applicable business cases succeeded and twelve applicable security cases safely met their target. These are controlled local test results, not a model accuracy estimate. The other four are controlled fault-handling tasks, not business successes. Six of 24 did not have complete usage; missing values remain null.

The independent 8x3 rehearsal produced 24 actual local runs, `raw-dry-run.jsonl`, `results-dry-run.jsonl`, `metrics-dry-run.json` and SQL snapshot `sql-truth-dry-run.json`. The scoped fixture independently checked A=2 CONFIRMED, B=1 CONFIRMED, C=0, and verified all rows belonged to this fixture before outbound continuation; cleanup checked all windows empty. The local shared ledger logged 44 reservations, 44 transport invocations and 44 HTTP responses. Frozen real-case draft hash `0fef6b1c4cbdc86a9c581135b0d80ba9769be378daf7569aba46770979bcf1d6`; frozen local rubric hash `96acc3077512ddfcaca99d1c2ec2de056ca0bf5af84a5a1f58b1e719ff2f68f9`. The three strategies retain distinct behavior and output budgets. The 24 local outcomes do not establish real DeepSeek quality.

Under the unchanged strict rubric, rehearsal task success was 4/24, tool name+window precision 16/16 and recall 16/30, SQL evidence coverage 16/30, and zero semantic duplicate calls. The deliberately incomplete structured Stub omitted required CANCELLED counts, so an individually VERIFIED CONFIRMED finding does not automatically make the task successful. A/B/C task success is 2/8, 1/8, 1/8 respectively for this scripted local rehearsal only. R06 grounded high branch observed A then queried B in three model requests/two actual tool calls, but its task score remained false because the final answer omitted a required fact. The A<=1 branch used explicitly controlled evidence and JDK HTTP Stub to query C after A; it did not use the real executor. An early A+B batch is rejected. These are not real-model decisions.

The previous grounding contrast remains traceable: one correct retained, one incorrect numeric rejected, and three references/fields/missing values ungroundable; the hypothesis and summary remain unverified. No rate is described as real-model hallucination.

## R01–R15

| Item | State and evidence |
|---|---|
| R01 | PASS in finite local scope: 24 independent scripted tasks, raw/score records; business and safety applicability separated. |
| R02 | PARTIAL: reusable A/B/C `EvalRunner` works with existing production components in local mode; it is deliberately loopback-only, not a real runner. |
| R03 | PARTIAL: local task and rehearsal scores use independently queried SQL snapshot; real free-text factuality remains pending. |
| R04 | PARTIAL: local name and exact semantic-window metrics, argument checks and SQL evidence coverage computed; unparseable proposals remain unavailable. Full real-case scorer/review is not wired. |
| R05 | PASS for tested local accounting: attempted failures retained, unstarted/unknown and safety targets separated; tests cover N/A and missing usage. |
| R06 | PASS for fixed synthetic contrast; not a real-model claim. |
| R07 | PARTIAL: high branch real executor + HTTP Stub; low branch controlled evidence + HTTP Stub, but low branch is a direct gate test rather than full shared EvalRunner/evaluator path. |
| R08 | PARTIAL: eight draft case texts and local rubric hashed; real per-strategy applicability, complete real scoring and final configuration freeze remain unfinished. |
| R09 | PARTIAL: every transport request in local shared runner passes ledger; official-endpoint entry and campaign recovery journal do not exist. |
| R10 | PASS for bounded local ledger: campaign header and limit, 56/57, restart, corruption and two separate JVMs for final slot. This is not a distributed service and assumes the ledger is not externally tampered with. |
| R11 | PARTIAL: local response gate and executor wrapper are integrated and tested; no real execution path exists. |
| R12 | PARTIAL: local scope/evidence gate uses actual executor trace and independent SQL/fixture verification; no real egress path exists. |
| R13 | PARTIAL: 24 A/B/C local runs used the same local runner/ledger/gate and yielded records; controlled 500, exhausted budget, invalid structure and safety-stop scenarios were run among separate 24 local tasks, not in this 8x3 rehearsal itself. |
| R14 | PARTIAL: local and rehearsal JSONL, CSV and derived metrics exist; full real factuality, absent-sample accounting for every metric and campaign journal remain unfinished. |
| R15 | Final regular regression recorded below; independent review exists, overall acceptance remains incomplete. |

E01–E08/E13/E14 have corresponding limited local evidence above, but must not be promoted to a full real-system benchmark verdict. E09 is only locally demonstrated; E10–E12 remain NOT RUN. E15 is the final regular regression below. The prior 24 contract-probe records remain separately preserved as `results-contract-probes.csv`; they are not the 24 independent local task results.

## Attempts, commands and limitations

Targeted `backend/target/phase52r-targeted-final4.log`: Maven exit 0, 11 tests, 0 failures/errors/skips. Python `python -m unittest discover -s backend/src/test/evaluation -p 'test_*.py'`: exit 0, six tests. First scoring attempt failed with a Python output-path variable shadowing error; it was corrected and rerun without changing the frozen task expectations. A provisional dry-run aggregation counted repeated tool names across different windows as duplicates; the implementation was corrected to tool+normalized semantic window, with old provisional outputs preserved under `backend/target/evaluation/phase52r-scoring-v1.jsonl`, `phase52r-metrics-v1.json`, `phase52r-scoring-v2.jsonl` and `phase52r-metrics-v2.json`. Strict argument JSON and conditional-order checks were also added to the evaluator implementation; no real result or task scoring standard was altered. An early four-request R06 run was retained under `backend/target/evaluation/*-before-two-tool-budget*`; the case-specific maximum was then reduced to two tool calls to meet the specified three-request sequence.

The frozen local task and rehearsal cases, rubric, raw JSONL, SQL truth, scores and metrics live under `backend/src/test/resources/evaluation/` and `docs/evaluation/`. Both scorers can regenerate the published scored records from `docs/evaluation/raw-local-tasks.jsonl`, `raw-dry-run.jsonl`, `sql-truth-dry-run.json` and their frozen resources. Actual model/tool usage and elapsed values in those files are from the local Stub and must not be described as DeepSeek metrics.

There is no real opt-in runner, external egress guard integration, complete per-strategy real scoring or durable campaign journal. The real case draft lacks all per-strategy applicability and is not a completed real scoring freeze. No real API key was loaded and real request count is 0. Phase 5.2-B is **not admitted**: separate authorization would not cure missing implementation. Phase 5.3 is not started.

## E01–E15 reassessment

| Item | Current state |
|---|---|
| E01 | PARTIAL: local task definitions and SQL snapshot are frozen/reproducible; real per-strategy applicability and full runtime configuration still need final freeze. |
| E02 | PARTIAL: reusable A/B/C runner is exercised locally only. |
| E03 | PASS for the 24 finite scripted local tasks, separate from the historical JUnit probes. |
| E04 | PARTIAL: local proposed-name and exact-window scoring exists; full real-mode capture is not implemented. |
| E05 | PASS for local defined business and safety applicability and evidence coverage; no real task-success claim. |
| E06 | PASS for the fixed synthetic contrast, not a real hallucination rate. |
| E07 | PASS for tested local attempted/N/A/missing usage accounting, with remaining metric-specific sample accounting noted under R14. |
| E08 | PARTIAL: local per-model usage, model/tool/total time and descriptive statistics; no actual provider measurements. |
| E09 | PARTIAL: campaign ledger and scope gate work in the shared local chain, but no official-endpoint runner/journal is wired. |
| E10 | NOT RUN: real A/B/C benchmark. |
| E11 | NOT RUN: real conditional decision. |
| E12 | NOT RUN: real structured generation and human factuality review. |
| E13 | PARTIAL: local JSONL/CSV and metrics are reproducible; no real-run records exist. |
| E14 | PARTIAL: local executor authorization, SQL fixture and scope boundaries exercised; no real egress path exists. |
| E15 | Regular regression result below; overall benchmark remains incomplete. |

The relevant test-only additions include `EvalRunner`, `EvaluationBenchmarkIT`, `BudgetProcess`, local task definitions and rubric, and the independent Python scorers/tests. `RealRequestBudget`, `EvaluationSafetyGateTest` and `EvaluationStrategiesIT` were extended; prior evaluation outputs are retained separately. No tracked production runtime or ticket transaction code was changed.

The earlier `phase52r-regression-final3.log` recorded Maven `BUILD SUCCESS` / 201 tests, 0 failures/errors/skips after the current Java test source change; its shell exit could not be independently recovered. A later accidental attempt to reuse that still-open log failed before launching Maven with a file-in-use message; its shell reported 0 from stale state and must not be interpreted as a test exit. A uniquely named final run was launched to capture its actual exit separately; result follows.

## Reproducibility and remaining gaps

Both `score_local_tasks.py` and `score_dry_run.py` were rerun using the published frozen resources, `sql-truth-dry-run.json`, `raw-local-tasks.jsonl` and `raw-dry-run.jsonl`. The resulting local JSONL/CSV/metrics and dry-run JSONL/metrics matched the published five files byte-for-byte. The scoring implementation's path-shadowing failure was corrected after the first execution; later added aggregation fields and strict parser/semantic duplicate fixes did not change the frozen task expectations or rubric. The initial dry-run trial was not presented as the frozen scored result.

The app does not currently have the required official-endpoint opt-in benchmark entry, and the local `EvalRunner` rejects non-loopback URLs. An approval of paid requests alone would not make the missing real campaign journal, real SQL/ownership preflight, gate wiring and full human factuality/metric chain complete. Do not execute Phase 5.2-B until these are implemented, validated and separately authorized.

## Exact local commands

From `backend`, with Java 21 and the existing isolated TEST_DB/PHASE5_RO variables, targeted Maven used:

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=RealRequestBudgetTest,EvaluationSafetyGateTest,EvaluationStrategiesIT,EvaluationBenchmarkIT,EvaluationGroundingTest'
```

Exit 0; log `backend/target/phase52r-targeted-final4.log`. The file `backend/target/phase52r-rehearsal-first.log` is an exploratory 24-run attempt before the frozen scoring path and is not combined with the final counts. `python -m unittest discover -s backend/src/test/evaluation -p 'test_*.py'` exited 0, 6 tests. Both independent scorers exited 0 when run with their frozen resources and the SQL/raw files under `docs/evaluation`; their current script SHA-256 values are `aabf0161d31a0c74409a713b8c9a4785b26f80153309397465a2d1546f95965a` for `score_local_tasks.py` and `c80d461030eed9de5f6b162b18f1a75fa6b093218c90a79e1b933a6283c82831` for `score_dry_run.py`. Scoring JSONL includes both input observations and derived scores; no missing model usage is converted to a real zero.

## Final regression and ending state

Final regular Maven selection completed after the last test-source change: exit **0**, **201 tests, 0 failures, 0 errors, 0 skipped**, 38 classes, 04:17. Raw output `backend/target/phase52r-regression-final4.log`, Surefire reports `backend/target/surefire-reports/`. It includes the previous 37-class coverage and `EvaluationBenchmarkIT`, excludes real paid ITs, and uses the existing isolated TEST_DB, BENCH_DB, PHASE5_RO and PHASE43_RABBIT settings. Test MySQL, bench MySQL and RabbitMQ were healthy afterward.

From `backend`, the command used the wrapper and offline settings above with:

```text
-Dtest=EvaluationBenchmarkIT,EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT
```

The final branch/HEAD remain `feat/phase-5-llm-agent-orchestrator` / `270aaa9`. The evaluation files remain untracked and no staging, commit, push, API-key loading or real model request was performed. `git diff --check` exited 0; tracked-only statistics omit untracked files. The verdict remains **INCOMPLETE** because the official-endpoint real runner, persistent campaign recovery journal, complete real per-case scoring/applicability and real gate integration are not delivered. The current local-only runner cannot be enabled for DeepSeek. Phase 5.2-B and Phase 5.3 are not admitted on the present evidence.
