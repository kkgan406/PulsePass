# Phase 5.1.3-R independent review

## Baseline and scope

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `e496f3b`, four previously modified tracked files and prior phase source/test/docs untracked. All inherited; no Git staging or history operation. Prior S test's actual HTTP 200 / multiple-call rejection remains FAIL in `phase-5.1.3-S-review.md`; that was the correct former local policy, not a security vulnerability. This phase changes the local policy only for the explicit Agent batch mode.

[DeepSeek Chat Completions](https://api-docs.deepseek.com/api/create-chat-completion/) defines assistant `tool_calls` and `tool_choice`; its [tool guide](https://api-docs.deepseek.com/guides/tool_calls/) returns tool results using the matching call ID. The [vendor announcement](https://api-docs.deepseek.com/news/news0725/) describes multiple functions per response. A response array does not require parallel application execution; PulsePass executes serially and does not rely on prompt wording as its bound.

## Implementation

The Agent defaults remain 4 model calls, 3 tool executions, 2 concurrent runs, 90 seconds nominal; per response cap 2. The original single-round modes remain separate. The model response has an immutable list, with the original single-call accessor retained. The client validates each call and unique ID, allowing DeepSeek index only if it matches its array position; generic provider does not gain that field. Diagnostics inspect the bounded batch without logging unknown field names or raw response. A batch is checked completely with the existing parser, registry and typed validators, including IDs, semantic fingerprints and remaining budget before execution. The executor runs serially, rechecking authorization and time for each call. Complete batches are stored as server-created immutable assistant/tool groups; a stopped incomplete batch is not forwarded. Missing evidence is not fabricated. The existing 8192-byte per-evidence and cumulative request limits are retained. Authentication and other dependencies remain outside a unified deadline, so this is not an end-to-end 90-second SLA.

## B01–B15 finite evidence

| Item | Evidence in this phase |
|---|---|
| B01 | `LlmClientHttpIT.batchModeMustAcceptTwoButSingleModeMustRejectThem`: prior single mode rejects two. |
| B02 | Same test accepts two only in explicit `AGENT_BATCH` mode. |
| B03 | Same test sends three; client rejects entire response. |
| B04 | `MultiRoundAgentIT.batchIsPrevalidatedAndExecutedInOrder`: unknown second call, zero executor calls. |
| B05 | Same test, two calls with one remaining tool budget, zero executor calls. |
| B06 | Same test covers duplicate ID, duplicate semantics and conflicting historical ID; no execution from rejected batch. |
| B07 | Two real order statistics via actual executor in `concurrentEvidenceFromIsolatedOrderWindows`; executor spy observed peak active 1. |
| B08 | Two isolated windows independently SQL-counted as 1 and 2 CONFIRMED; tool evidence matched. Stub is not a real model. |
| B09 | Same local experiment verified one assistant array with two calls followed by matching ordered `batchA` and `batchB` tool messages. |
| B10 | Controlled executor injection revokes the actual DB account after first call: second call absent and restricted evidence cleared. Not a real concurrent production revocation race. |
| B11 | Controlled delay in executor injection consumes time budget after first result; second call absent and first evidence retained. |
| B12 | Local HTTP tests cover indexes 0/1, missing index, invalid number/string, duplicate IDs, unexpected fields and generic-provider rejection. Not every possible JSON type was independently enumerated in the new batch test. |
| B13 | Previous sanitizer 8191/8192/8193 checks rerun; separate synthetic paired continuation exceeds cumulative request limit without a network request. |
| B14 | Existing three-request/two-tool sequential local experiment retained and rerun. |
| B15 | Existing concurrent evidence, actual local HTTP timeout recovery and byte boundary tests retained and rerun. |

Final targeted run: `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest`, from `backend`, with isolated test/readonly DB environment. Exit 0, 36 tests, 0 failures/errors/skips; `backend/target/phase513r-targeted-final.log` and `backend/target/surefire-reports/`. Earlier `phase513r-parser-first.log` was blocked by sandbox loopback access; `phase513r-targeted-first.log` failed because the previously stopped isolated DB container was unavailable. The isolated services were started and subsequent runs passed. Do not add results from separate runs.

## Real-model status and admission

**NOT RUN for this phase**: section 11 makes the up-to-three paid requests conditional on the user agreeing to its authorization; the attachment alone does not explicitly state that agreement. The previous S phase's authorization was limited to that phase. Zero real calls were issued in R. An opt-in test fixture was adapted to permit either a batch or sequential path with three model/two tool caps and a guard on both windows, but it has not been executed against a real model in this phase. Therefore no real R token usage, SQL/tool comparison, final text or fixture-cleanup outcome exists. No actual path A/B can be claimed; previous S failure cannot be relabeled. Phase 5.1.4 admission is not granted. The test's real result must be reviewed for text consistency and fixture cleanup if explicitly authorized and run.

M01–M12 and M14 inherit finite historical evidence and are additionally subject to current targeted and regular tests; M13 remains NOT RUN in R; M15 is the current full regular regression below. Prior history retains its actual S FAIL. The local tests are finite and do not prove production model reliability or atomic revocation.

| Prior item | Current reassessment |
|---|---|
| M01 | Local continuation tests plus B09; trusted batch grouping added. |
| M02 | Prior actual executor multi-round stub experiment rerun. |
| M03 | Local different-tool and different-window selections retained; new batch selection is stubbed. |
| M04 | Model/tool bounds and batch remaining budget tested. |
| M05 | Pre-call time budget and controlled mid-batch time stop tested; no strict SLA. |
| M06 | Semantic duplicate and historical ID controls retained and exercised. |
| M07 | Existing continuous ADMIN checks and controlled mid-batch revocation; no atomic revocation guarantee. |
| M08 | Sanitized evidence retention, bounded bytes and message association tested. |
| M09 | Previous model-failure and simulated partial/unavailable checks rerun. |
| M10 | Prior overlapping runs, BUSY and real local HTTP timeout recovery rerun. |
| M11 | Existing strict parsing and new per-batch validation tests; finite malformed inputs. |
| M12 | Prior log sentinel, bounded labels and nullable usage tests rerun. |
| M13 | NOT RUN this phase; no real multi-evidence result. |
| M14 | Existing authorized read-only executor and regular business tests; no transactional redesign. |
| M15 | See current regression result below. |

The official `tool_choice` options include `none`, `auto`, `required` and a named function. The docs describe `auto` as allowing text or one or more tool calls; it is not a two-call cap. Response `tool_calls` is an array and its function arguments require application validation. PulsePass enforces its own bound and validators.

## Final regular regression and end state

The final regular 31-class selection completed with exit 0: **180 tests, 0 failures, 0 errors, 0 skipped**, 04:14. It ran after the last production/test change; the opt-in real test was excluded. Log: `backend/target/phase513r-regression.log`; reports: `backend/target/surefire-reports/`. Use the targeted Maven command above with `-Dtest=` replaced by the exact class list:

`MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`.

The isolated MySQL test and bench containers and RabbitMQ were healthy after the fault tests. The local `.local/llm.env.ps1` exists, `git check-ignore` identifies it as ignored and `git ls-files` returns no tracked entry; its contents were not read in this phase. End branch and HEAD unchanged; seven tracked files modified plus inherited/new untracked source, tests and review documents. `git diff --check` exited 0 with line-ending warnings. Tracked-only diff statistics exclude untracked files. No staging, commit or push occurred.
