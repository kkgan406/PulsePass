# Phase 5.0-R1 数据语义与契约审验

## 结论与范围

2026-11-24，Asia/Shanghai。本轮九项中，T03、T04、T05、T11、T12、T14、T15、T19 的本轮数据与契约范围 **PASS**；T06 的规则及数据子项 PASS，但原整体验收仍为 **PARTIAL**，真实连接池耗尽及并发故障由 R2 完成。R1 的数据语义与固定契约工作已完成，不能据此宣布整个 Phase 5.0 PASS 或进入 Phase 5.1。上轮 [R 审验](phase-5.0-R-review.md) 和先前失败证据均保留。

起始分支 `feat/phase-5-readonly-agent-tools`、HEAD `d059726`，存在上轮 R 的未提交修改及三个未跟踪文件，已继承；无 remote。环境实际检查：Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Boot 3.5.7、Security 6.5.6、Micrometer 1.15.5；容器 `pulsepass-phase11-test-mysql-1` healthy，镜像及 SQL 版本 8.4.7，隔离 `pulsepass_test` 位于本地 3308。只读账户及凭据来自本地忽略文件，没有将密码输出到报告或 Git。

本轮新增 `AgentPoolMetricsIT`、`AgentMetricsContractTest`、`AgentArgumentContractTest`；扩展 `AgentToolHttpIT`、`ObservabilityHttpIT`、`OperationalDiagnosticServiceTest`、`AgentHardeningTest`、`PurchaseIdempotencyHttpIT`；最小生产修复在 `AgentToolConfiguration` 给手工创建的只读 Hikari 池注册 Micrometer tracker；更新 `docs/26-readonly-agent-tools.md` 并新增本文件。上轮其他未提交文件仍保留。

## T03 真实购票与计数

同一进程内通过真实网络 HTTP 调用购票和管理员 Tool，隔离 MySQL 中确认一条 CONFIRMED 订单及库存为 0。以下是一次运行的进程基线和实际增量（最终日志中 `PHASE50R1 COUNTER`）。现有业务 API 不返回独立业务码，409 的 `error` 文本在测试中精确核对。

| 场景 | HTTP / error | 字段 | before | after | delta | expected | 结果 |
|---|---|---|---:|---:|---:|---:|---|
| 首次成功 | 201 / 无错误 | created | 0 | 1 | 1 | 1 | PASS |
| 同键重放 | 201 / 返回原快照 | replay | 0 | 1 | 1 | 1 | PASS；created 不变 |
| 同键不同参数 | 409 / Idempotency key parameters differ | key_conflict | 0 | 1 | 1 | 1 | PASS |
| 已有有效订单 | 409 / Active order already exists | active_order | 0 | 1 | 1 | 1 | PASS |
| 售罄 | 409 / Sold out | sold_out | 0 | 1 | 1 | 1 | PASS |

现有 `PurchaseIdempotencyHttpIT.actualHttpCommitResponseLossAndPreCommitDisconnect` 使用真实隔离 MySQL 和受控 socket 代理，分别复现提交成功响应丢失及提交前断连；购票入口是 **MockMvc**，不是外部网络 HTTP。当前运行中前者 recovered 增 1、后者 unknown 增 1，created 均不增；新增断言比较 Tool 使用的共享读取服务与 Meter 的 unknown/recovered 值，输出 `PHASE50R1 PROXY_TOOL`。恢复分支 Tool 读取 unknown=0、recovered=1；随后断连分支 unknown=1、recovered=1。不能把这些分类相加当作订单或 HTTP 总数。

## T04 与 T14：两池及非法 Gauge

测试先于修复执行：`phase50r1-first.log` 退出 1，真实只读池缺少 `hikaricp.connections.active`。源码显示业务池由 Spring 自动监测，手工构造的只读池没有 tracker；本轮只添加 Micrometer tracker。修复后真实上下文持有两个连接，逐字段读取 Gauge 和 Tool 值，样本如下；不同字段非原子采样：

| 字段 | 业务池 `HikariPool-2` | 只读池 `PulsePassAgentReadOnly` |
|---|---:|---:|
| active | 1 | 1 |
| idle | 9 | 0 |
| pending | 0 | 0 |
| max | 10 | 2 |
| total | 10 | 1 |

两个真实池的 Micrometer 标签均为 `pool=<上表名称>`；Tool 按业务池标签返回各字段，total 对应 `hikaricp.connections`。测试有界持有连接，不通过人造 Gauge 冒充第二个真实池。名称是本次进程实际值，不保证下次相同。

`AgentMetricsContractTest` 使用 **测试注入** 的 Gauge：全部正常返回 OK；单字段缺失、NaN、正/负 Infinity、负数和错误 pool 标签均返回 PARTIAL 且相应值为 null；多字段缺失 PARTIAL；全部缺失 UNAVAILABLE 且全部为 null。测试检查读取未额外创建 meter。未将模拟 Gauge 当作真实运行故障。

## T05：订单范围与 SQL

隔离样本基于 `DATETIME(3)` 的毫秒精度，构造 `from-1ms`、`from`、窗口内 `+500ms`、`to-1ms` 和 `to` 五条订单，时间窗口为 `[2040-01-01T12:00:00Z, 2040-01-01T12:00:01Z)`。独立业务数据源 SQL 对比全部实际允许状态 CONFIRMED、CANCELLED 及总数；窗口内样本 3 条，初始 Tool 和 SQL 均为 CONFIRMED=2、CANCELLED=1。真实 HTTP 以订单所有者取消窗口内一单后 Tool 分别减 1、增 1；这表示查询时的当前状态，不是窗口内取消动作计数。另比较空窗口与 SQL；测试在隔离库清理其专属数据。

真实 HTTP 验证默认 24h 恰好接受、多 1ms 拒绝；独立 Spring 测试上下文将 `order-max-window` 设为 2h，实际注册 Tool 的解析恰好接受 2h、多 1ms 拒绝。R1 当前 EXPLAIN 时订单表 85 行，type=ALL、key=NULL、估算 85 行、Using where; Using temporary；已有 `(user_id,created_at)` 但无全局 created_at 首列索引。未做大表基准或修改正式迁移，因此不能推广样本性能结论。

## T06：确定性规则及证据

| 情况 / 规则 | 本轮数据及规则证据 | 整体限制 |
|---|---|---|
| 正常快照 | Mockito 数据源及完整测试 Gauge：OK、无发现 | 模拟 |
| 数据库探测不可用 | 真实隔离 MySQL 路径代理断开，诊断 PARTIAL；探测结果 UNKNOWN | 是路径故障，非数据库进程停机 |
| `MYSQL_DOWN` | 连接 `isValid` 返回 false 的模拟规则测试 | 非真实数据库停机 |
| `POOL_SATURATED_WITH_WAITERS` | 固定 Gauge 输入模拟 active=max、pending>0，检查规则引用 | 真实池耗尽及并发故障交 R2 |
| `SOLD_OUT_SINCE_START`、`REPLAY_SINCE_START` | 真实 HTTP 业务事件后调用诊断，引用执行 ID、来源、时间、实际值与对应 fact 一致 | 累计事件不能说明当前库存 |
| `EVIDENCE_INCOMPLETE`、部分/无证据 | 缺失 Gauge 与无数据源的模拟；无可用证据 UNAVAILABLE | 全部网络故障组合未覆盖 |

每个测试发现检查 executionId、source、observedAt、value；真实售罄和重放还核对引用 fact 的对应字段。Hypotheses 不被包装为确定根因；连接池压力不声称行锁或死锁。规则和数据子项 PASS，原 T06 的真实压力故障总体 PARTIAL。

## T11、T12、T15、T19：输入输出契约

所有五个注册 Tool 的合法参数均经真实注册表解析；参数化测试覆盖 null、数组、未知字段、缺少参数、时间类型错误、非法/相等/逆序时间、SQL 时间注入、shell、URL、className、methodName、嵌套执行结构和历史参数。对拒绝路径使用 Mockito 数据源断言零交互；代表性未知 Tool、重复字段、非法 JSON、类型和注入也经真实 HTTP。测试不是对无限载荷的穷举。执行路径仅固定白名单和强类型参数，订单 SQL 的时间值为绑定参数；MySQL 执行时限提示中的数字来自受控配置与剩余预算，非用户 SQL。没有通用 SQL、Shell、URL 或反射调用工具。

默认 8192 字节请求恰好上限与多一字节由测试专用 Tool 和 Mock servlet 验证；非默认 1024 字节的恰好上限、超限及分块超限经真实 HTTP 验证。响应超限采用测试专用大定义和 Mock servlet，返回完整可解析 `RESPONSE_TOO_LARGE` JSON；正常真实 HTTP 响应检查在默认响应上限内。不是截断 JSON，也没有将 Fake Tool 注册到生产环境。

`get_purchase_metrics` 的真实响应 source 为 `micrometer:pulsepass.purchase.results`、scope 为 `current_process_since_start`、observedAt 可解析为 UTC Instant，limitations 明确没有历史窗口；不包含伪造 p95 或速率。真实 HTTP 对 `window`、`duration`、`last30Minutes`、`from`、`to` 等未定义参数返回 400。

## 实际测试与失败过程

在 `backend` 以仓库 Temurin JDK 和 `-gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml`、`-B -ntp -o` 运行 Maven Wrapper；隔离 TEST_DB、BENCH_DB、Broker 与只读凭据从本地忽略文件注入。`phase50r1-first.log` 退出 1：真实只读池 Gauge 缺失；注册 tracker 后，`phase50r1-targeted-second.log` 退出 1：旧权限测试错误假设其他测试之前没有工具 meter，已改为比较拒绝前后的计数而不降低安全断言。`phase50r1-targeted-third.log` 36 项通过。

`phase50r1-combined-final.log` 使用 `-Dtest=AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`，退出 0，**127 项、0 failures、0 errors、0 skipped**。这包括上轮完整类范围及本轮新增类和参数化用例；不是将历史 90 和 6 相加。

完整组合后将订单状态变更从测试 SQL 更新改为真实取消 HTTP，并增加真实响应字节长度及真实 HTTP 类型错误断言；最终 `-Dtest=AgentToolHttpIT` 重跑退出 0、2 项通过，日志 `phase50r1-http-final.log`，先前取消验证另见 `phase50r1-cancellation-final.log`。因此完整组合中的该测试是修改前版本，最新版本已单独通过；没有声称修改后的全部类又完整重跑。此前 `phase50r1-targeted-final.log` 6 项通过，包含代理故障及错误文本/证据关联断言。原始日志均位于 `backend/target`，Surefire 报告位于 `backend/target/surefire-reports`，局部重跑可能覆盖对应 XML；完整范围以组合日志为准。

结束时保留上轮 R 全部未提交内容，本轮新增代码和测试均未暂存；无 commit、push、merge、rebase 或 tag。R2 的撤权、真实并发压力、长期回收、日志哨兵和并发不变量审计，以及最终 Prometheus 准入仍未解决。
