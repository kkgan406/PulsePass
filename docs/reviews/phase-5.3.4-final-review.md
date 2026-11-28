# Phase 5.3.4 最终独立审验

## 结论与实际范围

**PASS WITH LIMITATIONS。** 本轮在已有隔离环境中实际执行了当前候选的购票、管理员和 Grounding 浏览器演示，最终后端/前端/Python 测试通过，脚本完成创建、启动、停止和清理。截图未持久化，真实提交后断网重试未实验；环境与只读账户须预先准备，不是全新机器一键部署。本轮真实外部模型请求 **0**。Phase 5.2 / 5.2-R / 5.2-R2 的 INCOMPLETE 不变，Phase 5.2-B 不准入；不自动启动后续阶段。

起始分支 `feat/phase-5-llm-agent-orchestrator`、HEAD `310aab3`，工作区干净、无 remote；并非任务中的历史 `f4b0d30`。起始检查包括 status、log、branch、remote、diff check/stat 和未跟踪文件。结束 HEAD 不变，修改 `README.md`，新增 `scripts/`、架构与成果文档、`docs/portfolio/` 和本审验；均未暂存或提交，`git diff --check` 退出 0。tracked-only stat 不包含未跟踪文件。

## 环境与架构

本轮实际：Windows、PowerShell 7、Temurin Java 21.0.13.1、Maven Wrapper distribution 3.9.16、Spring Boot 3.5.7、隔离 MySQL 8.4.7、Flyway V1–V5 success、Node v24.21.0、npm 11.19.0、Docker Engine 29.9.2、Compose 5.6.1。锁文件固定 Vue 3.5.17、Vite 6.3.5、Pinia 2.3.1、Vue Router 4.5.1、TypeScript 5.8.3、Vitest 3.2.4。`docker inspect` 显示 RabbitMQ `3.13.7-management` running、Redis `7.4.7` exited；二者均属隔离研究，Redis 未启动或接入正式交易。

正式购票 Vue → Spring Boot → MySQL；管理端 → 受保护 Admin API → Agent Runtime → 固定只读工具及隔离数据库。本地 Agent 指向仅回环 Stub，不等于真实 DeepSeek 推理。架构、历史真实单样本和隔离实验分别见 [最终架构](../34-final-architecture-and-delivery.md) 和 [成果审计](../35-experimental-results-and-evidence.md)。

## 实际命令与结果

- `npm ci --offline --no-audit --no-fund`：退出 0，`frontend/phase534-ci.log`。随后 `npm run typecheck`、`npm run test`、`npm run build` 均退出 0，日志分别为 `frontend/phase534-typecheck.log`、`phase534-test.log`、`phase534-build.log`；Vitest **17 tests / 5 files**。
- `python -m unittest discover -s src/test/evaluation -p 'test_*.py'`（backend）：退出 0，**9 tests**，`backend/target/phase534-python.log`。
- 以下后端 42 类常规组合，隔离 TEST_DB/BENCH_DB/PHASE5_RO/PHASE43_RABBIT，退出 0，**207 tests、0 failures、0 errors、0 skipped**，`backend/target/phase534-regression.log`。历史数值没有冒充本轮运行。真实付费 IT 排除。

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=CurrentUserOrdersIT,AdminAgentApiIT,AdminAgentBoundaryTest,CampaignJournalTest,EvaluationBenchmarkIT,EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

`scripts/check-environment.ps1`、`demo-fixture.ps1 create`、`start-local-demo.ps1 -MavenSettings <本机 settings>`、`stop-local-demo.ps1`、`demo-fixture.ps1 delete` 在最终脚本修改后按顺序执行，退出 0，`backend/target/phase534-scripts-release.log`。启动脚本在 18080/18081/5173 检查占用、固定回环、固定隔离 MySQL 映射，已有模型 Key 或常见数据源覆盖环境变量时拒绝；stop 检查进程 ID 和启动时间，只停止清单拥有的进程，不删除卷。最终脚本检查端口监听，不构成完整服务健康证明。

首次 fixture 创建脚本因 PowerShell 对单行 SQL 结果索引错误，在数据库提交后未保存本地清单；已根据唯一标识核查并手动清理，`backend/target/phase534-first-cleanup.log` 显示用户及活动均为 0，随后修复并多次成功创建和清理。数据库提交与本地清单写入不是原子操作；如果异常导致清单缺失，应人工审计隔离库，不能盲目清理。合成账号密码只保存在临时忽略文件并在本轮清理后删除；使用者应限制本地文件访问。

## 联合演示与独立事实

浏览器 USER 登录后，普通用户访问 `/admin/dashboard` 被拒绝。合成活动 `DEMO 演示 · PulsePass 现场之夜` 使用 UTF-8 十六进制 SQL 写入，浏览器中文显示正确。活动列表含大量既有测试数据，本轮实际通过已知 ID 4120 进入详情，未通过逐页列表定位。演示购买 5079、取消、重新购买 5080，页面库存 3 → 2 → 3 → 2；刷新保留 Session，随后登出。管理员登录后 Dashboard 读取独立健康 UP、当前进程 created=2、业务 Hikari 采样，UTC `[2040-01-01T16:00,17:00)` 订单统计 CONFIRMED=1、CANCELLED=0。

Agent 正确场景经真实 Admin API、Orchestrator、ToolExecutor 和本地 Stub 得到 E01 CONFIRMED=1，`COMPLETE_VERIFIED_FINDINGS`，模型/工具调用 3/1、模拟 input/output/total 30/15/45；点击 E01 定位。受控错误声明为 9 时，页面显示 0 verified、1 rejected、`GROUNDING_VALIDATION_FAILED` 和 PARTIAL，证据仍为 1；这是两个受控声明，不是模型幻觉率。管理员登出后受限内容消失。Stub 为本地模拟器，不是外部模型。

`backend/target/phase534-sql.log`：Agent fixture 5078 CONFIRMED；购票 5079 CANCELLED、5080 CONFIRMED；票种 4963 总量 3、余量 2；本轮用户有 2 条 purchase_requests、2 个不同 Key；Agent 窗口 CONFIRMED=1。库存中间值来自浏览器，未在每一步独立采样 SQL。`backend/target/phase534-cleanup-final.log` 记录脚本清理完成；后续最终脚本 smoke 也创建并清理独立 fixture，最终本地 fixture/进程清单均不存在，隔离 MySQL 和 RabbitMQ healthy。最初联合演示的通用 `.local/phase534-backend.log` 被后续脚本 smoke 覆盖；浏览器动作记录及独立 SQL 仍可用，不能声称保留该次完整 HTTP 原始日志。后续启动脚本已改为逐 run 独立日志。

## P01–P12

| 项目 | 结论 |
| --- | --- |
| P01 | PASS：实际版本、迁移及隔离容器已核验。 |
| P02 | PASS WITH LIMITATIONS：最终脚本 smoke 通过；依赖已有隔离容器、账户及 Python bcrypt，非全新机器一键部署。 |
| P03 | PASS WITH LIMITATIONS：独立 fixture、所有权清理和 UTF-8 演示通过；数据库提交与本地清单不原子。 |
| P04 | PASS WITH LIMITATIONS：真实完整购票链路；直接以 fixture ID 打开详情，未做真实提交后断网。 |
| P05 | PASS：真实 Dashboard / Agent 本地闭环及 SQL。 |
| P06 | PASS：正确 1 和受控错误 9 对照，错误未被标为 VERIFIED。 |
| P07 | SCREENSHOTS_NOT_SAVED：浏览器实际页面操作已验证；演示后尝试重新连接页面以处理截图时浏览器工具超时，未取得可保存的截图文件，也没有 README 假引用。 |
| P08 | PASS：README 与最终架构文档。 |
| P09 | PASS WITH LIMITATIONS：逐项报告及本机路径存在性审计；被忽略原始日志可能随环境清理。 |
| P10 | PASS：本轮后端 207、前端 17、Python 9，均 0 失败。 |
| P11 | PASS WITH LIMITATIONS：忽略规则、未跟踪本地凭据和有限模式扫描通过；扫描不能证明不存在所有秘密。 |
| P12 | PASS：三个岗位简历版本、面试提纲、演示脚本和本审验。 |

`git check-ignore` 确认 node_modules、dist、target 日志和 `.local/llm.env.ps1` 被忽略；`git ls-files -- .local/llm.env.ps1` 无输出，未读取该文件。对前端源码/构建物、新脚本和交付文档做有限 Key/Authorization 模式扫描无匹配；不构成全面秘密审计。README 不包含截图或真实凭据。账户授权检查后仍有撤权竞态，Token 软预算和 90 秒名义预算不构成硬计费或端到端 SLA；无生产部署、真实 Benchmark 或真实业务数据外传授权。

后续可选工作：在另行授权和明确数据范围后补真实 Benchmark/模型兼容验证；改善截图持久化及真实网络中断演示。当前路线在本审验后结束，不自动进入新阶段。
