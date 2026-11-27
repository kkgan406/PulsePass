# Phase 5.1.3-S independent review

## Result and baseline

**FAIL**: the authorized real multi-round experiment ran and failed on its first model response. The model emitted multiple tool calls in one response; the existing single-call protocol correctly rejected the whole response. This is an observed model selection/protocol-contract mismatch, not evidence of an authorization bypass or a reason to relax the parser. No retry or further paid request was made. Phase 5.1.4 admission is not granted.

Start: branch `feat/phase-5-llm-agent-orchestrator`, HEAD `e496f3b`; four tracked client/configuration source files were modified and the prior orchestrator, result, trusted history, tests and phase documents were untracked. The changes were inherited without staging or committing. This phase modified the untracked `MultiRoundAgentIT` and opt-in `DeepSeekMultiRoundRealIT`, and added this review. `git check-ignore .local/llm.env.ps1` returned the path; `git ls-files -- .local/llm.env.ps1` returned nothing. The credentials file was dot-sourced only in the real test's PowerShell process and the API-key environment variable was removed in `finally`; its contents were not printed. No unknown-field test probe was enabled.

## Local verification

The final targeted run used Java 21, Maven Wrapper with the specified offline settings, isolated MySQL, the actual registered tools and a JDK HTTP stub. Command from `backend`: `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest`. Exit 0; **34 tests, 0 failures/errors/skips**. Log `backend/target/phase513s-targeted-final.log` and Surefire reports are the raw evidence. Earlier local logs `phase513s-local-first.log` and `phase513s-targeted.log` are separate runs, not additive totals.

* Concurrent runs used a real database-backed ADMIN, actual executor, two initially empty isolated windows, independent SQL totals 1 and 2, and overlapping local HTTP exchanges held with a latch. Run IDs and execution IDs differed; call IDs, question and window evidence were checked per request; the third run was BUSY with zero model/tool calls and no extra stub request; normal capacity recovered. Fixture windows were checked empty in `finally`.
* The actual HTTP client timed out against a held local response: elapsed 589 ms in this run, Agent `MODEL_ERROR/TIMEOUT`, one model call and zero tools. A later Agent request succeeded while the first server handler was still held, demonstrating client and Agent capacity recovery separately from server completion. The test released the handler and observed its completion. This is a bounded experiment, not a production cancellation guarantee.
* The hard 8192-byte limit applies to the UTF-8 encoded sanitized evidence JSON, rather than Java character count or the whole request. Through the existing sanitizer and Agent path, synthetic finite numeric fields produced 8191, 8192 and 8193 bytes: the first two were forwarded; 8193 stopped with `EVIDENCE_TOO_LARGE`, was not sent, and prior safe evidence was retained. These long decimal values are controlled test inputs, not measured operational values. Fixed sanitizer allowlists do not offer arbitrary strings; a separate test-only server-created continuation exercised a valid synthetic JSON string with multibyte and escaped characters at the same three byte lengths through the existing client validation. This synthetic string is not asserted to be sanitizer output and does not expand its whitelist.

## Real DeepSeek attempt

The user explicitly authorized at most three requests, restricted to the synthetic question, registered schemas, and independently verified sanitized fixture aggregates. The separately enabled `-Dpulsepass.deepseek.multiround.smoke=true` test used the production `OpenAiCompatibleLlmClient`, `AgentOrchestrator`, `ToolExecutor`, fixed official `https://api.deepseek.com/v1/chat/completions`, `deepseek-flash`, thinking disabled and no streaming. The test budget is 3 model calls / 2 tool calls, with no automatic retry. It checked empty windows, created isolated fixtures and independently checked A total 1 / CONFIRMED 1, B total 2 / CONFIRMED 1 / CANCELLED 1 before the call. The guard verifies allowed tool/window, fixture ownership and sanitized scope/data before sending any tool observation.

| Request | HTTP | Client status | Model / finish | Usage | Elapsed | Outcome |
|---|---:|---|---|---|---:|---|
| 1 | 200 | INVALID_RESPONSE | response model unavailable; safe shape diagnostic: TOOL_CALLS | unavailable | 12236 ms | shape reports multiple calls; rejected before execution |

The `model=other` label in the test log is its generic rendering of a null parsed model, not proof of another model. The diagnostic reports `toolCallsCount=MULTIPLE`, `reason=TOOL_CALL_COUNT_INVALID`, `indexCategory=ZERO`; it does not expose the individual choices or their arguments. Although the response shape indicated numeric usage fields, strict parsing failed, so their actual values are unavailable and are not invented. Agent result: `MODEL_ERROR`, one model call, zero tool calls, 12299 ms. No evidence, second request, final model text or model-vs-SQL comparison exists. No aggregate fixture data was sent externally because execution stopped before the first tool. Cleanup reported `windows_empty=true fixtures_deleted=true`; the `finally` also checks fixture accounts and activity deletion. Real log: `backend/target/phase513s-real.log`; Maven exit 1, one failed test as expected from the unsuccessful experiment. No retry is authorized by the experiment rules.

The real command ran from `backend` with the isolated test DB and read-only variables, dot-sourced `..\.local\llm.env.ps1` in the same PowerShell process and ran `mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=DeepSeekMultiRoundRealIT -Dpulsepass.deepseek.multiround.smoke=true`, with output redirected to the real log and API key removed in `finally`.

## M01–M15 reassessment

M01–M07 and M09, M11–M12, M14 retain the finite local evidence described in `phase-5.1.3-review.md`, supplemented by this phase's regression; no general security proof or strict end-to-end deadline is claimed. M08 and M10 have the bounded additional evidence described above. M13 **FAIL** on the actual first response, not NOT RUN. M15 is recorded below after the current final regular regression. Historical F13 and 174-test results are not this phase's results. A single future success would not establish general model accuracy or production readiness.

| Item | Final evidence / qualification |
|---|---|
| M01 | Prior paired history and client tests; current targeted/regression retain them. |
| M02 | Prior local HTTP + actual executor closed loop, retained in current tests. |
| M03 | Prior local stub selects different tools and different windows; real selection did not pass. |
| M04 | Prior 4/3 boundary; current real run independently limited to 3/2 and stopped after 1/0. |
| M05 | Prior pre-call budget test; authentication and external waits are not a strict deadline. |
| M06 | Prior typed duplicate/different window checks remain. |
| M07 | Prior DB-backed revocation and no-auth checks remain, subject to post-check race. |
| M08 | This phase's 8191/8192/8193 sanitizer and separate UTF-8 continuation tests; controlled synthetic inputs. |
| M09 | Prior model failure and injected partial/unavailable coverage remain. |
| M10 | This phase's overlapping evidence-bearing runs, BUSY and real HTTP timeout/recovery checks. |
| M11 | Existing strict parser, history and argument checks; real multiple calls rejected. |
| M12 | Prior bounded labels/log sentinel and per-call usage behavior; real invalid response usage unavailable. |
| M13 | FAIL: one real response had multiple tool calls; no actual tool or final answer. |
| M14 | Existing authorized read-only executor boundary and business regression; no formal business fixture modified. |
| M15 | Final regular regression result recorded below. |

## Final regular regression and ending state

Exit 0, **178 tests, 0 failures, 0 errors, 0 skipped**, 31 classes, 04:01. This was run after the last production/test source modification and after the real experiment. The paid opt-in test was excluded. Raw output: `backend/target/phase513s-regression.log`; Surefire reports: `backend/target/surefire-reports/`. The exact command was the targeted Maven command above with `-Dtest=` replaced by:

`MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`.

The existing isolated TEST_DB, BENCH_DB, PHASE5_RO and PHASE43_RABBIT settings were supplied without printing credentials. Test MySQL, bench MySQL and RabbitMQ were healthy after the fault experiments. End Git branch/HEAD remain `feat/phase-5-llm-agent-orchestrator` / `e496f3b`; four tracked source files modified, prior untracked files retained, plus this untracked review. `git diff --check` exited 0 with line-ending warnings; tracked-only diff statistics exclude untracked files. No Git staging, commit or push occurred.
