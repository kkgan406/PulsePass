# Phase 5.0 审验记录（未完成）

日期：2026-11-24，Asia/Shanghai。结论：**FAIL（交付未完成）**；不得进入 Phase 5.1。本文仅记录已取得的证据，不是完成的独立审验。

起始分支 `feat/phase-5-readonly-agent-tools`，HEAD `b6d0aca`；`git status --short --branch` 显示工作区干净，`git diff --check` 无输出，`git remote -v` 无输出。未执行 commit、push、merge、rebase 或 tag。历史 Phase 4.4 的 73 项结果不是本轮测试结果。

本轮确认项目本地 JDK 为 Temurin 21.0.13.1+2，Maven Wrapper 为 3.9.16；POM 声明 Spring Boot 3.5.7。`docker version` 的客户端版本为 29.9.2，默认沙箱访问引擎返回 permission denied；经授权的 `docker ps` 退出 0，显示隔离测试 MySQL 容器运行镜像 `mysql:8.4.7`。普通沙箱 TCP 探测 3307 和 3308 返回 False，不能据此断定容器内数据库故障。Compose 客户端为 5.6.1。历史 Maven settings 路径存在：`F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml`。本轮未重新验证 MySQL 服务实际版本、Security 和 Micrometer 依赖解析版本。

源码核对及未完成的设计见 [阶段设计](../26-readonly-agent-tools.md)。本轮尚未实现工具、HTTP 接口、独立数据库身份或自动化测试，未运行真实 HTTP、只读写入拒绝、业务快照、超时资源回收、双 JVM 或 Prometheus 采集验证，也未重跑历史回归。因此 T01–T24 均为 **NOT RUN**；没有可报告的本轮 JUnit 数量。不得将历史证据或环境检查解释为本轮通过。后续需独立执行全部验收项并补充命令、退出码、原始日志、实际输入输出和结束 Git 状态。

## 2026-11-24 续作（Asia/Shanghai）

上面的 FAIL 和全部 NOT RUN 是续作前的历史记录。续作后结论仍为 **FAIL（强制验收未完成）**，原因见下表；不得进入 Phase 5.1。A 框架、B 五个工具和 C HTTP/只读资源边界已有实现及部分测试，但超时与配置化等条件未完全满足；D 真实实验部分执行；E 回归执行，Prometheus 未运行。

起始 Git：分支 `feat/phase-5-readonly-agent-tools`、HEAD `b6d0aca`，仅上一轮两份文档未跟踪。环境：Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Spring Security 6.5.6、Micrometer 1.15.5。Docker 客户端 29.9.2，Compose 5.6.1；经授权 `docker ps`、`docker inspect` 退出 0，隔离测试容器 `mysql:8.4.7` healthy，绑定 127.0.0.1:3308。经独立 MySQL SQL 连接实际返回 `8.4.7 / pulsepass_test / root@localhost`；通过只读账户返回 `pulsepass_p5_ro@%`。默认沙箱 Docker API 拒绝和 TCP 探测失败属于访问边界，不能解释为服务故障。测试应用实际经 JDBC 连接隔离库并完成 Flyway 校验。

测试库中创建了 `pulsepass_p5_ro`，GRANT 仅 `SELECT ON pulsepass_test.orders`；凭据仅在被忽略的 `.local/phase5-readonly.json`。该账户和文件仍存在，供复现；需清理时仅在确认连接到隔离实例后删除该专用账户及本地凭据。独立执行 SELECT 返回 60 行计数、退出 0；隔离库执行 `UPDATE orders SET status=status WHERE 1=0` 返回 MySQL 1142、退出 1。该实验不证明其他环境用户的权限。EXPLAIN 使用全表扫描 `ALL`、key NULL、估算 60 行、filtered 11.11%、Using where; Using temporary；样本规模不代表生产成本。

命令与原始证据：JDK 和测试变量按历史审验设置，`TEST_DB_URL` 指向本地隔离 3308，`BENCH_DB_URL` 指向隔离 3309，Broker 为独立 Phase 4.3 容器，所有凭据来自被忽略的本地文件。Maven 命令为 `./mvnw.cmd -B -ntp -o -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test -Dtest=<以下类>`。先执行 `ToolFrameworkTest,OperationalDiagnosticServiceTest,AgentToolHttpIT`，退出 0，7 项通过（`backend/target/phase50-first.log`）。历史 14 类原回归首轮退出 1，73 项中 1 error：无 DataSource 的应用上下文无法创建新增组件（`phase50-regression-first.log`）。修复后含无数据库上下文的局部测试 8 项通过（`phase50-second.log`），历史原 73 项重新执行退出 0（`phase50-regression-second.log`）。新增 `ReadOnlyDatabaseIT` 和诊断测试后，新增测试 10 项通过（`phase50-new-final.log`）。最终完整类列表为 `ToolFrameworkTest,OperationalDiagnosticServiceTest,ReadOnlyDatabaseIT,AgentToolHttpIT,ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT`；退出 0，Surefire 实际 83 项、0 failures、0 errors、0 skipped（`backend/target/phase50-combined-final.log`）。其中新增 10 项、历史范围 73 项；无额外测试 Profile，沿用每类已有配置及隔离环境。保留失败日志，不将失败改写为成功。

真实 HTTP：匿名列表 401、USER 列表 403（包含伪造角色 Header）、ADMIN 列表 200 且五项、无 CSRF 执行 403；健康返回 MySQL UP，五工具均返回 200，订单工具 CONFIRMED 与独立 SQL 对比一致；未知 SQL 字段 400，8193 字节请求 413，降权和停用的旧 Session 均返回 401。实际结果在最终日志和 `AgentToolHttpIT`；该测试仅验证所列场景，不等价全部权限矩阵。单次真实 `SELECT SLEEP(5)` 设置 JDBC 查询超时 1 秒，首轮约 1873ms 抛错，关闭连接后 active=0 且新连接有效；另以未监听端口模拟不可达，随后使用真实隔离库成功查询。这不是停止/恢复同一 MySQL 服务，也不能证明重复超时后不会积压。

独立业务审计：独立容器内 `mysqldump --skip-comments --skip-dump-date --no-create-info --skip-extended-insert --order-by-primary --no-tablespaces pulsepass_test orders inventories purchase_requests users user_credentials | sha256sum`，在独立运行 `AgentToolHttpIT` 前后分别计算；测试退出 0，前后均为 `e240a31316b9eb94691f98288f13525f74fdce744f2b3a0617c35fde021401c0`，见 `backend/target/phase50-independent-snapshot.log` 和对应测试日志。覆盖各表完整行而非仅行数；未包含 activities/ticket_types，且隔离环境无其他并发交易是本次实验前提，不证明所有业务字段均已独立审计。

| 验收 | 状态 | 已观察与缺口 |
|---|---|---|
| T01 | PASS | 白名单、重复和非只读定义的单元测试；HTTP 列表有五项。 |
| T02 | PASS | 真实应用从正式业务数据源检查 MySQL UP。 |
| T03 | PARTIAL | 真实读取进程计数；尚未以新 Tool 完整对照真实首次购买及重放增量。 |
| T04 | PARTIAL | 真实 Hikari max 可读，模拟不同标签和 NaN；两个实际池的标签隔离尚未完整审计。 |
| T05 | PARTIAL | 真实订单查询与独立 CONFIRMED SQL 对比；其他状态及边界未完整对账。 |
| T06 | PARTIAL | 确定规则和证据引用有故障注入单测，真实故障诊断未全覆盖。 |
| T07 | PARTIAL | 真实匿名列表 401；执行接口匿名场景未独立验证。 |
| T08 | PARTIAL | USER 带伪造角色 Header 列表 403；执行入口完整伪造矩阵未验证。 |
| T09 | PASS | 真实 ADMIN 列表和执行成功，缺少 CSRF 403。 |
| T10 | PARTIAL | 真实停用、降权旧 Session 401；独立内部调用的权限边界仍需完整测试。 |
| T11 | PARTIAL | 单测未知工具/字段/类型；真实 HTTP 未穷举非法 JSON 和所有字段。 |
| T12 | PARTIAL | 单测窗口，真实请求体上限；响应上限和所有边界未实测。 |
| T13 | PARTIAL | 未监听端口模拟不可达及另一个可达端点恢复；未在同一隔离 MySQL 实例做故障恢复。 |
| T14 | PARTIAL | 缺失和 NaN 的单测，未完整验证部分缺失及 Infinity。 |
| T15 | PARTIAL | 结果明确进程范围，无历史服务；历史请求拒绝未完整实测。 |
| T16 | PARTIAL | 故障注入部分证据；全部核心证据不可用及预算耗尽后保留事实未通过完整验证。 |
| T17 | PARTIAL | 单次真实 JDBC 超时及连接恢复；没有重复超时和服务端资源释放完整证据。 |
| T18 | PARTIAL | Fake Tool 测试饱和 BUSY；排队过期、无嵌套阻塞及积压恢复需加强验证。 |
| T19 | PARTIAL | SQL 字段被拒绝；Shell、URL、反射等攻击矩阵未全部实测。 |
| T20 | PARTIAL | 固定标签和关联日志已有实现；日志敏感哨兵及跨请求 MDC 清理未独立审验。 |
| T21 | PARTIAL | 只读账户写入拒绝和五表独立行哈希一致；其他核心表未覆盖。 |
| T22 | NOT RUN | 未对新工具运行两个独立 JVM 及真实重启实验。 |
| T23 | NOT RUN | 未部署最小权限 Prometheus 抓取身份与 Server；不能把直接响应视为抓取。 |
| T24 | PASS | 上述原 73 项和新增 10 项最终组合共 83 项，退出 0。 |

当前已知限制：工具参数、线程和大小上限目前硬编码；总预算耗尽时综合诊断可能丢弃已有事实；业务池连接获取使用既有超时，不能证明所有故障下 worker 及时回收；账户名称不同不保证实际 GRANT 最小；订单窗口全表扫描；健康检查的 source 标签沿用 `business_mysql_health_indicator` 名称，当前实现为直接连接有效性检查，不输出异常细节；未测 Prometheus、真实新工具双 JVM 和完整攻击/故障矩阵。指标仅采用有限工具名和状态标签；未知名归为 unknown。以上均需完成并独立审验，不能作为生产 Agent 或自动处置的依据。

结束 Git：仍在 `feat/phase-5-readonly-agent-tools`，HEAD `b6d0aca`，无 remote，未暂存或提交。修改 `security/JdbcAccountDetails.java` 和 `SecurityConfiguration.java`；新增 `backend/src/main/java/com/pulsepass/agent/` 下 12 个 Java 文件、`AgentToolHttpIT` 和 `agent/` 下 3 个测试文件，以及本审验和阶段文档。`git diff --stat` 只列出两个已跟踪文件，不含新增未跟踪文件；`git diff --check` 无空白错误（Git 发出原 CRLF 转 LF 提示）。定向凭据模式搜索仅匹配配置占位符，未发现硬编码密码；这不是全部文件和所有秘密形式的穷尽扫描。未 commit、push、merge、rebase 或 tag。
