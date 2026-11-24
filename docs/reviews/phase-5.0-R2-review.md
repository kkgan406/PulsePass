# Phase 5.0-R2 安全与可靠性审验

## 范围与结论：R2 PASS

2026-11-24，Asia/Shanghai。本轮只验证 T06、T10、T13、T16、T17、T18、T20、T21 的约定有限范围，不部署 Prometheus、不增加 Tool。八项在本轮有限范围内 PASS；仍须 R3 最终基线审验与 Prometheus 状态确认，不允许自动进入 Phase 5.1。历史 [R1 审验](phase-5.0-R1-review.md) 与其前的失败记录保留。

起始工作区干净，分支 `feat/phase-5-readonly-agent-tools`、HEAD `bf9907f`，无 remote；执行了用户指定的 Git 基线命令。环境实际检查：Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Boot 3.5.7、Security 6.5.6、Micrometer 1.15.5；隔离测试容器 `pulsepass-phase11-test-mysql-1` 为 MySQL 8.4.7、127.0.0.1:3308、数据库 `pulsepass_test`。不删除 Docker Volume，未停止正式开发库。密码来自被忽略的本地文件，不写入审验。

生产代码仅修改 `ToolExecutor`、`AgentToolConfiguration`、`OperationalDiagnosticService`：接收时从可信 SecurityContext 获取账号，开始任务前使用捕获的服务端闭包再次查询当前账号，失败拒绝；过期任务不复核账号或访问工具。诊断中途快照增加未观测来源说明。新增 `AgentAuthorizationIT`、`AgentConcurrentResourceIT`、`AgentReliabilityHttpIT`，扩展 `AgentHardeningTest`；更新阶段文档并新增本审验。工作线程不继承 SecurityContext；授权检查完成后的撤权竞态仍存在。认证层和请求读取不在 Tool deadline 内。

## 八项验收及证据

| 项目 | 有限范围结果 | 关键证据 |
|---|---|---|
| T06 | PASS | 在真实业务 Hikari 池达到 active=max=10、pending=1 时，已通过真实账号两阶段授权、测试栅栏暂停的内部调用取得 `POOL_SATURATED_WITH_WAITERS`；finding 的执行 ID、来源、观察时间和值与 Fact 对应。真实 HTTP 认证被池耗尽阻塞，客户端 2 秒超时；释放连接后恢复。R1 的其他规则与数据证据保留。没有把压力认定为行锁或死锁。 |
| T10 | PASS | 真实隔离账号内部调用验证无身份、未认证、USER、伪造参数、有效 ADMIN、停用、降权；以 latch 和队列可见状态控制停用/降权，真实订单读取入口调用数均为 0。账号检查异常 fail-closed 有注入测试。已开始执行后撤权不在保证内。 |
| T13 | PASS | 真实网络 HTTP 对测试专用代理下的只读路径验证正常、断开 UNAVAILABLE、诊断 PARTIAL、恢复后同一应用 OK；代理只影响测试注入的只读数据服务，业务池和认证保持真实。另确认 3308 容器身份后真实 `docker stop -t 3` / `docker start`，均退出 0；停止期间客户端最终 403，重新启动后实际 SQL `SELECT 1`、重新登录及订单 Tool 均成功。路径故障不是 MySQL 进程故障；完整停库时不绕过认证。 |
| T16 | PASS | 真实 HTTP 中持有只读池两个连接并使连接获取受阻，Tool 外层预算约 1.5 秒后返回 PARTIAL/TIMEOUT，保留已取得事实并标明未观测订单来源，worker 和池随后恢复；状态分类、无事实超时和不可变快照另有明确标注的测试注入。 |
| T17 | PASS | 三轮、每轮 2 个并发真实 JDBC `SLEEP`，第 3 个 Tool 等待；SQL 1 秒，恢复观察上限 10 秒，查询标记由同一测试 MySQL 账户 processlist 观察。每轮初始两个服务端测试查询，结束后同账号可见的测试查询为 0、worker/队列/连接池恢复，随后连接有效。Tool 测试适配器仅在测试源码，非生产 SQL 工具。 |
| T18 | PASS | latch/可见队列验证 worker=2、队列=8、额外 BUSY、取消后队列回收与后续请求；真实账号排队过期后真实订单服务入口调用数 0。真实 HTTP 并发两个综合诊断完成；独立实验占用工具 worker 期间真实购票 201、同键重放 201、数据库一单库存 0，释放后工具和重放恢复。 |
| T20 | PASS | 同一 worker 的成功、异常、超时、后续调用记录各自 correlation ID，等待超时任务实际结束后复用；日志关联 executionId。真实 HTTP 捕获 root 日志和错误响应，密码、Cookie、CSRF、Authorization、非法参数及 JDBC 哨兵命中均为 0；另用真实数据库错误密码和模拟 JDBC 异常检查连接敏感哨兵。未知 Tool 标签归一为 unknown。此为有限哨兵范围，不证明所有第三方日志永不泄漏。 |
| T21 | PASS | 准备 8 个客户端 Session 后，以独立 JDBC 连接读取七表全部字段的稳定有序摘要；8×5 次真实网络只读 Tool 调用完成、worker/队列和池恢复后再次摘要一致。复查 Tool 测试只读池 `CURRENT_USER`、`CURRENT_ROLE` 和 `SHOW GRANTS`；R 阶段实际写入拒绝证据保留。该实验与购票写入实验分开。 |

## 具体观测与边界

本轮一次完整回归 `phase50r2-combined-verified.log`：三轮慢查询初始 worker=2、队列=1、只读池 active=2、服务端标记查询=2；三个 Tool 状态均为 `[UNAVAILABLE, UNAVAILABLE, TIMEOUT]`，JDBC 返回约 1.0–1.1 秒，停止提交后约 264–299ms 达到观测基线；各轮结束 processlist 标记查询=0、pool pending=0。processlist 账户仅有自身会话可见性。每个 Tool 的实际 elapsed_ms 在原始执行器日志中；客户端返回、JDBC 返回、worker 退出、服务端查询消失和连接归还分别观察，不以 cancel 本身证明释放。

同次真实只读路径故障 HTTP 的订单 Tool 断开后 200/UNAVAILABLE，约 19ms，综合诊断 200/PARTIAL，恢复后 OK。真实连接获取阻塞时诊断 200/PARTIAL、errorCode=TIMEOUT、约 1521ms，保留 3 项事实；worker 退出后没有继续发起订单查询。真实压力样本业务池 `HikariPool-6` active=10、idle=0、max=10、pending=1；由测试专用栅栏在生产授权完成后调用真实共享数据服务，不能把它说成已通过被阻塞的 HTTP 认证。

同次七表摘要覆盖 `orders`、`inventories`、`purchase_requests`、`users`、`user_credentials`、`activities`、`ticket_types`。独立 DriverManager 连接以固定表/主键顺序、完整列值、明确 null 标记和长度前缀做 SHA-256；40 个真实请求均为 200/OK，前后均为 `357ca6bbcfc960400374bb2a4b299dfc0a7011163836be7eadf84dd9bd31e7ad`。比较只输出摘要，测试账号准备和清理位于快照之外，期间无并发业务写入。另一独立购票过载实验观察 worker=2、排队 6，成功一单并重放一单，库存 0、订单 1；不是吞吐或延迟性能结论。

隔离停库样本中，过滤器记录的 503 是错误分派前状态，最终客户端为 403、约 30021ms；响应不包含测试密码或 JDBC URL。该等待来自业务数据库账号检查，不能将 1.5 秒 Tool budget 宣称为端到端 HTTP SLA。重启 MySQL 后没有重启应用。只读池未配置或认证失败时不能回退写账户；本轮通过实际池连接验证用户为 `pulsepass_p5_ro`、角色 NONE、GRANT 为 USAGE 加 `pulsepass_test.orders` 的 SELECT。

## 失败过程和复现

在 `backend` 用仓库 JDK 21、现有本地忽略文件注入 TEST_DB、BENCH_DB、Broker 及只读账户，执行 Maven Wrapper `-B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=<类列表>`。首次授权定向 `phase50r2-auth-first.log` 11 项通过。`phase50r2-resources-first.log` 首次停库实验在停止前 Docker inspect 模板格式失败，退出 1；修正格式后 `phase50r2-mysql-second.log`、`phase50r2-mysql-third.log` 因测试只接受 401/503 而未接受实际 403 失败，停库后 finally 已启动隔离容器。确认响应是安全拒绝且不含密码/JDBC URL 后接受 403；`phase50r2-targeted-final.log` 17 项通过，扩展测试后 `phase50r2-targeted-second.log` 19 项通过。`phase50r2-combined-final.log` 142 项通过，之后补充真实错误密码哨兵和 processlist 运行中采样；`phase50r2-combined-verified.log` 144 项通过。随后在并发测试日志中补充初始 Hikari pending 采样，最后一次代码和测试修改后的 `phase50r2-combined-last.log` 退出 0，**144 项、0 failures、0 errors、0 skipped**。历史失败日志和原始日志均保留在 `backend/target`，Surefire 报告在 `backend/target/surefire-reports`；不同时次测试数量不可相加。

最终组合类列表：`AgentAuthorizationIT,AgentConcurrentResourceIT,AgentReliabilityHttpIT,AgentPoolMetricsIT,AgentMetricsContractTest,AgentArgumentContractTest,ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,AgentHardeningTest,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`。包含 R1 的 22 类和 R2 三类，不删除或跳过历史测试。

最终组合三轮并发实验初始 pool pending 均为 0（第三个请求停在执行器队列而非池内），MySQL 标记查询均为 2；恢复采样间隔 100ms、预设上限 10 秒，观测恢复约 264–269ms。测试专用执行器为 2 worker、2 队列位，另以 2 worker、8 队列位执行确定性饱和测试。最终组合 40 次并发只读调用均为 200/OK，七表摘要前后均为 `ba58787bc392249622d125b4cc029896484ec6e3f4416f57d7ce9dce7f2a0758`；停库最终客户端 403、约 30028ms，重启后同一应用订单 Tool OK。执行队列中账号失效或降权返回 FORBIDDEN，已过期任务返回 TIMEOUT，三种情况真实订单服务调用数均为 0。

本轮 PASS 只适用于上述有限单机实验，不代表生产高可用或长期稳定性；现有业务数据库账号复核可能等待约 30 秒，执行开始后再撤权存在竞态。T23 Prometheus 本轮按要求未执行。R2 完成，但 Phase 5.0 整体仍需 R3 最终代码基线审验和 Prometheus 状态确认，不得进入 Phase 5.1。

结束 Git：分支仍为 `feat/phase-5-readonly-agent-tools`、HEAD `bf9907f`，无 remote；上述 5 个已跟踪文件修改和 4 个新增文件均未暂存。最终执行了 `git status`、`git diff --stat`、`git diff --check`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git ls-files --others --exclude-standard`；diff 检查无输出，新增文件单独检查无行尾空白。定向凭据模式搜索仅匹配测试登录表单字段和随机生成的测试哨兵，不是穷尽式秘密扫描。没有执行 git add、commit、push、merge、rebase 或 tag。
