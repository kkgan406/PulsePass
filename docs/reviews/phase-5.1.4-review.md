# Phase 5.1.4 independent review

## Baseline and scope

Start: `feat/phase-5-llm-agent-orchestrator`, HEAD `98a6d59`, clean worktree. Historical `e496f3b` was superseded by this commit; prior 180-test regression and RS real batch success are historical, not this phase's results. No external model request was made in 5.1.4. The candidate adds the explicit grounded path, bounded strict validator and token tracker to the existing runtime, with no new tool, HTTP endpoint, external framework, write operation or automatic remediation. The technical contract, supported paths, confidence labels and limitations are in `docs/30-grounded-generation-and-context-budget.md`.

## Finite acceptance matrix

| Item | Evidence and limits |
|---|---|
| G01 | Local real-executor two-window test verifies E01/E02 and their current-run evidence objects. |
| G02 | Validator accepts only the supplied current-run list; E99/absent-list references reject. E01 is intentionally reused as a *local* label in different runs, never a global capability. Existing concurrent run isolation also rerun. |
| G03 | Local HTTP Stub supplies valid final JSON against actual sanitized order evidence. |
| G04 | Unit tests reject malformed, duplicated fields, trailing JSON, unknown fields and >16 KiB input. |
| G05 | Unknown E99 and no-current-evidence reference return UNKNOWN_EVIDENCE. |
| G06 | Unsupported password field, text/number mismatch, null/missing allowed field and unavailable evidence return distinct non-verified results. |
| G07 | Exact decimal, EQ/GT/GTE/LT/LTE and health-state EQ tests; PARTIAL is restricted to present fields. |
| G08 | Two-window local contrast: E02 incorrect value returns VALUE_MISMATCH, E01 remains VERIFIED, observed evidence unchanged and no extra request. |
| G09 | `summaryVerified=false`, hypothesis verified=false enforced, recommendations `executable=false`; none gains authority from valid findings. |
| G10 | Tracker unit tests and Agent tests cover usage addition, missing components and overflow; incomplete known totals are explicitly labeled incomplete. |
| G11 | 8192 soft budget, selection/final caps and reserve; controlled response above 8192 prevents a further model request, with earlier evidence retained. No exact tokenizer or hard billing claim. |
| G12 | Grounded context message limit stops with prior evidence; existing byte-boundary/group tests rerun. No model-driven history summarization. |
| G13 | Representative unauthorized request, forged E99/tool instruction and unknown SQL tool rejected; sanitizer strips a synthetic tool instruction and secret; hypothesis cannot set verified=true. This is not a general injection proof. |
| G14 | `MultiRoundAgentIT.concurrentEvidenceFromIsolatedOrderWindows`: local JDK HTTP Stub, real DB-backed ADMIN and ToolExecutor; independent SQL counts 1 and 2; valid and tampered findings, final mode no tools, 2 requests each. This is not real-model inference. |
| G15 | Final regular regression result below; original permission, single-round, batch, transaction and fault tests retained. |

## Local evidence and attempts

`backend/target/phase514-unit-first.log` failed one tracker assertion because the test expected the final output to be capped by the reserved amount, although the final call may use the remaining budget; the test expectation was corrected from 30 to 50. No implementation failure was hidden. `backend/target/phase514-targeted-first.log`, `phase514-targeted-second.log` and `phase514-targeted-final2.log` are earlier runs, not additive results. Final targeted command from `backend`, with existing isolated TEST_DB and PHASE5_RO values: `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,LlmClientHttpIT,LlmClientPropertiesTest,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest`. See `backend/target/phase514-targeted-final.log` for result and `backend/target/surefire-reports/` for machine-readable reports. The test fixture is isolated, independently counted and cleaned; no production model or business data was used.

## Limits and admission

Actual model compliance with the structured JSON and the quality of generated explanations have not been tested; Phase 5.2 is the explicitly scoped evaluation. The application budget is a soft bound, not precise billing; the final response may overshoot. Evidence timestamps/scopes are not one atomic snapshot, current order status is not cancellation-event time, hypotheses are not confirmed causes and recommendations are not executable. The former revocation race after a check remains. No generic prompt-injection or natural-language factuality guarantee is claimed. Subject to a passing final regular regression and no newly found core defect, the finite Phase 5.1.4 acceptance is PASS WITH LIMITATIONS and Phase 5.2 may begin.

## Final execution and Git state

Final targeted run: exit 0, **46 tests, 0 failures, 0 errors, 0 skipped**, `backend/target/phase514-targeted-final.log`. The final regular combination ran after the last source/test modification: exit 0, **190 tests, 0 failures, 0 errors, 0 skipped**, 33 selected classes, 04:17. Raw log `backend/target/phase514-regression.log`; Surefire reports `backend/target/surefire-reports/`. The historical 180-test result was not counted as this run. No real paid test was included.

The final regular command used the same Maven wrapper, `-B -ntp -o` and settings as the targeted command above, with `-Dtest=` set to:

`GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`.

The existing isolated TEST_DB, BENCH_DB, PHASE5_RO and PHASE43_RABBIT variables were supplied without displaying values. Isolated test MySQL, bench MySQL and RabbitMQ were healthy after the fault experiments. End branch and HEAD remain `feat/phase-5-llm-agent-orchestrator` / `98a6d59`. Six tracked source/test files are modified; new validator, tracker, their two tests, design and this review are untracked. `git diff --check` passes with line-ending warnings. Tracked-only diff statistics omit untracked files. No staging, commit, push or external model call occurred.

**Final finite verdict: PASS WITH LIMITATIONS. Phase 5.2 may begin**, within the explicit limitations above; no production deployment, generalized factuality or prompt-injection guarantee follows from this verdict.
