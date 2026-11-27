# Phase 5.1.3 independent review

## Scope and baseline

Start: `feat/phase-5-llm-agent-orchestrator`, HEAD `e496f3b`, clean working tree. Historical S3 result was 30 classes / 170 tests, not this run; S, S1 and S2 failure/UNKNOWN history remains in their own reviews. Windows, Java 21, Spring Boot 3.5.7, Maven Wrapper 3.9.16 with the specified offline settings, isolated MySQL and existing RabbitMQ and read-only DB identities were used. No formal business database or Git history was intentionally modified. `.local/llm.env.ps1` exists, is ignored and is not tracked; its contents were not displayed or loaded in this phase.

Changes: `AgentOrchestrator`, `AgentRunResult`, `TrustedConversation`, client request/serialization and response diagnostics changes, wiring, `MultiRoundAgentIT`, an opt-in `DeepSeekMultiRoundRealIT`, and the two phase documents. See `docs/29-multi-round-agent-orchestrator.md` for design and deadline limitations. Existing single-round flow and S3 `index=0` compatibility remain covered by regression.

## Acceptance evidence

| Item | Evidence and limitation |
|---|---|
| M01 | Local HTTP stub verified ordered assistant/tool pairs and exact IDs in second and third requests; duplicate IDs and null evidence rejected; constructors for trusted pairs/history are non-public. Existing strict client tests cover unsupported response forms. |
| M02 | `MultiRoundAgentIT.threeRequestsTwoRealToolsAndThreeToolBoundary`: three local stub requests, real executor and real isolated ADMIN, purchase metrics plus pool metrics, first counter independently compared with Micrometer. Stub is not a real model. |
| M03 | Stub chooses different registered tools; separate injected responses choose two distinct legal order windows. |
| M04 | Four requests/three actual tools boundary; model and tool budget stops verified. Failed model request counts. |
| M05 | Insufficient remaining budget prevents starting a call. Authentication and dependency waits are not under a unified deadline; no strict 90-second SLA. |
| M06 | Equivalent typed windows with reordered JSON and different precision stop; distinct windows run; duplicate call IDs stop separately. |
| M07 | Actual DB-backed ADMIN; absent identity makes zero model calls. Disabling account during second model call stops and clears previously obtained evidence. Existing executor checks remain. Revocation is not atomic with the final check. |
| M08 | Safe sanitized evidence survives later model failure; sentinel internal source/limitations are absent in injected partial results. Request byte limit tested. An isolated test for evidence exactly at the 8192-byte boundary was not run. |
| M09 | Later model failure retains evidence. PARTIAL and UNAVAILABLE are explicit Mockito injections, not induced production failures. |
| M10 | Two concurrent runs maintain separate question contexts, a third is BUSY, permit is restored after normal completion and exception. Concurrent runs both containing tool evidence and permit recovery after an actual timeout were not separately tested. |
| M11 | Trusted history constraints and client/parser regression cover invalid calls, multiple calls and request limits; actual executor remains the only tool execution path. |
| M12 | Sensitive question sentinel absent from captured logs; metric label keys bounded; model usage preserved per response, including null. No current real-model token usage exists. |
| M13 | NOT RUN: section 16 requires the user to explicitly retain authorization for paid real calls; no such explicit retention was given. Zero real requests; no real response, token usage, SQL fixture result, final-text consistency or cleanup result is claimed. The opt-in test was skipped. Historical F13 is a single-round result. |
| M14 | Agent delegates to the existing authorized read-only executor and sanitizer; previous security and transaction tests are included in the regression. No formal transaction semantics changed. |
| M15 | See final regression results below. |

## Local testing and traceability

Targeted command in `backend` used `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=DeepSeekMultiRoundRealIT,MultiRoundAgentIT,LlmClientHttpIT,ToolCallingContractsTest,ResponseDiagnosticsTest,LlmClientPropertiesTest,SingleRoundToolCallingIT`. Exit 0: 31 selected, 0 failures, 0 errors, 1 skipped (the paid opt-in); 30 ran. Raw log: `backend/target/phase513-targeted-final.log`; reports: `backend/target/surefire-reports/`. Earlier local trial logs are `phase513-protocol-first.log`, `phase513-multi-first.log`, and `phase513-multi-second.log`; they are separate runs and must not be added to the final count.

Full regression command selects the previous 30 classes plus `MultiRoundAgentIT`, explicitly excluding the paid IT. It uses the same Maven arguments and isolated `TEST_DB`, `BENCH_DB`, `PHASE5_RO`, `PHASE43_RABBIT` variables; the exact selected class list and output are in `backend/target/phase513-combined-final.log`. The historical fault experiments can restart isolated MySQL and RabbitMQ. Results and final Git state follow below.

## Limitations and admission

The real experiment requires explicit section 16 authorization and a safety review immediately before execution. Its opt-in guard verifies fixture ownership, independent SQL, allowed windows and sanitized fields before forwarding evidence. No actual fixture was created in this phase. Model output is generated text, not verified truth. The finite local tests do not separately demonstrate concurrent evidence-bearing runs, actual timeout permit recovery or the exact evidence byte boundary; these gaps should be closed before claiming every local acceptance requirement fully evidenced. No claim of real multi-round integration or Phase 5.1.4 admission is made on this evidence alone.

## Final regression and repository state

The final 31-class regular combination completed with exit code 0: **174 tests, 0 failures, 0 errors, 0 skipped**, in 04:17. The opt-in paid test was excluded. The full class selection was `MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`. Invoke with the Maven command and settings above, using `-Dtest=` followed by that list. Output: `backend/target/phase513-combined-final.log`; machine-readable results: `backend/target/surefire-reports/`. The final combination was run after the last source/test change. The isolated test MySQL, bench MySQL and RabbitMQ containers were healthy afterward.

End: same branch and HEAD `e496f3b`; four tracked source files modified and five source/test files plus these two documents untracked. `git diff --check` exit 0; Git emitted line-ending warnings. No staging or commit was performed. Tracked-only `git diff --stat` does not include the new files.
