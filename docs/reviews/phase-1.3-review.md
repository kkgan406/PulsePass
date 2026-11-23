# Phase 1.3 审验记录

## 1. 基本信息

2026-11-23，Windows 11、PowerShell、Temurin JDK 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、MySQL 8.4.7、Docker Desktop。分支 `feat/phase-1-purchase`、HEAD `83c89e1`，起点工作区干净，Phase 1.2 已提交。范围为同步单张购票、订单查询、真实事务和小规模并发正确性；不含支付、取消、认证、性能压测。

## 2. 文件变更

新增 `purchase/PurchaseController.java`（HTTP 入口）、`PurchaseRequest.java`（输入校验）、`PurchaseService.java`（事务和规则）、`PurchaseRepository.java`（用户、共享锁、UTC、条件库存 SQL）；`order/OrderController.java`（查询）、`OrderRepository.java`（唯一预查、订单插入与读取）、`OrderResponse.java`（订单 DTO）；`PurchaseIT.java`（真实 MySQL 购票、失败、锁与并发测试）；`docs/08-purchase-api.md`（接口及限制）和本审验文档。修改 `common/ApiErrors.java`（安全记录数据库错误代码）、`README.md`（进度和本机安全）。V1/V2 未改。

## 3. 核心交易链

```mermaid
flowchart TD
    A[PurchaseController 校验请求] --> B[PurchaseService 事务代理]
    B --> C[检查用户并定位票种所属活动]
    C --> D[主键锁定活动 FOR SHARE]
    D --> E[主键锁定票种 FOR SHARE 并复核归属]
    E --> F[数据库 UTC 校验状态与售票窗口]
    F --> G[预查活动维度有效订单]
    G --> H[条件扣减库存]
    H --> I[插入 CONFIRMED 和价格快照]
    I --> J[读取订单并提交]
    F -->|失败| R[抛异常并回滚]
    G -->|重复| R
    H -->|售罄或库存缺失| R
    I -->|唯一冲突或其他异常| R
```

## 4. 业务规则矩阵

| 规则 | 代码 | 实测方法与证据 | 结果 |
| --- | --- | --- | --- |
| 正 ID 和已存在用户、票种 | `PurchaseRequest`、`PurchaseService` | `statusWindowsAndMissingResources`：0 为 400；不存在用户/票种 404 | PASS |
| 活动存在 | `lockActivity`、Service | 不存在活动的主键锁查询返回空；外键禁止正常已提交票种指向不存在活动，因此未破坏外键构造该 HTTP 场景 | PASS（查询分支）；HTTP 故障构造 NOT RUN |
| 活动及票种 ON_SALE、数据库 UTC 窗口 | Service | `statusWindowsAndMissingResources`：未开售、结束、活动关闭、票种关闭均 409；数据库 UTC 时间相对偏移构造测试数据 | PASS |
| 正常单张、价格快照 | Service、OrderRepository | `successfulPurchaseAndOrderQuery`：201、10→9、total 10、价格 123.45、CONFIRMED；UTC 响应与数据库一致 | PASS |
| 售罄不创建订单 | `decrement` | `soldOutAndDifferentUsers`：库存 0 时 409，订单 0、库存 0 | PASS |
| 用户活动维度一人一单 | OrderRepository、`uq_order_active` | `duplicateAndCrossTicket`：先普通票再同票及另一票均冲突，库存分别 9、4，订单 1 | PASS |
| 不同用户可购 | Service | `soldOutAndDifferentUsers`：两人两单、10→8 | PASS |
| 查单 | OrderController | `successfulPurchaseAndOrderQuery`：200、金额状态和 UTC 正确；不存在 404 | PASS |
| 失败不扣库存 | 事务代理与 Service | `actualOrderConstraintFailureRollsBackInventory`：真实 3819，库存回到 9、旧订单 1 | PASS |
| 状态与价格锁协议 | `lockActivity`、`lockTicket` | `sharedLocksBlockConcurrentWriters`：两个 UPDATE 均等待后返回 1205，释放锁后价格 UPDATE 成功并回滚 | PASS（受控 SQL） |

## 5. 事务审验

`PurchaseController` 调用代理后的 `PurchaseService.purchase`，使用 `@Transactional(rollbackFor=Exception.class)`；默认传播 REQUIRED，事务从代理进入到方法返回后提交，异常时回滚。`AopUtils.isAopProxy(service)` 实测为真，插入失败后的数据库状态也验证实际回滚。RuntimeException 默认回滚，本实现额外明确受检异常也回滚；异常不能在事务内吞掉。查单 GET 不在购票事务内。

SQL 顺序：普通查询用户及按票种主键定位活动 → 活动主键 `FOR SHARE` → 票种主键 `FOR SHARE` 并复核归属 → `UTC_TIMESTAMP(3)` → 有效订单预查 → 按库存唯一票种键条件 UPDATE → 订单插入与读取 → 提交。预定位查询不承诺状态一致性，锁后复核归属；后续管理写入须按活动→票种顺序对相同行取排他锁，并与购票一致遵循协议。活动、票种通过主键精确查找；库存按 `uq_inventory_ticket` 唯一键更新，不使用全表锁或 SERIALIZABLE。实际服务数据库隔离级别 `REPEATABLE-READ`。先查订单仅是优化，快照可能未看到竞争提交，最终由 `uq_order_active` 保障。

更新影响 0 行时检查库存是否存在：存在返回售罄，缺失写服务日志并作为内部错误；影响多于一行属于内部错误。`uq_order_active` 的 `DuplicateKeyException` 转为 409 RuntimeException，仍退出事务并回滚；其他数据库错误不冒充重复订单。MySQL 1213/SQLSTATE 40001 是死锁、1205 通常 HY000 是锁等待超时、08 类 SQLSTATE 表示连接异常；本轮均不自动重试，返回通用 500 并在可获取时记录数据库代码，不暴露 SQL/密码。提交结果因连接丢失可能未知，不能断言未提交或盲目重试。受控锁测试验证 1205；死锁及连接故障注入 NOT RUN。

## 6. 数据库不变量检查

正常测试直接读取：初始 10 成功后 available=9、total=10、CONFIRMED 订单 1、price_snapshot=123.45；两人购买后 available=8、订单 2。售罄及重复返回后库存和订单符合预期；真实插入失败后库存恢复 9，原订单仍 1。并发测试每次直接查询库存与订单数量，库存 0 或 9，均不超售、不重复。测试清理后独立查询 `available<0 OR available>total` 返回 0，按用户活动分组有效订单大于 1 的组数返回 0；此最终全库检查在数据清理后为空库，非单独的负载证明，具体不变量依据测试过程查询。

## 7. 失败注入记录

`actualOrderConstraintFailureRollsBackInventory` 不使用外层测试事务：先创建已有成功订单（库存 9），第二用户通过服务真正扣减至 8；测试替身在订单插入点执行真实 SQL 插入负价格，MySQL `ck_order_price` 拒绝，SQLState HY000、错误码 **3819**，API 返回 500。代理回滚后实际查询库存 9，订单 1，旧订单仍存在；替身仅注入真实 SQL 错误，未替代数据库或事务。

## 8. 并发测试

`concurrentStockAndDuplicateRequests` 每场景 3 次，每次两个线程调用同一个 Spring 事务代理、使用独立连接/事务；在实际库存 UPDATE 前使用 `CountDownLatch(2)` 等待两个事务都到达（此时两者已共享锁并完成预查），等待限时 10 秒，Future 限时 20 秒。通过查询数据库检验最终状态。

| 场景 | 每次结果，3 次均相同 | 最终状态 | 非预期异常 |
| --- | --- | --- | --- |
| 库存 1、不同用户 | 成功 1；售罄业务冲突 1 | available 0、订单 1 | 0 |
| 库存 10、同用户 | 成功 1；重复业务冲突 1 | available 9、订单 1 | 0 |

同用户的两个事务均越过预查并到达 UPDATE；测试在真实订单插入捕获 `uq_order_active` 的 DuplicateKeyException（MySQL 重复键 1062），验证后一个事务已扣的库存回滚。锁等待测试使用两条真实连接，活动和票种共享锁分别使对应写操作在一秒后出现 1205，释放共享锁后票价更新成功，随后测试事务回滚。

这些是有界小规模正确性测试，不是吞吐或高并发性能结论；尚未穷举全部并发交错。

## 9. 回归测试

从 `backend` 使用 Java 21，设置 `TEST_DB_URL=jdbc:mysql://127.0.0.1:3308/pulsepass_test`、`TEST_DB_USERNAME=pulsepass`、`TEST_DB_PASSWORD` 从本机忽略的 `.env` 读取。实际命令：

```powershell
$env:JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:TEST_DB_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'
$env:TEST_DB_USERNAME='pulsepass'
$env:TEST_DB_PASSWORD=(Get-Content ..\.env | Where-Object { $_ -like 'MYSQL_PASSWORD=*' }).Split('=',2)[1]
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' compile test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT'
```

最终退出 0：Tests run **21**, Failures **0**, Errors **0**, Skipped **0**。分别为上下文 1、Schema 7、活动票种 API 6、购票 7。前一轮未加入锁测试时同一组合退出 0、20 项通过；最终版本重复了所有并发场景。Surefire 目录可能保留其他历史报告，本次统计以本次命令汇总为准。测试中 MockMvc 调用实际 Spring MVC 和真实 MySQL；独立网络 HTTP 购票请求 NOT RUN。日志有 Flyway 对 MySQL 8.4 的支持警告及 Mockito 动态 agent/测试注解弃用警告。

## 10. 数据隔离

隔离库 `pulsepass_test`、127.0.0.1:3308、MySQL 8.4.7，测试类在启动前校验 URL、实际库名和版本。购票测试每次创建自增用户及以 UUID 命名的活动/票种，finally/afterEach 仅按本次活动和用户 ID 删除测试数据；未使用开发订单。执行前后 users、activities、ticket_types、inventories、orders 均为 0；未清空全部表、未修改开发库、历史卷或迁移历史，未执行 Flyway clean。

## 11. Git 审验

起点 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 显示干净的功能分支、Phase 1.2 已提交且无远程输出。最终执行 `git status --short --branch`、`git diff --stat`、`git diff --check`、`git ls-files --others --exclude-standard`；新增文件须单独审查，因为普通 diff 不包含未跟踪文件。`.env` 为忽略文件，新增文件中未发现真实凭证；模式扫描不能证明不存在所有秘密。无 commit、push、merge、tag 或破坏性清理。

## 12. 风险与遗留问题

- 高：无认证、订单所有权授权，userId 来自客户端；默认仅本机监听，禁止公开。正式身份需独立实现。
- 高：未实现请求幂等键、取消及库存返还、支付；一人一单不等于请求幂等。
- 高：未来活动关闭、票价/状态更改必须遵循活动→票种锁顺序；当前无管理更新接口，跨功能协议尚未端到端验证。
- 高：死锁、锁等待与连接故障无自动重试；提交结果未知须查证，不能盲目重发。实际死锁、连接中断、故障恢复 NOT RUN。
- 中：库存记录缺失不可简单当售罄，当前作为内部异常；至少一条库存仍依赖所有创建路径遵守规则。
- 中：Flyway 对 MySQL 8.4 提示支持版本警告；BIGINT UNSIGNED 超过 Java long 部分不受应用支持。
- NOT RUN：性能和吞吐、生产负载、Redis/MQ 一致性、真实支付和订单取消。

## 13. 最终结论

**PASS WITH LIMITATIONS**：21 项指定回归和真实 MySQL 事务、失败回滚、两类各三次并发及共享锁测试通过；小规模验证不证明生产负载下的性能或完整故障恢复，认证、幂等和后续交易功能仍未实现。
