# Phase 5.1.3-RS independent review

## Verdict and scope

**M13 PASS; Phase 5.1.3 PASS WITH LIMITATIONS; Phase 5.1.4 may proceed.** On the explicitly authorized real run, the model selected the two authorized windows in one batch (path A); the existing executor queried them serially, and the final model response correctly compared both independently verified synthetic observations. A real sequence of two separate model tool-selection decisions remains unverified and is deferred to Phase 5.2. One sample is not evidence of general accuracy, stability, deployment readiness or a strict end-to-end deadline.

The user explicitly authorized this phase for at most three real DeepSeek requests and two tool executions, limited to the fixed synthetic question, five tool schemas and independently checked, sanitized synthetic aggregates. The actual totals were two and two; no retry or extra paid request occurred. The previous S FAIL and R NOT RUN remain recorded in their original reviews.

## Baseline and controls

Starting branch `feat/phase-5-llm-agent-orchestrator`, HEAD `e496f3b`: seven tracked files modified and the prior candidate source, tests and documents untracked; no staging or Git history action. `git diff --check` passed with line-ending warnings. The existing opt-in `DeepSeekMultiRoundRealIT` uses `pulsepass.deepseek.multiround.smoke=true`, the production `OpenAiCompatibleLlmClient`, the actual `AgentOrchestrator` and `ToolExecutor`, a DB-backed ADMIN, isolated `127.0.0.1:3308/pulsepass_test`, and budget `(3,2,90 seconds,1)` with the Agent's two-call response cap. It validates the entire returned selection, specific windows, evidence allowlist and scope, independent SQL and fixture ownership before forwarding an observation. It accepts batch or sequential paths and uses no retry. The endpoint was `https://api.deepseek.com/v1/chat/completions`, `deepseek-flash`, non-thinking and non-streaming; no unknown-field probe was enabled. No production source, test or runtime configuration was modified this phase.

`.local/llm.env.ps1` exists, `git check-ignore` confirmed it is ignored, and `git ls-files` returned no tracked entry. Its content and key were not printed. It was dot-sourced in the same PowerShell process that ran Maven, and the process API-key variable was removed in `finally`.

## Model requests

| Request | HTTP | LlmStatus | Response model | Finish | Calls | Input / output / total tokens | Elapsed |
|---|---:|---|---|---|---:|---|---:|
| 1 | 200 | OK | deepseek-flash | tool_calls | 2 | 673 / 158 / 831 | 12352 ms |
| 2 | 200 | OK | deepseek-flash | stop | 0 | 462 / 290 / 752 | 1586 ms |

Request 1 selected `get_order_statistics` for A then B, IDs `call_00_FkCJrJ26nL1I6LYxUcwq1582` and `call_01_jIzqgkCywffjOxFal9W96474`, respectively. The final-only second request carried the paired evidence and did not offer further tools. Agent: `OK/COMPLETE`, 2 model calls, 2 tool calls, 14143 ms.

## Tool results and independent SQL

The test asserted both windows empty before fixtures; it inserted a single synthetic CONFIRMED order in A, and a CONFIRMED plus CANCELLED order in B. Independent SQL asserted A total 1 / CONFIRMED 1, B total 2 / CONFIRMED 1 / CANCELLED 1, and at the external evidence guard checked the full status distribution and that all rows belonged to the newly created activity. The fixed prompt did not disclose these expected counts.

| Window UTC creation time | call ID | execution ID | status | executor elapsed | SQL total / confirmed / cancelled | Sanitized current counts |
|---|---|---|---|---:|---|---|
| A [2040-01-01T12:00:00Z, 13:00:00Z) | call_00_FkCJrJ26nL1I6LYxUcwq1582 | b0d11276-2e2d-4824-b5cc-eb4b2e0fbe9a | OK | 43 ms | 1 / 1 / 0 | CONFIRMED 1, CANCELLED 0 |
| B [2040-01-01T14:00:00Z, 15:00:00Z) | call_01_jIzqgkCywffjOxFal9W96474 | 68abc875-67a0-4fc5-ad9a-24989170dd07 | OK | 8 ms | 2 / 1 / 1 | CONFIRMED 1, CANCELLED 1 |

Both evidence objects included only status, the fixed window, current counts and the fixed scope that counts current statuses of orders created in the UTC half-open interval and not cancellation events. SQL guard assertions completed before the second external request. `finally` removed this run's order, inventory, ticket, activity, users and credentials, asserted both windows empty and checked activity/users deleted; the log recorded `REAL_FIXTURE_CLEANUP windows_empty=true fixtures_deleted=true`.

## Final response and assessment

The model's logged final text follows. The raw captured log contains Unicode replacement characters in two punctuation positions; they are preserved below rather than silently reconstructed. These do not affect the numbers or the cancellation-time distinction.

> Both windows were queried successfully. Here's the comparison: | Window (UTC creation time) | Total orders | CONFIRMED | CANCELLED | |---|---|---|---| | [12:00, 13:00) | 1 | 1 | 0 | | [14:00, 15:00) | 2 | 1 | 1 | **Observations:** - The earlier window contains exactly **1 order**, currently **CONFIRMED**. - The later window contains **2 orders**: one **CONFIRMED** and one **CANCELLED**. - So the later window has one more order than the earlier one, and the confirmed counts are equal (1 in each); the difference is entirely the single order currently in CANCELLED status. **Important caveat:** These figures reflect the *current status* of orders whose *creation time* falls in each window. A CANCELLED status does not tell us when the cancellation occurred �� the order may have been created in the window and cancelled later (or even outside it). Thus, the one CANCELLED record in the 14:00�C15:00 window should **not** be read as a cancellation *event* within that window; it only means an order created then is now in a cancelled state. To measure cancellation events within the window, you'd need a separate cancellation-timestamped query.

Manual check: the totals and both current-status counts agree with the independently verified fixtures, and the text explicitly says a currently CANCELLED order does not establish when cancellation occurred. This is a correctness assessment for this synthetic sample only.

## Execution and regression

From `backend`, with the existing Java 21, isolated TEST_DB and PHASE5_RO values, the ignored environment file was dot-sourced in the same PowerShell process, then the following command ran once (output redirected to `backend/target/phase513rs-real.log`):

```powershell
. ..\.local\llm.env.ps1
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=DeepSeekMultiRoundRealIT' '-Dpulsepass.deepseek.multiround.smoke=true'
```

Maven exit 0: one real test, 0 failures/errors/skips; Surefire reports at `backend/target/surefire-reports/`. No executable code, tests or runtime configuration changed this phase, so the previous R 31-class / 180-test regular regression applies to the same candidate source; it is historical, not a new run. Its log is `backend/target/phase513r-regression.log`. Real test reports may overwrite the corresponding Surefire files; both raw logs remain distinct.

End state: same branch and HEAD, the inherited seven tracked modifications and untracked candidate files retained, plus this untracked review. No staging, commit or push occurred. `git diff --check` passed with existing line-ending warnings.
