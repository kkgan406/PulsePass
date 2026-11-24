# Phase 4.1 独立审验

## 结论：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。H01–H18 的受控测试通过；真实故障采用本机代理、受控锁和测试身份，HTTP 使用 MockMvc。正式认证、生产部署和更广泛故障场景未实现；因此当前不允许对外或生产集成，也不能将本结论作为 Phase 4.2 正式上线许可。Phase 4.0 的 FAIL 和 Phase 4.0-R 的 PASS WITH LIMITATIONS 保留其原结论。

## Git、环境与隔离

起始 `feat/phase-4-purchase-idempotency-integration`，HEAD `71f9fb1 test: verify purchase idempotency under commit failures and process restart`，工作区干净；remote 无输出。起始执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`。结束仍为该分支和 HEAD，变更未暂存、提交或推送；完整结束文件列表以 `git status` 和 `git ls-files --others --exclude-standard` 为准。

Windows 11，Temurin 21.0.13.1+2，Maven Wrapper 3.9.16，Spring Boot 3.5.7，MySQL 8.4.7，Docker client 29.9.2。原业务、HTTP 和迁移测试使用本地 `127.0.0.1:3308/pulsepass_test`；Phase 4.0/4.0-R 使用 `127.0.0.1:3309/pulsepass_bench`。测试检查本地库名及版本。测试账户来自忽略的 `.env`，未写入文档；代理仅绑定环回临时端口和专用连接，未中断 MySQL 或其他客户端。未删除任何卷或历史性能结果。HTTP 测试保留三次完整回归的专用审计 fixture；其余本轮 HTTP fixture 按用户和活动清理。

正式变更包括 `PurchaseController`、`PurchaseService`、`OrderController`、`IdempotentPurchaseService`、`security/TrustedIdentity` 和默认拒绝配置，V3 新建请求表、V4 收紧 CHECK。测试变更包括原业务测试的测试身份、请求键和清理、分页测试处理已有数据、V3/V4 约束计数、HTTP 测试/匿名测试/测试身份，以及 test-scope 代理扩展。更新 README、旧 API 文档的历史提示，新增设计和本审验。CancellationService、V1/V2、Redis 和性能结果未修改。

## 身份、迁移及请求协议

默认无身份时，有效的购票、取消及订单查询返回 401，即使传入伪造 `X-User-Id`；测试用 Java ThreadLocal fixture 注入服务端身份，不是 HTTP 鉴权或生产认证。userId 正文必须匹配服务端身份；订单查询与取消检查所有权。请求键必填且格式为 ASCII 字母、数字、下划线或短横线，1–64 字符；成功及重放 201，不同参数 409，未知结果 503。旧无键客户端不兼容。

V3 在既有 V1/V2 隔离库迁移成功，日志 `backend/target/phase41-first.log`；V4 在原有 V3 之后成功，日志 `backend/target/phase41-v4-first-failure.log`；最终 Flyway validate 4 个迁移成功。V4 修正 MySQL CHECK 对 NULL 的三值逻辑，拒绝 FAILED_FINAL 缺失 error_status 的写入（错误 3819）。V3 的 REQUEST/ORDER 外键和复合主键已查询，未测试生产大规模历史数据或实际失败迁移恢复。

## H01–H18 矩阵

| ID | 结果 | 本轮证据 |
|---|---|---|
| H01 | PASS | 带键首次 MockMvc POST 返回 201；真实库存、订单、请求审计。 |
| H02 | PASS | 同键顺序 POST 返回 201、正文相等，不重复扣减。 |
| H03 | PASS | 三轮，每轮 20 并发 POST、20 个 201、仅一种响应及一个成功请求/订单、一次扣减。 |
| H04 | PASS | 同键不同票种返回 409；活动由票种确定。 |
| H05 | PASS | 新键已有有效订单返回 409。 |
| H06 | PASS | 零库存返回并重放 409，库存及订单审计。 |
| H07 | PASS | 正式取消 200 后，旧键返回初始 201 快照。 |
| H08 | PASS | 新键重购 201，旧取消订单保留。 |
| H09 | PASS | 修改票价后旧键返回原正文。 |
| H10 | PASS | 受控插入失败后库存与请求回滚；原 PurchaseIT 同时触发真实 MySQL CHECK 3819 验证订单失败回滚。 |
| H11 | PASS | 对正式 Spring 事务连接的本机代理转发 COMMIT、接收 MySQL OK 后 reset；HTTP 恢复 201 并重放同一响应。 |
| H12 | PASS | 持有实验库存行锁，正式 HTTP 路径触发真实 MySQL 1205，事务回滚后第二次新事务成功；锁通过测试 hook 触发。 |
| H13 | PASS | 代理在转发 COMMIT 前 reset，HTTP 503 且未盲目执行；新连接锁定读确认回滚，再由测试显式同键重试成功。另模拟提交异常验证 503。 |
| H14 | PASS | 未认证购票、取消、订单查询返回 401，伪造身份头无效。 |
| H15 | PASS | 缺失或非法键返回 400。 |
| H16 | PASS | 两个测试可信身份使用同键各获得独立订单。 |
| H17 | PASS | 原 30 项业务回归通过；身份及幂等键适配后的新契约，非旧客户端兼容。 |
| H18 | PASS | 真实 MySQL Flyway V3/V4 应用和验证、外键及 CHECK 3819；生产历史迁移未测试。 |

## 故障注入证据

最终完整回归 `backend/target/phase41-final-complete.log`：

- 提交响应丢失：代理端口 35734，COMMIT 已转发且 MySQL OK 已接收后 reset，正式服务返回 201；ticket 1066，同键重放相同正文、一个请求和订单、一次扣减。代理是 test-scope MySQL packet 中继，TLS 只对该专用测试连接禁用；不模拟真实主库切换。
- 提交前断连：端口 35737，COMMIT 未转发，服务返回 503；ticket 1067，经独立锁定读及库存查询确认回滚后，同键显式重试得到 201。错误结果不是 SOLD_OUT 或 ACTIVE_ORDER。
- 锁等待：ticket 1061，另一隔离事务持有测试库存行锁；真实 errno 1205，入口共两次尝试并返回 201，库存只扣一次。独立的 1213 为模拟注入，真实 1213 在本轮重新运行的 Phase 4.0-R 隔离实验中验证，不能算正式 HTTP 的真实死锁。
- 人为模拟的提交后 TransactionSystemException、提交前回滚后异常及模拟 1213 均另有测试；不能与上述真实 TCP/MySQL 故障混称。主库不可用、TLS 断连及数据库主从切换下的正式 HTTP 故障 NOT RUN。

## 独立数据库审计

运行 `docker exec pulsepass-phase11-test-mysql-1` 在容器内调用 MySQL CLI，只读查询最终保留 fixture；退出 0，日志 `backend/target/phase41-audit-final.log`。V3/V4 均 success=1；ticket 1060 的 total=10、available=9、有效订单数=1。活动 946 中订单 1079 为 CANCELLED、1080 为 CONFIRMED，用户均为 9001027、价格均 123.45；两个 SUCCEEDED 请求分别关联 1079、1080，旧订单快照仍为原始 CONFIRMED 和原价。全表持久 PROCESSING 数 0，成功请求无订单或用户不匹配数 0。样本为受控 fixture，不证明所有库存数据或恶意篡改安全。

## 命令、测试数及失败记录

设置 `.local/jdk21/jdk-21.0.13.1+2` 为 JAVA_HOME，从忽略的 `.env` 设置隔离库账户并设置 BENCH_DB_URL/TEST_DB_URL；在 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

最后代码变更后命令退出 0，51 个 JUnit 方法，failures 0、errors 0、skipped 0：HTTP/匿名 12，原 MySQL 回归 30，Phase 4.0/4.0-R 9；日志 `backend/target/phase41-final-complete.log`。Redis/Shadow 测试本轮 NOT RUN。

中间完整运行失败两次，日志保留：`phase41-v4-first-failure.log` 为 49 项中 1 项测试预期了错误的 Spring 异常子类，底层 MySQL 已返回预期 3819；改为校验实际 SQLException 代码。`phase41-fixture-regression-failure.log` 为 49 项中分页测试假设测试库为空，但保留的审计数据排在 fixture 之前；修改测试以记录已有数量，未删除证据。之后完整 49 项通过；新增正式 HTTP 真实故障测试后最终 51 项通过。

## 遗留风险与下一阶段

未实现生产认证、授权和身份生命周期；活动/票种管理仍无认证。正式连接池、TLS、真实主库切换和副本延迟、任意时间的连接故障、持久记录清理、取消与重放的复杂竞争、长时间和性能压力、安全审计均未完成。Flyway 附带版本对 MySQL 8.4 发出支持版本警告。默认禁止匿名订单访问只是安全隔离，不是完整生产安全控制。可以进入继续隔离验证或认证设计；在解除上述阻断前不允许 Phase 4.2 公开部署或宣布生产就绪。

本轮结束文件清单：

- 修改：`README.md`；`backend/src/main/java/com/pulsepass/order/OrderController.java`；`backend/src/main/java/com/pulsepass/purchase/PurchaseController.java`、`PurchaseService.java`；`backend/src/test/java/com/pulsepass/ActivityTicketApiIT.java`、`CancellationIT.java`、`PulsePassApplicationTests.java`、`PurchaseIT.java`、`SchemaConstraintsIT.java`；`backend/src/test/java/com/pulsepass/idempotency/CommitDropProxy.java`；`docs/08-purchase-api.md`、`docs/09-order-cancellation.md`。
- 新增：`backend/src/main/java/com/pulsepass/purchase/IdempotentPurchaseService.java`；`backend/src/main/java/com/pulsepass/security/IdentityConfiguration.java`、`TrustedIdentity.java`；`backend/src/main/resources/db/migration/V3__create_purchase_idempotency.sql`、`V4__tighten_purchase_request_result.sql`；`backend/src/test/java/com/pulsepass/AnonymousOrderAccessIT.java`、`PurchaseIdempotencyHttpIT.java`、`TestIdentity.java`；`docs/22-purchase-idempotency-integration.md` 和本审验。

独立审计命令由容器内 MySQL CLI 对 `pulsepass_test` 执行以下只读 SQL，容器账户密码通过容器内环境变量提供；命令退出码 0：

```sql
SELECT version,success FROM flyway_schema_history WHERE version IN (3,4) ORDER BY installed_rank;
SELECT i.ticket_type_id,i.total,i.available,
 (SELECT COUNT(*) FROM orders o WHERE o.ticket_type_id=i.ticket_type_id AND o.status=0x434F4E4649524D4544)
 FROM inventories i WHERE ticket_type_id=1060;
SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot FROM orders WHERE activity_id=946 ORDER BY id;
SELECT user_id,request_id,request_status,order_id,request_fingerprint,response_snapshot FROM purchase_requests WHERE user_id=9001027 ORDER BY order_id;
SELECT COUNT(*) FROM purchase_requests WHERE request_status=0x50524F43455353494E47;
SELECT COUNT(*) FROM purchase_requests r LEFT JOIN orders o ON r.order_id=o.id
 WHERE r.request_status=0x535543434545444544 AND (o.id IS NULL OR o.user_id<>r.user_id);
```
