# Phase 5.0-R3 最终候选独立审验

## Final Verdict：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。T01–T22 和 T24 在此前定义的本地隔离、有限验收范围内通过；T23 Prometheus Server 实际抓取为 NOT RUN。最终完整组合 144 项通过，候选源码和配置的测试前后哈希一致。允许进入 Phase 5.1，**仅限本地受控的只读 LLM Agent 开发**；不批准公网部署、自动处置或生产自主 Agent。

## 范围、基线和环境

起始分支 `feat/phase-5-readonly-agent-tools`、HEAD `0424eedfe2b85bdc985115f1ff54f1fcf8cee1f7`，工作区干净，remote 无输出。本轮没有更改生产代码、测试、Flyway 或构建配置。测试前清单 A 为 [phase-5.0-baseline-sha256.txt](phase-5.0-baseline-sha256.txt)，按路径 ordinal 排序，包含 `backend/src` 全部源码/测试及资源、Maven Wrapper、POM、`infra` 配置、`.env.example`、`.gitattributes` 共 108 文件，每行记录 SHA-256、大小和仓库相对路径。排除 target、动态日志、真实凭据和审验文档；文档在测试后更新，不属于可执行候选。测试后同一脚本生成 B：`backend/target/phase50r3-manifest-b.txt`；A、B 文件 SHA-256 均为 `964e33f5aef39846c761cd3b8afb0230e3644e7a12d0655619aae5cf222a4a87`，比较退出 0。脚本 `backend/target/phase50r3-manifest.ps1` 使用 `Get-FileHash` 和文件大小，保留在忽略的 target 中；不代表 Git commit 或发布。

实际环境：Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Spring Security 6.5.6、Micrometer 1.15.5、Docker Client/Server 29.9.2、Compose 5.6.1。隔离测试 MySQL `pulsepass-phase11-test-mysql-1` 映射 127.0.0.1:3308，实际 SQL 返回 MySQL 8.4.7 和 `pulsepass_test`；benchmark MySQL 3309、隔离 RabbitMQ 5673 均为已有实验服务。原正式默认数据源配置指向 3307；最终测试通过 TEST_DB 指向隔离 3308，BENCH_DB 指向隔离 3309，不把隔离实验当作正式生产环境。本轮独立 SQL 以 `pulsepass_p5_ro@%` 连接，角色 NONE，实际 GRANT 仅 USAGE 与 `pulsepass_test.orders` 的 SELECT；该隔离账户的配置和权限不自动证明其他部署环境。

## 最终架构及历史证据适用性

源码检查确认：注册表固定五个只读 Tool；Session 和 CSRF 保留，Executor 在接收及任务开始前检查当前账号，工作线程不继承 SecurityContext，过期任务在调用数据服务前终止。只读池要求独立用户名及与业务库相同的配置 URL；没有配置时返回不可用，不回退写账户。订单 SQL 固定并使用时间绑定参数；数值型 MySQL 超时提示仅由受控配置和剩余预算生成。执行器使用固定 worker、有限队列和 AbortPolicy；诊断复用同一截止时间并发布事实快照。Meter 使用 find 而非创建缺失值，业务池以实际 pool 标签筛选。输入白名单不提供任意 SQL、Shell、URL、反射或模型 API；日志字段和标签有限。

`git diff --name-status b6d0aca HEAD -- backend/src/main/java/com/pulsepass/purchase backend/src/main/java/com/pulsepass/order backend/src/main/resources/db/migration backend/pom.xml backend/src/main/resources/application.yml` 无输出：Phase 4.4 后正式购买、订单事务、Flyway 历史、依赖和原数据源配置未变。Redis Shadow 与 RabbitMQ Outbox 仍为实验，未接入正式购票。代码搜索发现原有 `LocalAccountProvisioner` 是独立本地账号配置工具，具有明确的固定写入 SQL，并不是 Agent Tool 或动态执行入口；不能将整个项目描述为没有写操作。

历史日志 `backend/target/phase44-final.log`、`phase50-combined-final.log`、`phase50r1-combined-final.log`、`phase50r2-combined-last.log` 均存在；分别为当时 73、83、127、144 项，不能作为本轮结果。R1 的初始健康/指标实现经 `0424eed` 加入执行前账号复核及诊断快照说明，故本轮对受影响场景执行当前测试；R2 后无生产/测试代码提交，且本轮冻结清单一致。历史日志没有事后可验证的测试前源码哈希，因此历史适用性依据版本变更检查、现有测试源码及本轮重新执行，而非声称历史日志本身具有密码学绑定。

## T01–T24 最终矩阵

表中 R1、R2 分别指 [R1 审验](phase-5.0-R1-review.md)、[R2 审验](phase-5.0-R2-review.md)；原始日志分别为 `backend/target/phase50r1-combined-final.log`、`backend/target/phase50r2-combined-last.log`。5.0 指 [初始审验](phase-5.0-review.md) 及 `backend/target/phase50-combined-final.log`。本轮所有“复验”均来自 `backend/target/phase50r3-combined-final.log`，不将 MockMvc 或模拟测试称为真实网络故障。

| ID / 验收 | 历史证据、后续变更及本轮覆盖 | 最终状态与限制 |
|---|---|---|
| T01 注册白名单 | 5.0 `ToolFrameworkTest`；R1 改配置，R2 改 Executor 授权，注册表语义未变；本轮 `ToolFrameworkTest` 和 `AgentToolHttpIT` 复验五项及重复拒绝。 | PASS |
| T02 健康 | 5.0 原业务池健康语义被 R1 独立只读探测替换；本轮 `AgentToolHttpIT` 验证真实数据库 UP，`AgentReliabilityHttpIT` 验证失败语义。 | PASS；独立连接路径可用不等于业务池可用 |
| T03 购票指标 | R1 五种真实 HTTP 增量及 MySQL 代理证据；R2 未改计数读取，本轮 `ObservabilityHttpIT`、`PurchaseIdempotencyHttpIT` 重跑。 | PASS；提交断连测试使用 MockMvc 与真实 MySQL 代理 |
| T04 Hikari | R1 注册只读池 tracker 并验证双池标签；R2 未改 pool 读取，本轮 `AgentPoolMetricsIT` 复验两真实池。 | PASS；非原子瞬时值 |
| T05 订单统计 | R1 隔离 SQL、UTC/边界和真实取消对账；R2 改综合快照而非固定 SQL，本轮 `AgentToolHttpIT` 复验。 | PASS；大表成本未研究 |
| T06 确定性诊断 | R1 规则及真实业务观察、R2 真实池压力和路径故障；R2 最后修改仅补未观测来源说明，本轮 `OperationalDiagnosticServiceTest`、`AgentReliabilityHttpIT` 复验。 | PASS；不从池压力断言死锁 |
| T07 匿名拒绝 | R2 真实 HTTP 列表与带有效 CSRF 的执行拒绝；本轮 `AgentToolHttpIT` 重跑，R2 后安全代码未变。 | PASS |
| T08 USER/伪造身份 | R2 真实 USER 及伪造 Header 拒绝；本轮 `AgentToolHttpIT` 重跑。 | PASS |
| T09 ADMIN/CSRF | 5.0、R2 真实 HTTP 管理员、缺失及错误 CSRF；本轮 `AgentToolHttpIT` 重跑。 | PASS |
| T10 内部授权与撤权 | R2 增加第二阶段账号复核；本轮 `AgentAuthorizationIT` 真实账号、排队停用/降权及过期验证。 | PASS；执行开始后撤权仍有竞态 |
| T11 参数 | R1 强类型与非法输入矩阵；R2 未改解析器，本轮 `AgentArgumentContractTest`、`AgentToolHttpIT` 重跑。 | PASS；有限代表性输入 |
| T12 限制 | R1 默认及非默认窗口、请求、分块和结构化响应边界；本轮 `AgentHardeningTest`、`AgentToolHttpIT` 重跑。 | PASS；响应超限使用测试专用组件 |
| T13 故障恢复 | R2 路径代理和隔离 MySQL 实际停止/启动；本轮 `AgentReliabilityHttpIT` 重跑。 | PASS；停库最终 403，认证等待约 30 秒 |
| T14 缺失指标 | R1 空、部分、NaN、正负 Infinity、负值和错误标签测试；R2 未改 Gauge 读取，本轮 `AgentMetricsContractTest` 重跑。 | PASS；非法 Gauge 为测试注入 |
| T15 历史语义 | R1 真实 HTTP 拒绝历史字段并标注进程范围；本轮 `AgentToolHttpIT` 和 `ObservabilityHttpIT` 重跑。 | PASS；无历史时间序列 |
| T16 部分证据 | R2 截止时间和不可变快照，真实连接获取阻塞；本轮 `AgentReliabilityHttpIT`、`AgentHardeningTest` 重跑。 | PASS；受阻数据源为测试代理/池配置 |
| T17 超时回收 | R2 三轮并发真实 JDBC、服务端 processlist 和池/worker 回收；本轮 `AgentConcurrentResourceIT` 重跑。 | PASS；有限单机和自身账户可见范围 |
| T18 执行器 | R2 饱和、过期、恢复及过载期间真实购票；本轮 `AgentHardeningTest`、`AgentAuthorizationIT`、`AgentReliabilityHttpIT` 重跑。 | PASS；不代表生产吞吐保证 |
| T19 注入拒绝 | R1 固定执行路径及字段白名单；R2 改授权不改解析，本轮 `AgentArgumentContractTest`、`AgentToolHttpIT` 重跑。 | PASS；有限输入矩阵 |
| T20 日志/MDC | R2 真实 HTTP 哨兵、真实错误密码、模拟 JDBC 异常和同 worker 超时复用；本轮对应 `AgentReliabilityHttpIT`、`AgentConcurrentResourceIT`、`AgentHardeningTest` 重跑。 | PASS；不穷尽第三方依赖日志 |
| T21 业务不变量 | R2 独立七表完整行摘要、40 次并发和实际只读身份；本轮 `AgentReliabilityHttpIT` 重跑。 | PASS；仅该隔离无并发业务写入窗口 |
| T22 双 JVM | R2 对真实两个 JVM 和重启进行 Tool 指标验证；R2 授权已纳入该测试，本轮 `ObservabilityHttpIT` 重跑。 | PASS；非多实例聚合能力 |
| T23 Prometheus | Phase 4.4 O21 和 R2 均 NOT RUN；本轮检查本地镜像和安全配置，没有独立抓取身份，未启动 Server。 | **NOT RUN**；没有 Target UP 或样本证据 |
| T24 全回归 | Phase 4.4 原 73 项覆盖及 5.0/R/R1/R2 类均在本轮 25 类范围内执行。 | PASS；本轮 144 项、0 失败/错误/跳过 |

本轮重验的真实样本：两阶段授权的排队停用、降权均 FORBIDDEN，过期为 TIMEOUT，订单读取入口调用数为 0；三轮慢查询各有 2 个 worker、1 个排队任务、2 条服务端标记查询，结束后查询、worker、队列和池均恢复，过程为约 1 秒 JDBC timeout 和有限 10 秒恢复窗口。独立七表摘要的 40 次 HTTP Tool 调用均 200/OK，前后均为 `e9b5e42b640ee5444a803eee595b52730201633aabffbb0a4314d6c7c9761c2f`。隔离 MySQL 实际停启退出 0；认证阶段最终 HTTP 403、约 30026ms，重新启动后同一应用登录和查询恢复。真实双 JVM 的 A PID 36556、B PID 18808、重启 A PID 44212，A created 从 1 到 0，B 保持 1，数据库订单为 2。证据限于各测试指定的本地隔离条件。

## Prometheus 状态

`docker images` 的本地镜像列表没有 Prometheus 镜像，当前安全配置也没有非 ADMIN 的独立抓取身份。本轮未拉取镜像、未新建身份或放宽 Actuator 权限，未启动 Prometheus Server，因此没有抓取验证可判成功或失败；T23 真实状态为 NOT RUN。Spring 的 `/actuator/prometheus` 格式输出、历史 ADMIN HTTP 访问或数秒数据均不构成 Server 采样、Target UP 或 30 分钟历史。没有引入 Prometheus 相关安全改动。

## 本轮命令、回归与证据

使用仓库 Temurin 21、Maven Wrapper 和 `F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml`，以忽略的本地文件向环境注入隔离 TEST_DB、BENCH_DB、Broker 与只读凭据，不输出密码。实际完整命令为：

```powershell
.\mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0，**Tests run: 144, Failures: 0, Errors: 0, Skipped: 0**；原始输出 `backend/target/phase50r3-combined-final.log`，XML/文本报告 `backend/target/surefire-reports`。复验按各类现有测试配置运行，无人为增加跳过；隔离故障测试实际重启专用 MySQL 和 RabbitMQ 容器，没有删除卷。Docker 版本/容器检查和隔离 MySQL 版本、账号/GRANT 查询均退出 0。此前 R1 的指标缺失和 R2 的停库断言失败及修复仍记录在对应原始日志和审验中；本轮完整组合未发生失败重试。

回归结束后 `docker ps` 再次确认 `pulsepass-phase11-test-mysql-1` 和 `pulsepass-phase43-mq-rabbitmq-1` 均为 healthy，命令退出 0。最终未跟踪文件分别检查行尾空白，定向凭据模式搜索无命中；这不是对所有可能秘密形式的穷尽扫描。

## 已知限制及准入

完整 MySQL 故障时账号复核可能等待约 30 秒；Tool deadline 不覆盖完整 HTTP 生命周期，授权依赖不可用时最终可能返回 403；Tool 已开始执行后撤权仍有竞态。订单聚合的大表成本、生产级多实例认证/Session、MySQL 主从切换、长期生产规模稳定性和第三方日志所有潜在泄漏形式未完成验证。没有生产级自动处置，也不能宣称生产高可用或严格端到端 SLA。T23 缺失是本次 PASS WITH LIMITATIONS 的唯一未运行验收，不为之扩展现有认证边界。

结束时分支及 HEAD 不变，无 remote；仅修改 `docs/26-readonly-agent-tools.md`，新增本审验和候选清单，未暂存或提交。候选源码/测试/运行配置在最后一次完整测试后没有变化。建议提交信息 `test: finalize read-only agent tool admission review`；未执行 git add、commit、push、merge、rebase 或 tag。
