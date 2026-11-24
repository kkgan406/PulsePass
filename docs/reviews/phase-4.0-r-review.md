# Phase 4.0-R 独立审验

## 结论：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。I13/I14/I16/I19 在真实 MySQL 和独立进程/受控本机代理下补充了指定证据，原矩阵和原 30 项回归本轮运行通过；此结论只覆盖隔离实验，未覆盖生产故障组合和正式 API。上轮 [Phase 4.0 FAIL](phase-4.0-review.md) 是当时的结论，不改写。

## 环境、隔离及 Git

起始 `fix/phase-4-idempotency-recovery`，HEAD `feb7a40 test: validate purchase request idempotency and commit recovery`，工作区干净，remote 无输出；执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`。上轮变更已提交，历史首次失败日志 `backend/target/phase40-lab-first-failure.log` 存在。本轮不创建分支、提交、推送、合并或清理历史数据。

Windows 11、Temurin 21.0.13.1+2（`.local/jdk21/jdk-21.0.13.1+2`）、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker client 29.9.2、MySQL 8.4.7。Phase 4 测试严格检查本地 `127.0.0.1:3309/pulsepass_bench` 和版本；原回归使用 `127.0.0.1:3308/pulsepass_test`。代理在本机临时端口，一次仅服务一条专用连接，未停止或阻断共享 MySQL；TLS 只对该测试连接禁用。凭据来自忽略的 `.env` 环境变量，不写入命令输出。新表仅 `phase40r_locks`；保留所有本轮数据。故障场景 UUID 既是 runId 又是 requestId，独立随机用户、活动、票种；原矩阵为每个库存 fixture 生成日志 UUID，并用随机数值隔离对象；UUID 与 fixture ID 的映射在日志，不写入旧业务表。请求命名空间仍是 userId 加 requestId。

实际变更：测试范围 `PurchaseLab.java` 增加 no-op hook、重试观察和权威查询 SQLException 转 UNKNOWN；`PurchaseIdempotencyLabIT.java` 改进随机 fixture 与逐场景日志；新增 `CommitDropProxy.java`、`PurchaseRecoveryChild.java`、`PurchaseRecoveryLabIT.java`；新增设计文档与本审验。正式业务链路、Flyway、正式 API、Redis、基准均未修改。

## I01–I20 本轮结果

| ID | 结果 | 本轮证据及边界 |
|---|---|---|
| I01 | PASS | 首次购买和独立库存、订单、请求审计。 |
| I02 | PASS | 顺序重放原结果，无额外扣减。 |
| I03 | PASS | 每轮 20 个相同键并发，三轮均返回同一订单、一次扣减。 |
| I04 | PASS | 同键票种变化冲突。 |
| I05 | PASS | 同键活动变化冲突。 |
| I06 | PASS | 同键数量变化冲突；首次数量 2 不支持。 |
| I07 | PASS | 新键已有有效订单返回 ACTIVE_ORDER。 |
| I08 | PASS | 测试 SQL 取消后旧键仍返回原快照，不证明正式取消并发。 |
| I09 | PASS | 测试 SQL 取消后新键重购，保留历史。 |
| I10 | PASS | 零库存 SOLD_OUT，无订单。 |
| I11 | PASS | 一库存两用户，三轮均一成功一售罄。 |
| I12 | PASS | 订单后受控异常整体回滚；注入不是网络故障。 |
| I13 | PASS | 本机代理转发 COMMIT，收到 MySQL OK 包后 reset 客户端；客户端 UNKNOWN，独立连接恢复原快照，同键重放一次扣减。 |
| I14 | PASS | 子进程提交前被强制终止并断开连接，确认 MySQL 连接消失、锁定读完成且库存/请求/订单回滚，再用新进程同键购买。 |
| I15 | PASS | 同用户两个键竞争三轮，各轮仅一笔有效订单。 |
| I16 | PASS | 真实 1213/40001 死锁触发入口重试，真实 1205/40001 超时两次后成功；另验证三次上限。 |
| I17 | PASS | 价格更新后旧快照不变。 |
| I18 | PASS | 损坏快照被拒绝；协调篡改订单和快照未覆盖。 |
| I19 | PASS | 两个独立 JVM 的 PID、退出码、同一订单和价格一致；另终止未提交 JVM 并由新进程恢复。 |
| I20 | PASS | 不同可信测试用户可用相同请求 ID；不构成真实认证。 |

## 具体故障证据

以下来自 `backend/target/phase40r-final.log` 的一次完整回归，测试值只属该次运行：

- I13 run `b6993489-aa80-44c1-81f9-8b9c1d4ec9cb`：代理端口 30719；转发 COMMIT，收到 server OK，再 reset 客户端；客户端 UNKNOWN，直接连接恢复 order 97、价格 123.45。独立重放相同结果，库存 1→0、有效订单 1、请求 1。代理按包解析，不是 JDBC 返回后丢弃值；并非自然网络波动或真实主库切换。
- I16 deadlock run `3df594e5-0be5-4363-a8ee-d3ebc264fcaf`：两独立连接反向锁辅助行，购票为受害者，errno 1213、SQLSTATE 40001；事务写入的辅助行回滚，重试前独立查询请求不存在，然后入口成功。锁等待 run `1659d5a0-392c-4a19-8175-8a70829ec61f`：两次 1205/40001，整体回滚后第三次成功。`@@innodb_rollback_on_timeout=0`、默认 `@@innodb_lock_wait_timeout=50`，测试 session 设置 1 秒。run `82ad90b0-96f5-4551-b50c-998fb67a7322` 观察三次尝试、两次重试、最终 1205，库存 1、订单 0、请求 0。连接超时不等同 1205，权威查询连接拒绝时报告 UNKNOWN。
- I19 run `89edbcbb-2423-4864-8cdd-56aa0e0e6d13`：JVM A PID 29656，退出 0；JVM B PID 38832，退出 0；均返回 order 99 和价格 123.45。I14 run `a65b1548-2257-4e77-aa75-0b102c00048b`：PID 31556 在写入后提交前阻塞，MySQL connection 26360；未决时普通读不到记录仍为 UNKNOWN。强制终止 PID 后退出码 1，当前锁定读完成且 connection 26360 不在 processlist，库存 1、订单 0、请求 0；新 PID 40880 退出 0，同键创建 order 101，库存 0、有效订单和请求各 1。进程是测试专用，不终止数据库。

## 测试命令及退出码

以 `.local/jdk21/jdk-21.0.13.1+2` 设置 JAVA_HOME/PATH，`.env` 装入隔离数据库凭据，然后在 `backend` 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0，39 项、failures 0、errors 0、skipped 0：新故障实验 5 项、原幂等矩阵 4 项、原 MySQL 回归 30 项；日志 `backend/target/phase40r-final.log`。更早完整运行也是 39 项通过，日志 `phase40r-regression.log`。之后只增强测试子进程超时清理并单独运行同一命令的 `-Dtest=PurchaseRecoveryLabIT`，退出 0，5 项全通过，日志 `phase40r-cleanup-check.log`；该重跑生成另一组 runId。初次新增故障测试退出 0，4 项通过，日志 `phase40r-first.log`。Redis/Shadow 回归本轮 NOT RUN；旧结果不计为本轮通过。

## 独立 MySQL 审计

对完整回归的六个 run，以 fixture 日志中的 ticket ID 在容器内独立使用 MySQL CLI 查询；命令退出 0，输出 `backend/target/phase40r-audit.log`，列为 ticket、initial、available、CONFIRMED、关联 SUCCEEDED：

```text
1543994011751142  1 0 1 1
2292451549520164  1 0 1 1
3254645938866697  1 0 1 1
4028805398462703  1 1 0 0
5935373375932092  1 0 1 1
6657731732337638  1 0 1 1
```

紧随输出的四个零分别是 phase40 全表库存守恒违例、同用户活动重复有效订单组、成功请求关联缺失或用户不匹配、持久 PROCESSING 记录数；全表包含历史运行，不等于本轮数量。各 run 的独立 JDBC 审计另记录在回归日志；请求表 `(user_id,request_id)` 主键限制同键最多一条，指纹冲突和重放测试覆盖参数绑定与不再次扣库存。查询仅验证当前实验数据，不证明外部写入或恶意篡改安全。

## 遗留与结束状态

PENDING 没有实现为持久状态或 HTTP API；未覆盖真实主库故障切换、TLS 网络代理、连接池、复制延迟、不同隔离级别、普遍死锁调度、取消并发、认证和保留期清理。完整正式集成仍不具备条件；需要完成设计文档列出的阻断项。结束工作区包含上述测试源码修改及新增两份文档，均未提交；`git diff --stat` 不统计未跟踪文件，结束状态以 `git status` 和 `git ls-files --others --exclude-standard` 为准。

审计使用的只读 SQL（由 `docker exec pulsepass-phase21-bench-mysql-1` 在容器内运行 MySQL CLI；凭据取自容器环境，未写入命令行或日志）：

```sql
SELECT i.ticket_id,i.initial_stock,i.available,
 (SELECT COUNT(*) FROM phase40_orders o WHERE o.ticket_id=i.ticket_id AND o.status=0x434F4E4649524D4544),
 (SELECT COUNT(*) FROM phase40_purchase_requests r JOIN phase40_orders o ON o.id=r.order_id
  WHERE o.ticket_id=i.ticket_id AND r.request_status=0x535543434545444544)
FROM phase40_inventory i
WHERE i.ticket_id IN (5935373375932092,4028805398462703,6657731732337638,2292451549520164,3254645938866697,1543994011751142)
ORDER BY i.ticket_id;
SELECT COUNT(*) FROM phase40_inventory i WHERE i.initial_stock <> i.available +
 (SELECT COUNT(*) FROM phase40_orders o WHERE o.ticket_id=i.ticket_id AND o.status=0x434F4E4649524D4544);
SELECT COUNT(*) FROM (SELECT user_id,activity_id FROM phase40_orders WHERE status=0x434F4E4649524D4544 GROUP BY user_id,activity_id HAVING COUNT(*)>1) d;
SELECT COUNT(*) FROM phase40_purchase_requests r LEFT JOIN phase40_orders o ON o.id=r.order_id
 WHERE r.request_status=0x535543434545444544 AND (o.id IS NULL OR o.user_id<>r.user_id);
SELECT COUNT(*) FROM phase40_purchase_requests WHERE request_status=0x50524F43455353494E47;
```
