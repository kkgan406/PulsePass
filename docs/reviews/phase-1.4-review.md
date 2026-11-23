# Phase 1.4 审验记录

## 1. 基本信息

2026-11-23，Windows 11、PowerShell、Temurin Java 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker MySQL 8.4.7。分支 `feat/phase-1-order-cancellation`，HEAD `994795e`；起点工作区干净，Phase 1.3 已提交。范围为本地演示取消、库存返还、真实事务和小规模并发一致性，不含支付、退款或认证。

## 2. 文件变更

- 新增 `order/CancelRequest.java`（正整数演示身份）、`CancellationRepository.java`（当前读与条件更新）、`CancellationService.java`（事务、状态和截止规则）、`CancellationIT.java`（真实 MySQL 隔离集成测试）、`docs/09-order-cancellation.md`（接口与锁协议）和本审验文档。
- 修改 `OrderController.java`（取消接口）、`README.md`（进度及本机安全）、`docs/01-business-model.md`、`docs/05-order-constraints.md`、`docs/06-transaction-boundary.md`、`docs/08-purchase-api.md`（同步规则与链接）。未修改 PurchaseService、V1/V2 或引入其他基础设施。

## 3. 状态机验证

本接口只允许 `CONFIRMED → CANCELLED`；首次成功返回历史订单，第二次返回 `ORDER_ALREADY_CANCELLED`，不再次返还。`cancellationRepeatAndRepurchase` 验证旧 ID 保留、新购票获得新 ID，旧单 CANCELLED、新单 CONFIRMED。接口没有 CANCELLED→CONFIRMED 路径；数据库本身不禁止其他直接 SQL 恢复状态，因此不能宣称数据库级不可逆，未来所有写入路径须遵守状态机。支付、退款未实现。

## 4. 事务审查

`OrderController.cancel → CancellationService.cancel` 经 Spring 事务代理，`@Transactional(rollbackFor=Exception.class)`，默认 REQUIRED；从进入代理至方法返回后提交，任何运行时或受检异常回滚。初始 `orders.find` 是 RR 快照读，仅定位用户、活动、票种；初始用户不匹配即拒绝，不能单凭快照完成状态变更。随后活动主键 `FOR SHARE`、票种主键 `FOR SHARE`、库存唯一票种键 `FOR UPDATE`、订单主键 `FOR UPDATE`，锁后复核用户与关联、状态，读取数据库 UTC 时间，条件更新订单，再条件返还库存。锁定活动保护 `starts_at` 免于并发修改；票种共享锁使关联在使用期间稳定，并与购票及未来管理写操作遵循活动→票种顺序。

购票顺序为活动共享→票种共享→库存 UPDATE→订单 INSERT；取消在锁定订单及修改唯一索引前先取得库存锁，避免对同一库存反向持锁。唯一键竞争和未来更多写入路径仍可能形成死锁，不能保证完全避免；死锁、超时、连接异常不自动重试。未来活动/票种管理写入必须按活动→票种取排他锁，不得在持锁期间外部网络调用。`FOR SHARE`/`FOR UPDATE` 是当前读，区别于 RR 快照读；使用主键及唯一索引，不升级 SERIALIZABLE。取消判断时取锁后的数据库时间，必须严格早于 `starts_at`。

`UPDATE orders SET status='CANCELLED' WHERE id=? AND status='CONFIRMED'` 及 `UPDATE inventories SET available=available+1 WHERE ticket_type_id=? AND available<total` 均需影响 1 行；库存缺失、已满、其他行数异常分别记录内部错误并抛出，事务回滚已更改的订单，返回脱敏 500。已取消则 409，不写库存。

## 5. API 测试矩阵

请求均使用 MockMvc 接入真实 Spring MVC，数据库为隔离 MySQL；`userId` 在下表中代表测试创建的用户 ID。

| 请求 / 条件 | 预期与实际 | 结果与证据 |
| --- | --- | --- |
| `POST /api/v1/orders/{id}/cancel`，`{"userId": owner}`，活动未开始 | 200，状态 CANCELLED，库存 9→10 | PASS，`cancellationRepeatAndRepurchase` |
| 相同请求再次取消 | 409、`ORDER_ALREADY_CANCELLED`，库存仍 10 | PASS，同上 |
| 取消后用购票接口对应服务重购 | 新 ID、旧 CANCELLED、新 CONFIRMED，库存 10→9 | PASS，同上 |
| 不匹配 userId / 订单不存在 / ID 0 / 空 body | 403 / 404 / 400 / 400 | PASS，`requestErrorsAndOwnership` |
| 活动开始时及之后 | 409、`CANCELLATION_DEADLINE_PASSED`，库存 9、订单 CONFIRMED | PASS，`cancellationDeadlineAndUntrustedClientTime` |
| 返还 CHECK 失败、库存满额或缺失 | 500 脱敏，订单仍 CONFIRMED | PASS，`failedRestoreRollsBackOrderAndProtectsOtherOrders`、`fullOrMissingInventoryDoesNotCommitCancellation` |
| 未知状态或关联变化 | 409 `ORDER_STATE_CONFLICT` | NOT RUN：数据库 CHECK/外键及当前 API 不产生此情形，代码有防御检查 |

截止精确相等测试仅在测试中用 repository spy 返回锁定的 `starts_at`，使数据库时间读取的比较结果可重复控制；另以数据库 UTC 减一天设置 `starts_at` 验证真实时间已过期。请求带伪造 `now` 字段仍按服务侧判断；没有使用客户端时间。开始前成功路径调用真实数据库时钟。独立网络 HTTP 验证 NOT RUN。

## 6. 并发测试矩阵

每场景使用两个线程、两个独立 Spring 事务和数据库连接，`CountDownLatch` 在真实库存锁/更新前协调；每场景 3 次，等待 10 秒、Future 20 秒、线程池退出 5 秒为上限。以下为最终回归结果，顺序来自测试锁/更新事件，不是 Future 返回列表顺序。

| 场景 | 每次成功、冲突、非预期 | 最终库存及订单 | 协调与实际顺序 |
| --- | --- | --- | --- |
| 两次取消同一订单 | 取消 1、已取消冲突 1、异常 0 | 10；旧单 CANCELLED，有效 0 | 两事务均到达库存锁前，再竞争；库存锁依次取得 |
| 同用户取消与新购票 | 取消 1、购票重复冲突 1、异常 0 | 10；旧单 CANCELLED，有效 0 | 协调取消在库存锁前等待，购票预查先看到旧有效单；随后取消取得库存锁 |
| 其他用户购票与取消 | 取消 1、购票 1、冲突 0、异常 0 | 9；旧单 CANCELLED，新单 CONFIRMED，有效 1 | 两者均到达库存操作前；最终回归三次均取消先取得库存锁。前一轮另观察购票先更新库存的顺序，结果相同 |

顺序取消后重购测试另验证旧/新两单并存。上述冲突均为明确业务异常，未观察到死锁、超时或其他数据库异常；不代表这些不可能发生。测试为少量受控竞争，不是性能压测；同用户并发成功重购的另一交错未强制制造，NOT RUN。

## 7. 数据库不变量验证

初始 total 10、available 9、一笔有效单。每轮查询 `0 <= available <= total`、按用户活动分组有效订单数至多 1、库存值及历史订单总数：双取消只返一张；重复取消不变；失败不更改订单或库存；顺序取消后重购为 9→10→9 且历史两笔；其他用户竞争的净变化为 +1−1=0，最终 9；同用户冲突时为 +1，最终 10。最终清理后另查库存越界 0、重复有效订单组 0；空库结果不代替各场景中的直接查询。

## 8. 失败注入

`failedRestoreRollsBackOrderAndProtectsOtherOrders` 在无外层测试事务下先建立两笔订单，库存 8；测试替身在真实事务中确认目标订单已变 CANCELLED，再执行 `UPDATE inventories SET available=total+1`，真实 MySQL CHECK 抛 SQLState HY000、错误码 **3819**。API 返回 500；回滚后目标和另一订单均为 CONFIRMED，库存仍 8。另分别构造库存满额及删除当前测试票种库存，确认返回 500、订单状态回滚；测试恢复自己的库存数据用于清理。替身仅插入真实数据库故障，不替代数据库事务。

## 9. 回归测试

在 `backend` 设置项目本地 Java 21、隔离数据库 URL 和账户；密码从本地忽略的 `.env` 读取。实际命令：

```powershell
$env:JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:TEST_DB_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'
$env:TEST_DB_USERNAME='pulsepass'
$env:TEST_DB_PASSWORD=(Get-Content ..\.env | Where-Object { $_ -like 'MYSQL_PASSWORD=*' }).Split('=',2)[1]
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' compile test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT'
```

最终退出码 0：Tests run **28**, Failures **0**, Errors **0**, Skipped **0**；上下文 1、Schema 7、活动票种 6、购票 7、取消 7。之前两轮通过同样 28 项；最终回归亦重复各并发场景三次。首次编译退出 1，测试辅助方法 `status(long)` 遮蔽 MockMvc `status()`；更名后全部重新运行通过。日志有 Flyway MySQL 8.4 支持警告和 Mockito 动态 agent/弃用注解警告。

## 10. 数据隔离

测试在 `pulsepass_test`、127.0.0.1:3308；测试前检查 URL、实际库名及 MySQL 8.4.7。每个测试创建 UUID 名活动与票种、生成的用户及订单；清理仅针对本次活动和用户 ID。测试前后五张业务表均为 0 行；未清空其他数据、开发库、历史 Docker 卷，也未执行 Flyway clean 或修改 V1/V2。默认数据库隔离级别为 REPEATABLE READ。

## 11. Git 审验

起点执行 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`：Phase 1.3 已提交，分支干净，无远程输出。最终执行 `git status --short --branch`、`git diff --stat`、`git diff --check`、`git ls-files --others --exclude-standard`，后者单独列出未跟踪文件；检查新增文件及常见敏感信息模式，`.env` 被忽略，未发现真实凭证。扫描不能证明所有秘密均被发现。未 commit、push、merge 或 tag。

## 12. 风险和未完成项目

- 高：无可信认证授权，客户端 userId 可冒用；仅本地演示，不得公开。
- 高：无 Idempotency-Key，重复取消的 409 只是状态机保护；未知提交结果须查证。
- 高：死锁、锁等待超时和连接中断不自动重试；真实死锁、超时和未知提交注入 NOT RUN；未来其他路径可能破坏锁顺序。
- 中：状态不可逆仅由当前 API 保证，直接 SQL 可更改；未实现订单超时、支付和退款。
- NOT RUN：大规模压力及性能、Redis/MQ 一致性、真实认证和跨机器部署。Flyway 对 MySQL 8.4 仍提示版本支持警告。

## 13. 最终审验结论

**PASS WITH LIMITATIONS**：28 项指定回归通过，真实 MySQL 验证了取消、重购、失败回滚及三类各三次并发竞争；认证、完整幂等、故障恢复和生产性能仍未验证或实现，数据库层不保证状态不可逆。
