# Phase 5.0-R 独立审验

## Final Verdict：FAIL

2026-11-24，Asia/Shanghai。已实施配置化、诊断证据快照、独立健康探测及部分安全和真实故障测试；但 T01–T24 中仍有核心 PARTIAL，不能进入 Phase 5.1。T23 Prometheus 为 NOT RUN。上一轮 [Phase 5.0 审验](phase-5.0-review.md) 的 FAIL、PARTIAL 和 NOT RUN 均保留，未追溯改写。

## 基线、环境与变更

起始工作区干净，分支 `feat/phase-5-readonly-agent-tools`，HEAD `d059726`，无 remote；用户已在本轮前提交 Phase 5.0。执行 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`、`git diff --stat` 和 `git ls-files --others --exclude-standard`。本轮无暂存、提交、推送或破坏性 Git 操作。

Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Security 6.5.6、Micrometer 1.15.5、Docker Client/Server 29.9.2、Compose 5.6.1。`docker ps` 和 `docker inspect` 退出 0，隔离 `pulsepass-phase11-test-mysql-1` 使用 `mysql:8.4.7`，healthy，127.0.0.1:3308；实际 SQL 返回 MySQL 8.4.7、`pulsepass_test`。Maven 使用 `F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml` 和现有缓存。

修改 `AgentToolConfiguration`、`AgentToolController`、`OperationalDiagnosticService`、`ToolArgumentValidator`、`ToolContext`、`ToolExecutor`、`AgentToolHttpIT`、`ObservabilityHttpIT`、`OperationalDiagnosticServiceTest`、`ReadOnlyDatabaseIT` 和 `docs/26-readonly-agent-tools.md`。新增未跟踪 `AgentToolProperties.java`、`AgentHardeningTest.java` 和本审验；`git diff --stat` 不包括未跟踪文件。

## R1–R6 发现

- R1 部分完成：限额配置化、有范围和交叉验证；单测绑定 workers=1、queue=3、窗口 2h、请求 1024，真实 HTTP 1025 字节和分块 1025 字节均 413。诊断已保存不可变事实列表快照；Fake Tool 在外层超时后返回 PARTIAL，迟到任务没有修改该快照。全成功、部分故障和外层超时有测试，尚未覆盖所有总预算和并发边界。HTTP 安全过滤器和读取请求发生在执行器预算之前；身份校验本身可能等待业务数据源，不能宣称整个 HTTP 调用受到工具 deadline 的严格上限。
- R2 部分完成：真实匿名带 CSRF 执行 401，USER 带伪造 X-Role 和有效 CSRF 执行 403，ADMIN 缺失/错误 CSRF 403、合法执行 200；停用或降权旧 Session 的执行返回 401。Fake/Mockito 内部授权验证无身份、未认证、USER、失效 ADMIN、有效 ADMIN 和停用 ADMIN；尚未用真实数据库账号完整覆盖内部执行入口和排队期间撤权。未知字段、SQL、shell、URL、类、方法、重复字段、非法 JSON、未知工具及分块超大请求已测；未穷举所有嵌套和时间攻击。响应超限采用 Mock 产生大定义，验证完整 JSON 错误，非真实网络。
- R3 部分完成：健康检查使用与业务 URL 完全一致的独立只读池，连接失败为 UNKNOWN/UNAVAILABLE，不能把路径或账号故障断言为 MySQL DOWN；业务池瞬时指标单独读取。真实订单 CONFIRMED 与 SQL 对比，其他状态和时间边界未完成；无不同数据规模下的查询计划性能实验。诊断规则存在模拟测试，缺少全部真实故障与完整事实保留矩阵。
- R4 部分完成：只读池经测试专用代理连接同一 `127.0.0.1:3308`，路径断开前订单 OK、断开后 UNAVAILABLE、综合诊断 PARTIAL、恢复后同池订单 OK 且 active=0；这是**连接路径故障**，没有停止 MySQL 服务，也不是通过真实 HTTP 完成。三次真实 `SELECT SLEEP(5)`、JDBC 1 秒超时，在完整回归中分别约 1056、1025、1028ms 返回；每轮该账户 `SHOW FULL PROCESSLIST` 中测试查询为 0，Hikari active=0、pending=0，随后连接可用。该观察仅覆盖该账号可见的查询、顺序三轮，未覆盖高并发或 executor 真实数据库过载。业务池耗尽时认证查询的等待及正式交易正确性没有完整实验。
- R5 部分完成：两个真实 JVM 和重启见下；七表独立快照已执行，未执行并发只读调用快照。Docker 镜像清单未发现 Prometheus 镜像，也没有已验证的最小权限抓取身份，因此未启动 Prometheus，不把 Actuator 输出当成抓取。
- R6 部分完成：完整历史范围和新增测试均运行；验收矩阵仍有缺口。

## 账号、数据与独立实验

在隔离库以 Tool 使用的账户独立执行 `SELECT VERSION(),DATABASE(),CURRENT_USER(),CURRENT_ROLE(); SHOW GRANTS FOR CURRENT_USER; SELECT COUNT(*) FROM orders;`，退出 0，得到 `8.4.7 / pulsepass_test / pulsepass_p5_ro@% / NONE`，GRANT 仅 `USAGE ON *.*` 和 `SELECT ON pulsepass_test.orders`，查询时 75 行。零行 INSERT、UPDATE、DELETE、专用探针表 CREATE 及查询 users 均分别返回 1142、退出 1；CREATE 如意外成功，脚本限定只清理专用隔离探针表，本次未创建。该验证不代替其他部署环境的 GRANT 审计。凭据仍仅在被忽略的 `.local/phase5-readonly.json`，没有输出密码。

七表快照使用独立容器连接，在无其他并发交易时对 `orders inventories purchase_requests users user_credentials activities ticket_types` 执行有序 `mysqldump --skip-comments --skip-dump-date --no-create-info --skip-extended-insert --order-by-primary --no-tablespaces`，经 `bash -o pipefail` 送入 `sha256sum`；在真实工具 HTTP 测试前后均为 `aff5491e9be25488656d6e935cbcad2536db6ffdc8a3e1931963baba15acda73`，两个 dump 和测试均退出 0。原始摘要 `backend/target/phase50r-snapshot.log`，测试 `phase50r-snapshot-test.log`。快照含完整行，不输出凭据字段；没有验证并发工具调用。

双 JVM：测试通过 `AuthenticationHttpIT.startChild` 以相同 Java classpath、独立端口和同一隔离库启动 A PID 41392、B PID 13148；A 创建 1 单并重放 1 次，B 创建 1 单；工具读得 A created=1/replay=1，B created=1/replay=0。强制停止 A 并以 PID 14248 真正启动新 JVM，A created=0，B created=1，独立 SQL 中订单仍为 2。输出见 `phase50r-combined-final.log` 的 `PHASE50R JVM`。这不是新 Bean 代替进程重启。

上轮 EXPLAIN 的 60 行样本是历史数据；本轮没有多规模实验，不以其推断大表性能。工具始终使用固定绑定 SQL，当前没有索引迁移。购票计数是单进程累计值，不是历史窗口或权威订单账本。

## 测试命令和失败过程

在 `backend` 设置 `JAVA_HOME` 为仓库 `.local` JDK，TEST_DB 指向 3308 的隔离库、BENCH_DB 指向 3309 的隔离库，Broker 凭据和只读凭据从被忽略的本地文件注入；不输出凭据。使用 `./mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=<类列表>`。完整类列表是 `ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`。

普通沙箱首轮 `phase50r-unit-first.log` 在 Mockito 动态附加后未结束，人工中止，退出 1；授权环境 `phase50r-unit-second.log` 11 项通过。`phase50r-targeted-second.log` 测试编译因泛型类型错误退出 1，修正后 `phase50r-targeted-third.log` 16 项通过。最终完整组合 `phase50r-combined-final.log` 退出 0：90 项、0 failure、0 error、0 skipped；包含原 Phase 5.0 的 18 类和新增类。完整组合后新增一个 MDC 单线程复用测试，另以 `-Dtest=AgentToolHttpIT,AgentHardeningTest` 重跑，`phase50r-snapshot-test.log` 6 项通过；该新增测试不在上述 90 项组合内。Surefire 文件位于 `backend/target/surefire-reports`，后续局部运行会覆盖对应类报告，故完整组合以独立日志为准。未经模型或 Mock 替换的真实实验及注入测试在上文分别标明。

## T01–T24

| 项目 | 状态 | 本轮证据 / 未完成 |
|---|---|---|
| T01 | PASS | 注册白名单及重复、非只读定义单测，真实 HTTP 返回五项。 |
| T02 | PASS | 独立只读连接到同一配置 URL，真实 MySQL UP；不等于业务池可用。 |
| T03 | PARTIAL | 双 JVM 实际创建及重放通过 Tool 读数；售罄、冲突等各分类的 Tool 增量未全面对账。 |
| T04 | PARTIAL | 业务池真实 max 读取及模拟标签隔离；两个真实池 Meter 标签未完整验证。 |
| T05 | PARTIAL | 真实 CONFIRMED 与 SQL 对比；CANCELLED、时间边界和最大窗口未全面对账。 |
| T06 | PARTIAL | 模拟规则及证据引用和路径故障的 PARTIAL；其余真实规则未完整验证。 |
| T07 | PASS | 匿名真实列表及携带有效 CSRF 的执行均拒绝。 |
| T08 | PASS | USER 带伪造 X-Role 的真实列表及有效 CSRF 执行均 403。 |
| T09 | PASS | ADMIN 真实执行成功，缺失或错误 CSRF 403。 |
| T10 | PARTIAL | 旧 Session 停用/降权执行 401；内部授权为模拟，撤权后的排队任务未覆盖。 |
| T11 | PARTIAL | 多项错误字段及 JSON、重复字段和未知工具已测；所有类型、必填和时间边界未覆盖。 |
| T12 | PARTIAL | 非默认请求上限、分块请求及模拟响应上限已测；全部查询窗口边界未验证。 |
| T13 | PARTIAL | 同一数据库的连接路径故障及同池恢复；非实际 HTTP 和 MySQL 进程故障。 |
| T14 | PARTIAL | 空、NaN 与错误池标签有模拟测试；Infinity 和所有缺失组合未覆盖。 |
| T15 | PARTIAL | 累计范围明确；历史窗口参数的全部真实 HTTP 攻击未验证。 |
| T16 | PARTIAL | Fake 外层超时快照和真实路径故障保留部分事实；所有失败组合及真正受阻 JDBC 的外层超时快照未覆盖。 |
| T17 | PARTIAL | 三轮真实顺序超时、同账号 processlist 和池恢复；缺少并发与长时间积压证据。 |
| T18 | PARTIAL | Fake 饱和 BUSY，未完整验证过期队列任务、真实交易隔离和连续过载恢复。 |
| T19 | PARTIAL | 多种非法字段真实 HTTP 拒绝；未穷举嵌套及全部反射形式。 |
| T20 | PARTIAL | 单 worker 成功/异常的 MDC 复用测试；真实日志敏感哨兵及超时清理未完整测试。 |
| T21 | PARTIAL | 实际授权拒绝及七表独立行哈希一致；并发只读快照未做。 |
| T22 | PASS | 两个真实 JVM，A 重启前后工具计数、B 计数和数据库独立对账。 |
| T23 | NOT RUN | 无已验证最小权限抓取身份，未启动 Prometheus。 |
| T24 | PASS | 历史 18 类及新类组合 90 项通过，新增 MDC 测试后另运行 6 项通过。 |

PASS 7、PARTIAL 16、NOT RUN 1；按本轮准入规则核心 PARTIAL 导致最终 FAIL。剩余风险包括账号检查在业务池的等待、排队期间撤权、全面资源释放和压力测试、查询大表成本、完整数据语义及日志脱敏验证。不能将本轮结果作为生产自主 Agent 或 Phase 5.1 的批准。

结束 Git：仍在 `feat/phase-5-readonly-agent-tools`、HEAD `d059726`，无 remote；上列文件未暂存。本审验本身为新增未跟踪文件。`git diff --check` 无输出；未使用 git add、commit、push、merge、rebase 或 tag。
