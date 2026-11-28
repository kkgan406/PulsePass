# Phase 5.3.2 独立审验

## 基线与范围

起始分支 `feat/phase-5-llm-agent-orchestrator`，HEAD `104e9c5`，工作区干净；与任务给出的历史 `270aaa9` 不同。无 remote。历史 5.2、5.2-R、5.2-R2 的 INCOMPLETE 结论保留，历史 5.3.1 的 206 测试不是本轮结果。没有加载模型 API Key 或请求外部模型。

新增 `frontend/` 的 Vue 应用及 `docs/32-frontend-ticketing-application.md`；`.gitignore` 忽略依赖和构建产物。后端仅补充两个前端必需的只读接口：`GET /api/v1/auth/me` 取可信 Session 的 userId、username、role；`GET /api/v1/orders?page=0` 按可信 userId 查询自己的订单（50 条/页，page 0–10000）。前者不接受客户端身份，后者即使传入 userId 参数也不用于查询。交易、库存、幂等服务及 CSRF 策略未改动。`CurrentUserOrdersIT` 使用两个真实隔离用户和订单验证所有权、分页边界和停用账号。

## 实际 API 契约

| 方法及路径 | 请求和响应 | 安全 / 状态 |
| --- | --- | --- |
| GET `/api/v1/auth/csrf` | 返回 `token,headerName` | 匿名可用；200；写请求使用返回的 header。 |
| POST `/api/v1/auth/login` | 表单 `username,password` | 需要 CSRF；成功 204，失败 401，Session ID 轮换。 |
| POST `/api/v1/auth/logout` | 无请求体 | Session 和 CSRF；204。 |
| GET `/api/v1/auth/me` | `userId,username,role` | Session；200 / 401。 |
| GET `/api/v1/activities?page=&pageSize=` | `id,name,startsAt,saleStartsAt,saleEndsAt,status` 数组 | 公开；200，参数错误 400。 |
| GET `/api/v1/activities/{id}` | 同活动字段 | 公开；200 / 400 / 404。 |
| GET `/api/v1/activities/{id}/ticket-types` | `id,activityId,name,price,status,total,available` 数组 | 公开；200 / 404。 |
| POST `/api/v1/purchases` | JSON `userId,ticketTypeId`；Header `Idempotency-Key`；返回订单 | Session + CSRF，身份必须匹配；201，400，401，409，503。 |
| GET `/api/v1/orders?page=` | 当前 Session 的订单数组：`orderId,activityId,ticketTypeId,userId,status,priceSnapshot,createdAt` | Session；200 / 400 / 401。 |
| GET `/api/v1/orders/{id}` | 同订单字段 | Session；200 / 401 / 403 `ORDER_FORBIDDEN` / 404。 |
| POST `/api/v1/orders/{id}/cancel` | JSON `userId`；返回当前订单 | Session + CSRF；200 / 401 / 403 `ORDER_FORBIDDEN` / 404 / 409。 |

错误体为 `{"error":"..."}`；购票 409 实际包括 `Sold out`、`Active order already exists`、`Idempotency key parameters differ`、`Not on sale` 和 `Outside sale window`。取消 409 包括 `ORDER_ALREADY_CANCELLED`、`ORDER_STATE_CONFLICT`、`CANCELLATION_DEADLINE_PASSED`。购票 503 的实际消息为 `Purchase result unknown; retry with the same Idempotency-Key`。前端不将未知结果当失败或成功；403 不自动清除 Session。

## 实际本地实验

Node `v24.21.0`、npm `11.19.0`；依赖固定在 `frontend/package-lock.json`（Vue 3.5.17、Vite 6.3.5、Pinia 2.3.1、Vue Router 4.5.1、TypeScript 5.8.3、Vitest 3.2.4）。`npm install --no-audit --no-fund` 与 `npm ci --no-audit --no-fund` 均退出 0。首轮 typecheck 与 build 失败，分别因为单行 Vue 脚本解析错误和错误 CSS data URL 导入，修复后复验通过。原始日志位于 `frontend/phase532-*.log`（被 Git 忽略）。

使用实际 Spring Boot（回环 18080）和 Vite（回环 5173）及隔离 MySQL，浏览器完成：登录 → 活动列表 → 直接进入本轮合成活动详情 → 购票订单 4901 → 订单列表 → 确认取消 → 重新购票订单 4902 → 刷新页面保持 Session → 登出。第一次购票前显示余票 3，成功后 2，取消后 3，第二次成功后 2；订单页显示 4901 CANCELLED 和 4902 CONFIRMED。`backend/target/phase532-app-18080.log` 的对应请求记录包含登录 POST 204、两次购买 POST 201、取消 POST 200 和登出 POST 204；日志仅有方法及状态，不含 URL 或敏感 header。浏览器操作和 SQL 时间顺序用于关联这些记录，未单独保存 HAR。

独立 SQL 对账 `backend/target/phase532-sql-before-cleanup.log`：订单 4901 CANCELLED、4902 CONFIRMED，票种 4798 库存 total=3、available=2；`purchase_requests` 两行且 `COUNT(DISTINCT request_id)=2`，证明两次新业务意图使用不同 Key。库存中间值来自浏览器实际页面；本轮没有在每一步另取 SQL 快照。同键未知结果重试通过 Vitest 受控故障测试验证，未在真实 HTTP 中人为制造提交后超时。仅清理本轮创建的账号、活动、票种、库存、订单及幂等记录；`backend/target/phase532-fixture-cleanup.log` 对应计数全为 0。

首次测试 fixture 的中文名称经本地 SQL 管道导入发生字符编码错误，详情页显示乱码；这是合成数据导入问题，不是写死假数据。随后用明确标记 `DEMO` 的 ASCII 合成活动重新运行最终页面：订单 4988 取消、4989 确认，余票再次观察到 3 → 2 → 3 → 2；独立 SQL 确认最终 2/3、两笔请求两个 Key，见 `backend/target/phase532-final-sql-before-cleanup.log`；`backend/target/phase532-final-fixture-cleanup.log` 中四项剩余均为 0。该次在订单页面实际查看了浏览器截图，但截图未保存到仓库，因此无截图路径；不以生成图片代替浏览器页面。列表中原有隔离测试数据较多，两次合成活动均通过已知测试 ID 直接打开，而非翻页定位。最后一次浏览器实验后仅调整通用网络错误措辞，并重新执行前端检查；该措辞没有再次通过真实断网场景验证。

## F01–F12

| 项目 | 结果 |
| --- | --- |
| F01 | PASS：npm ci、实际 Vite 启动和 build。 |
| F02 | PASS：上述真实契约，补充两个只读接口。 |
| F03 | PASS：实际登录、刷新恢复和登出。 |
| F04 | PASS：实际 CSRF，401/403 区分及现有安全回归。 |
| F05 | PASS：真实活动、票种和库存读取。 |
| F06 | PASS：两次新意图真实购票，SQL 两个不同 Key。 |
| F07 | PASS（有限）：未知结果和相同 Key 重试由受控单元测试验证，跨刷新不保留。 |
| F08 | PASS：Session 绑定订单列表，两个用户隔离测试。 |
| F09 | PASS：实际取消、刷新、返还及新意图购票。 |
| F10 | PASS：最终 typecheck、7 项 Vitest 测试及生产构建均退出 0。 |
| F11 | PASS WITH LIMITATIONS：浏览器核心链路通过；未保存截图，活动通过已知 ID 进入，未做真实网络中断重试实验。 |
| F12 | PASS：新增接口权限测试和完整后端回归通过。 |

新增接口不改变现有 Session/CSRF/交易语义；仍依赖浏览器时间预判取消按钮，服务器才是最终权威。真实外部模型请求数：0。Phase 5.2-B 仍不准入。

## 命令、退出码和结束状态

从 `frontend/` 执行 `npm ci --no-audit --no-fund`、`npm run typecheck`、`npm run test`、`npm run build` 均退出 **0**。最终日志分别为 `phase532-ci.log`、`phase532-typecheck-verified.log`、`phase532-test-verified.log`、`phase532-build-verified.log`；最终 Vitest 为 **7 tests / 4 files**，构建输出 `dist/index.html`、CSS 和 JS。日志及构建输出被 Git 忽略。

从 `backend/`、使用 Java 21 和隔离 TEST_DB、BENCH_DB、PHASE5_RO、PHASE43_RABBIT 环境执行新增接口定向测试，退出 **0**，1 test，`target/phase532-targeted.log`。完整回归使用以下命令，退出 **0**，**207 tests，0 failures，0 errors，0 skipped**，`target/phase532-regression.log`；本轮实际运行，包含之前 41 类及新增 `CurrentUserOrdersIT`，排除真实付费测试：

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=CurrentUserOrdersIT,AdminAgentApiIT,AdminAgentBoundaryTest,CampaignJournalTest,EvaluationBenchmarkIT,EvaluationSafetyGateTest,RealRequestBudgetTest,EvaluationStrategiesIT,EvaluationGroundingTest,GroundedResponseValidatorTest,TokenBudgetTrackerTest,MultiRoundAgentIT,ResponseDiagnosticsTest,SingleRoundToolCallingIT,ToolCallingContractsTest,LlmClientHttpIT,LlmClientPropertiesTest,AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

起初 Docker Desktop 未运行，启动已有安装及隔离容器后继续；原 8080 端口冲突，本轮应用使用 18080 和 Vite 本地代理。实验后前后端进程已停止；隔离测试及基准 MySQL 和 RabbitMQ 均报告 healthy。`git diff --check` 退出 0；结束时 `.gitignore`、订单 Controller/Repository 和 SecurityConfiguration 修改，当前用户 Controller、后端测试、`frontend/` 和两份文档未跟踪；没有暂存、提交、推送或重置。`git diff --stat` 不包含未跟踪文件。

**最终结论：PASS WITH LIMITATIONS。** 可以进入 Phase 5.3.3 智能运营管理端开发；浏览器截图未持久化、结果未知的真实断网重试未实验、待确认意图不跨刷新保存，以及本地时钟预判取消截止时间是明确限制。本轮没有生产部署或外部模型请求。
