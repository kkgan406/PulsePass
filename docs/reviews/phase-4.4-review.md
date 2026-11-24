# Phase 4.4 独立审验

## 结论：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。正式同步交易外围的进程指标、关联日志和管理员只读诊断已验证；未部署 Prometheus 服务器，O21 的外部采集为 NOT RUN。此结果允许继续设计只读 Agent Tool，但不满足生产 Agent 自动处置或公网部署条件。Phase 4.3 的原审验未修改，MQ 和 Redis Shadow 均未接入正式交易。

## 起始状态、环境及文件

起始分支 `feat/phase-4-observability-foundation`、HEAD `c19a012 experiment/phase-4-reliable-order-events`，工作区干净，remote 无输出；执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`。结束仍在同一分支/HEAD，变更未暂存、提交或推送。Windows 11、Temurin 21.0.13.1+2、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Spring Security 6.5.6、Micrometer core/Prometheus registry 1.15.5、MySQL 8.4.7；Docker Engine 29.9.2、Compose 5.6.1。RabbitMQ 3.13.7 仅用于重跑隔离实验，结束后专用容器 healthy；未新增 Prometheus/Grafana 容器。

修改：`README.md`、`backend/pom.xml`、`backend/src/main/resources/application.yml`、`backend/src/main/java/com/pulsepass/purchase/IdempotentPurchaseService.java`、`backend/src/main/java/com/pulsepass/order/OrderController.java`、`backend/src/main/java/com/pulsepass/security/SecurityConfiguration.java`、`AccountFreshnessFilter.java`、`backend/src/test/java/com/pulsepass/PurchaseIdempotencyHttpIT.java`。新增：`backend/src/main/java/com/pulsepass/observability/OperationalMetrics.java`、`CorrelationFilter.java`、`DiagnosticsController.java`，`backend/src/test/java/com/pulsepass/ObservabilityHttpIT.java`，`docs/25-observability-and-diagnostics.md` 和本审验。未修改 V1–V5、PurchaseService、CancellationService、库存约束、Hikari pool 配置、Phase 4.3 审验或正式 MQ/Redis 集成。`git diff --stat` 不包含新增未跟踪文件。

## O01–O22

| ID | 结果 | 证据与限制 |
|---|---|---|
| O01 | PASS | 真实本机 HTTP 首次购买后 created delta=1；真实 MySQL 对账。 |
| O02 | PASS | 同键 HTTP 201 重放，created delta=1、replay delta=1，订单仅一条。 |
| O03 | PASS | 售罄 409、sold_out delta=1。 |
| O04 | PASS | 已有有效订单 409、active_order delta=1。 |
| O05 | PASS | 同键不同票种 409、key_conflict delta=1。 |
| O06 | PASS | 真实 MySQL COMMIT 连接代理：已提交响应丢失计 recovered、不计 created；提交前断连 503 计 unknown、不计 created。另有模拟 TransactionSystemException，不能混同真实断连。 |
| O07 | PASS | 真实 HTTP 取消 200 和重复取消 409，各分类 delta=1；历史订单保留。 |
| O08 | PASS | 真实 HTTP 登录成功/失败计数增加；Prometheus 文本未包含测试密码。日志脱敏测试使用独立敏感哨兵，不构成全部依赖日志的证明。 |
| O09 | PASS | 匿名 401、USER 403；认证与授权拒绝计数增加。 |
| O10 | PASS | 真实 Hikari active、idle、pending、max gauge 可读；测试摘要 max=10。 |
| O11 | PASS | 真实 HTTP `http.server.requests`、Prometheus 秒数 histogram bucket 存在；日志 elapsed_ms 为毫秒。没有历史存储或实测 PromQL 分位数。 |
| O12 | PASS | 三轮每轮 20 并发 HTTP：每轮一订单、19 重放，created 总 delta=3、replay 总 delta=57。 |
| O13 | PASS | 真实 MySQL CHECK 3819 导致事务回滚，新建计数不增加；取消返还失败也回滚并计 DB_ERROR。 |
| O14 | PASS | 真实 HTTP UUID 回传，单元过滤器测试 MDC 在成功和异常路径清理。 |
| O15 | PASS | 超长非法值由服务端替换 UUID；异常日志测试未输出原始值或请求体哨兵。 |
| O16 | PASS | 匿名访问诊断及 Prometheus 格式端点 401。 |
| O17 | PASS | USER 访问诊断及 Prometheus 格式端点 403。 |
| O18 | PASS | ADMIN 访问诊断与指标端点 200；库存/订单前后未变。 |
| O19 | PASS | 空 registry 的 Hikari 值为 unavailable/null、HTTP timer 缺失为 unavailable；摘要历史与数据库总数显式 unavailable。 |
| O20 | PASS | 两个真实独立 JVM：进程 created 计数从 1 到 0，MySQL 已提交订单仍为 1；这是受控强制重启。 |
| O21 | NOT RUN | 未运行 Prometheus 服务器抓取；管理员真实 HTTP 直接读取 Prometheus 格式 200，不能当作服务器采集。 |
| O22 | PASS | 原 56 项相关回归实际重跑；原业务 MockMvc 有意关闭安全过滤器，认证另由真实 HTTP/过滤器测试覆盖。 |

## 实际指标、权限和故障证据

最终日志 `backend/target/phase44-final.log` 的受保护直接抓取返回 200；实际 exposition 摘录：

```text
hikaricp_connections_active{pool="HikariPool-6"} 0.0
pulsepass_purchase_results_total{result="created"} 2.0
pulsepass_purchase_results_total{result="replay"} 1.0
pulsepass_purchase_results_total{result="sold_out"} 1.0
pulsepass_purchase_results_total{result="active_order"} 1.0
pulsepass_purchase_results_total{result="key_conflict"} 1.0
pulsepass_purchase_results_total{result="unknown"} 1.0
```

这是同一测试进程自启动的累计值，包含此前测试活动，不是单个 fixture 的订单总数；单个 fixture 通过前后差值验证 created=1、replay=1。Prometheus 文本测试还检查了 `http_server_requests_seconds_bucket`、`jvm_memory_used_bytes`、`process_cpu_usage` 和 Hikari active；四个连接池 gauge 在诊断 JSON 中实际可读。`http.server.requests` 为进程累计 timer，耗时以秒暴露；key=value 请求日志的 `elapsed_ms` 单位为毫秒。未运行外部 Prometheus 或计算历史 p95/错误率。

真实服务端口测试中匿名诊断和抓取 401、USER 403、ADMIN 200；测试确认诊断前后订单与库存不变。无历史存储和不查询权威订单总数时返回 `available=false`；另用空 `SimpleMeterRegistry` 验证缺 gauge 的值为 null，不伪造零。

真实 MySQL 1205 锁等待经测试受控连接产生，入口安全回滚重试，`lock_timeout_observed` 和 `rollback_retry` 各增 1；测试注入 SQLException 1213 仅为模拟，不能写成生产死锁。MySQL CHECK 3819 在订单插入和取消返还路径产生真实数据库异常，测试证明回滚及结果分类。前述提交断连经隔离本机代理在真实 MySQL 上执行，和单纯模拟事务异常分别记录。

重启测试第一 JVM PID 42036、强制终止退出 1，第二 JVM PID 10204：计数从 1 变 0，独立 MySQL 订单数保持 1。关联日志只含 UUID、方法、状态、结果和毫秒耗时；应用日志级别格式也输出同一 MDC 关联 ID，真实 MySQL 3819 错误日志中已观察到对应 UUID；过滤器异常时 `result=exception`，当时的 status 是容器最终错误处理之前的观察值，不应单独当作最终 HTTP 状态。客户端 UUID 语义无法由格式验证保证不含敏感信息；外部依赖日志仍需审查。

## MySQL 权威审计

`docker exec pulsepass-phase11-test-mysql-1` 在隔离 `pulsepass_test` 内执行只读查询，退出 0，日志 `backend/target/phase44-audit-final.log`：ticket 1754 total=1、available=1、CONFIRMED=0、CANCELLED=1；订单 1732 属于用户 9001876，状态 CANCELLED；该用户有一条 SUCCEEDED 请求关联 1732 和一条 FAILED_FINAL 请求。全表成功请求缺失关联订单或用户不匹配数 0。测试 fixture 保留以便核验；库存关系只在该受控样本成立，不能用该查询代表全库业务量。

```sql
SELECT i.ticket_type_id,i.total,i.available,
 (SELECT COUNT(*) FROM orders o WHERE o.ticket_type_id=i.ticket_type_id AND o.status='CONFIRMED'),
 (SELECT COUNT(*) FROM orders o WHERE o.ticket_type_id=i.ticket_type_id AND o.status='CANCELLED')
 FROM inventories i WHERE i.ticket_type_id=1754;
SELECT id,user_id,activity_id,ticket_type_id,status FROM orders WHERE activity_id=1502;
SELECT user_id,request_status,order_id FROM purchase_requests WHERE user_id=9001876 ORDER BY request_status;
SELECT COUNT(*) FROM purchase_requests r LEFT JOIN orders o ON o.id=r.order_id
 WHERE r.request_status='SUCCEEDED' AND (o.id IS NULL OR o.user_id<>r.user_id);
```

实际命令用等价十六进制状态字面量以避免 shell 引号歧义；查询结果和应用 counter 的来源与时点不同，不能做未限定窗口的等式推断。

## 执行命令、错误和回归

以 `.local/jdk21/jdk-21.0.13.1+2` 设置 JAVA_HOME，从被忽略的 `.env` 和 `.env.phase43` 读取隔离数据库及实验 Broker 凭据；在 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ObservabilityHttpIT,ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

最后代码变更后退出 0，Tests run 73、Failures 0、Errors 0、Skipped 0：新增观测 7 项、原相关回归 56 项、Phase 4.3 MQ 实验 10 项；日志 `backend/target/phase44-final.log`。Phase 3 Redis/Shadow 本轮 NOT RUN。受控 RabbitMQ 测试仅重启专用容器，未清理卷。

保留中间失败证据：`phase44-observability-first.log` 退出 1（5 项中 1 项失败），因为 Spring Boot 测试默认关闭观测导出，Prometheus 端点未注册；为观测测试启用 `@AutoConfigureObservability` 后 `phase44-observability-second.log` 5 项通过。`phase44-targeted-final.log` 因测试代码的 `JdbcTemplate.update` 重载歧义编译失败；明确参数类型后 `phase44-targeted-fixed.log` 18 项通过。收紧客户端关联 ID 为 UUID 并启用应用日志 MDC 显示后，完整回归重新执行并通过。不得用测试中的手工注入宣称真实生产故障已经发生。

## 遗留及下一阶段

外部 Prometheus/Grafana、时间序列持久化、认证采集账户、TLS、分布式 Trace 和多实例聚合均未验证。现有本地 Session 仍缺少生产限流/MFA/完整身份治理；监控和日志引入的 CPU、锁、存储和网络开销没有进行受控 A/B 评估。没有实现 Agent Tool，本轮只提供草案和只读诊断。可以进入下一阶段做受控只读工具设计与验证；在认证、安全部署、数据来源/窗口/延迟、权威对账和生产性能验证完成前，不允许以此执行自主生产决策或自动修复。
