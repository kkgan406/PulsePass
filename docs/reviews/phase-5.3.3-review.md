# Phase 5.3.3 独立审验

## 基线与范围

起始 Git：分支 `feat/phase-5-llm-agent-orchestrator`，HEAD `f4b0d30`，工作区干净，无 remote；历史 `104e9c5` 已前进。没有改变后端可执行源码、测试或持久配置，也没有修改依赖 lockfile。新增管理端页面、Pinia 状态、API 类型及本地测试模拟器，修改统一请求超时、Session generation、Router 和导航。没有暂存、提交或推送。没有加载真实模型 API Key，真实外部模型请求数 **0**。Phase 5.2 / 5.2-R / 5.2-R2 仍为 INCOMPLETE，5.2-B 仍不准入。

## 管理员 API 契约

| 方法与路径 | 请求 / 返回 | 安全与错误 |
| --- | --- | --- |
| GET `/api/v1/auth/me` | 无请求体；`userId,username,role` | Session；200 / 401；用来复核前端身份。 |
| GET `/api/v1/admin/agent/tools` | 固定工具定义列表 | ADMIN；200 / 401 / 403；本页不需要调用它。 |
| POST `/api/v1/admin/agent/tools/execute` | `{"tool":"固定名称","arguments":{...}}`；`executionId,tool,status,observedAt,source,scope,data,limitations,errorCode` | ADMIN + CSRF；200（包含 OK/PARTIAL/UNAVAILABLE）、400、401、403、404、429、504、500。 |
| POST `/api/admin/agent/query` | 仅 `question`；`runId,status,stopReason,groundingStatus,generatedSummary,summaryVerified,verifiedFindings,rejectedFindingCount,hypotheses,recommendations,evidence,modelCalls,toolCalls,usage,elapsedMillis,limitations,errorCode` | ADMIN + CSRF；200 为运行结果而非必然成功；400、401、403、413、429、500、503。503 的 `AGENT_API_DISABLED` 映射为 DISABLED。 |

Agent Evidence 实际只含 `evidenceId,tool,status,observedAt,observation`，observation 可能包含 `scope,data`；DTO 不提供单独 source、每条 limitations 或逐轮时间线，前端不编造。请求超时 120 秒仅为浏览器等待上限，不是后端 SLA 或取消证明。敏感对象不进入 localStorage，也不直接 `v-html` 渲染模型文本。

## 本地浏览器与 SQL 证据

隔离 MySQL 的 `2040-01-01T16:00Z`–`17:00Z` 窗口开始时 SQL count=0（`backend/target/phase533-preflight.log`）。创建本轮 ADMIN、USER 和一笔合成 CONFIRMED 订单后，使用真实 Spring Boot、Vite、受控 Node HTTP Stub 和浏览器执行：USER 登录直接访问 `/admin/dashboard` 被导向 `/forbidden`；登出后 ADMIN 登录，Dashboard 显示真实只读健康 UP、JVM 累计 purchase counters、Hikari 瞬时值及 source/scope/observedAt。选择该 UTC 窗口后真实订单工具显示 CONFIRMED=1、CANCELLED=0，诊断工具返回 OK。UI 注明统计范围及非原子性。

实际浏览器通过 Agent HTTP API → 生产 `AgentOrchestrator` → 本地 Stub → 真实 `ToolExecutor` → `GroundedResponseValidator`。正确场景显示 `E01 currentStatusCounts.CONFIRMED = 1`、`COMPLETE_VERIFIED_FINDINGS`、模型调用 3、工具调用 1、Stub usage input/output/total=30/15/45；生成摘要明确标识未验证。点击 E01 后证据面板定位并高亮。受控错误场景 Stub 返回 9，UI 显示 0 项已验证、1 项拒绝及 `GROUNDING_VALIDATION_FAILED`，没有把 9 当事实。登出后页面回到登录页并清除受限结果。此为本地合成模拟，不证明 DeepSeek 真实结构化能力。

独立 SQL（`backend/target/phase533-truth.log`）确认窗口 CONFIRMED=1、总数 1、属于本轮 fixture 数 1。`backend/target/phase533-cleanup.log` 记录合成账号、活动和订单剩余数均为 0。浏览器中实际查看了证据面板截图，但未保存文件；不虚构截图路径。浏览器流程完成后新增了对无效 grounding 的 PARTIAL 状态及二次过滤防御，并执行了前端测试和构建；该小范围展示状态调整没有再次进行浏览器端到端运行。

## D01–D12

| 项目 | 结果与有限范围 |
| --- | --- |
| D01 | PASS：USER 浏览器拒绝、ADMIN 实际访问；Session 后端仍是权限权威。 |
| D02 | PASS：浏览器读取实际健康、购票和 Hikari 工具结果。 |
| D03 | PASS：累计/瞬时/当前状态语义、来源及缺失值；PARTIAL 与 null 通过测试。 |
| D04 | PASS：实际 UTC 窗口工具结果与独立 SQL 一致。 |
| D05 | PASS：实际 Agent API，独立请求和 CSRF。 |
| D06 | PASS：实际本地 Stub + Orchestrator + ToolExecutor + SQL 对账。 |
| D07 | PASS：浏览器正确与错误 finding 场景；未验证摘要分离。 |
| D08 | PASS：点击 E01 定位高亮，安全字段白名单；缺少的后端字段不伪造。 |
| D09 | PASS：浏览器显示实际调用数、状态和模拟 Token；null 不补零。 |
| D10 | PASS（有限）：401/403/429/503/网络及 Agent 状态由受控前端测试覆盖；不宣称生产故障全覆盖。 |
| D11 | PASS（有限）：登出及迟到响应清除由状态测试覆盖，实际浏览器登出；Vue 文本插值，无 `v-html`。未进行大型攻击审计。 |
| D12 | PASS WITH LIMITATIONS：真实浏览器核心链路、最终类型检查、17 项测试和构建通过；截图未保存。 |

## 命令与测试

Node `v24.21.0`、npm `11.19.0`。从 `frontend` 执行 `npm ci --offline --no-audit --no-fund` 首次因 Windows 沙箱目录 EPERM 失败（`phase533-ci.log`），使用正常授权重试退出 0（`phase533-ci-retry.log`）。`npm run typecheck`、`npm run test`、`npm run build` 的最终退出码均为 0；最终日志和测试数量见下方。浏览器实际启动 `node tools/local-agent-stub.mjs`、`npm run dev -- --port 5173 --strictPort` 和隔离后端 `spring-boot:run`（端口 18080）；日志分别为 `frontend/phase533-stub.log`、`frontend/phase533-dev.log`、`backend/target/phase533-app.log`。运行配置仅在测试进程环境中临时启用 LOCAL_DEMO，未改变后端持久配置。

后端源码、测试和持久配置与 `f4b0d30` 相同，因此 `backend/target/phase532-regression.log` 中历史 42 类 / 207 项通过仍是该后端候选的历史证据；它不是本轮新执行的 207 项结果。本轮没有重复完整后端回归。

最终 `npm run typecheck`、`npm run test`、`npm run build` 均退出 **0**，日志分别为 `frontend/phase533-typecheck-final2.log`、`frontend/phase533-test-final2.log`、`frontend/phase533-build-final2.log`；Vitest **17 tests / 5 files**，构建成功。最终测试包括 ADMIN/USER 分支、缺失与 PARTIAL、迟到响应、并发提交、无效 grounding 过滤及 401/403/429/503/网络状态。页面使用 Vue 插值安全显示文本；未进行大型浏览器 XSS 渗透测试。

结束时 `git diff --check` 退出 0，分支及 HEAD 不变；修改 `frontend/src/App.vue`、`api/http.ts`、`main.ts`、`stores/session.ts`，新增管理端组件、样式、测试、本地模拟器及两份文档。`git diff --stat` 不包含未跟踪文件。浏览器实验的前端、后端及 Stub 进程已停止，隔离 MySQL 与 RabbitMQ 容器报告 healthy。

**结论：PASS WITH LIMITATIONS。** 允许进入 Phase 5.3.4 本地项目演示及交付；不代表批准生产外部数据传输。真实 Benchmark、真实连续条件依赖决策和真实结构化模型输出仍未验证。截图未持久化；最终小范围状态过滤调整依靠单元测试及构建验证，未重新执行浏览器完整流程。浏览器超时不代表后端任务取消，授权复核之后仍有既有撤权竞态。
