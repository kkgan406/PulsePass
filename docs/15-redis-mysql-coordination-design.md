# Phase 3.1：Redis / MySQL 协调设计（提案，尚未实现）

## 1. 问题、证据和范围

现有 `PurchaseService` 在 MySQL 事务内校验用户、活动与票种、条件扣库存并插入 CONFIRMED 订单；取消事务改变订单状态并返还库存。MySQL 是唯一权威。Phase 2 的热点行锁证据见 [分析](12-performance-bottleneck-analysis.md)，Phase 3.0 的 Redis 实验仅证明独立实例上特定小规模场景，见 [实验](14-redis-lua-inventory-lab.md)。本阶段没有接入 Redis、改表、改变 API 或验证联合故障。

**源码复核差距：**`Run` 用随机 UUID 但初始化是 `SET`，同一 runId 再执行可覆盖库存，没有 NX 或 epoch。`release.lua` 中检查状态、INCR、HSET 在同一 Lua 中执行，正常执行且状态未丢失/篡改时并发两次只有一次增加；并发双释放本身未测试，写后错误也不回滚。哈希字段只保存 requestId→状态，未绑定票种、用户、初始库存、订单或 epoch；相同 ID 跨哈希可各扣一次。脚本检查参数数目、库存/哈希类型、整数格式与单条状态；不验证两个键同属一个 run/票种、可信初始值、其他字段或全部记录守恒，也没防止两个 key 位于不同 slot。没有确认、持久请求日志和重建信息。A–J 覆盖见 Phase 3.0 审验；仓库未发现 R01–R16 的原始定义，不能建立编号映射或声称通过。至少缺并发双释放、初始化冲突、跨票种 ID、坏哈希类型、脚本写后错误、重启/丢数据、确认、联合故障及恢复隔离测试。

当前购买实际顺序：先非锁定读用户和票种定位活动，活动 `FOR SHARE` → 票种 `FOR SHARE` → 查询已有有效订单 → 库存条件 UPDATE（行锁）→ 插订单/唯一索引；取消先非锁定读订单定位并验用户，活动 `FOR SHARE` → 票种 `FOR SHARE` → 库存 `FOR UPDATE` → 订单 `FOR UPDATE` → 改订单和返还库存。同票种上保持活动→票种→库存→订单；唯一索引及外键可能带来额外锁，仍须测试死锁。活动/票种读写的全部调用路径需在实现前再次审查。`uq_order_active(user_id, activity_id, active_order_marker)` 令同用户同活动最多一个 CONFIRMED；CANCELLED 的 marker 为 NULL，MySQL 唯一索引允许多个 NULL。它不提供请求去重、响应重放或跨票种 requestId 绑定。

## 2. 方案比较与选择

| 方案 | 流程 | 正确性/恢复 | 成本与判断 |
|---|---|---|---|
| A Redis-first | Lua 预扣→MySQL 事务→确认或释放 | 预扣与进程崩溃之间没有可信持久意图；未知提交不能释放；Redis 丢失无法安全恢复 | 较快拒绝可能减少流量，但无持久意图不推荐 |
| B 持久意图 + Redis-first | MySQL 注册请求→Redis 预扣→MySQL 成单→持久确认/补偿 | 可恢复需要请求锁、终态 CAS、延迟命令 fencing、持久任务、epoch、取消和重建隔离；MySQL 条件扣减仍是最后防线 | 实现和证明复杂，热点未消失；留待后续验证 |
| **C MySQL-first + Redis 非权威影子（选择）** | MySQL 请求记录及库存/订单事务→异步持久版本投影 Redis | Redis 不能决定成功/失败；请求和订单在 MySQL 原子关联，未知提交经主库重读；丢 Redis 可隔离重建 | 保留 MySQL 热点，不承诺提速；Phase 3.2 最易逐步验证 |

排序依据：先保证不超售和恢复，再保证幂等、兼容已有条件更新，其次复杂度、可观测性，最后性能。C 的 Phase 3.2 **为隔离实验实现**，不是本轮改正式链路的授权；新幂等 API、身份认证和迁移仍需另行设计验证。Redis 无法安全参与限流或售罄裁决，直到另行完成协议证明。

## 3. 权威与库存不变量

对每个票种，MySQL `T=inventories.total`，`M=available`，`C=当前 CONFIRMED 数量`；在从一致初始状态开始、所有创建/取消/库存调整都在同一 MySQL 事务更新账本、没有其他占用或手工修改、使用同一快照的条件下，`0 <= M <= T` 且 `T = M + C`。若有历史迁移、外部配额或人工调整，应引入对应有符号账本项而非假定该式。SQL CHECK 只保证范围，不自动证明跨表守恒。

C 中 Redis `Q` 是带票种、epoch、版本的 **观察值**，不授予库存；不维护活动 Redis hold，`H=0`。写投影存在延迟或丢失时 Q 可大于或小于 M，不能用 `Q<=M` 当实时保证；在写入停止、所有事务及投影完成、同一 epoch/版本并一致快照后 `Q=M`，此时 `T=Q+C`。Redis 的 `CONFIRMED` 若用于实验映射，只记录 MySQL 已提交的结果，不重复扣减；`RELEASED` 代表候选预留已取消，并非取消订单的状态。状态及计数不能跨 epoch 相加。C 不为每一请求创建真实 Redis RESERVED；下述状态机是未来 B 的必要规范与测试目标，不代表 C 已实现。

B 的理想示例：在关闭外部操作、没有未知或部分写、固定初始化 Q=M、所有购买先持有 Redis token 的稳定边界，未提交预留 H 满足 **`Q + H = M`**：Q 在预扣时减少，H 只计 MySQL 尚未扣减的预留；已提交但 Redis 尚未确认的 D 已使 M 减少，因此不能再计入 H。未统一快照或存在失败/重放/取消时此式不可直接使用；强行比较跨系统瞬时值会误判。D 属于 Redis 显示 RESERVED 但 MySQL 已提交的集合，不能再释放。没有预留时 Q=M；预扣 Q--/H++；MySQL 提交 M--/H--；明确回滚并安全释放 Q++/H--。若 MySQL 可被旁路扣减或调整，Q 可超额；最终条件 UPDATE 防止 MySQL 超卖，但多余预留会失败、滞留或不公平；过小 Q 会造成容量闲置。关闭/上架、调整与取消可使旧投影陈旧；本方案只允许 MySQL 校验真实活动状态，重建后才显示投影。取消的 MySQL 提交 M++ 后异步更新版本；已取消历史订单保留，重购用新 ID。库存调整须事务内检查 `newTotal >= 已确认及其他权威占用`，并记录版本；上/下架不直接增减 M，但须使投影状态失效或重建。以上是候选约束，现有系统尚无完整调整机制。

## 4. 请求幂等和候选数据

客户端生成高熵 UUID requestId 并在重试时复用；服务端从**认证上下文**取得可信 userId，当前 API 无认证，不能信任提交的 userId，因此正式接入前认证是阻断项。作用域 `(user_id, request_id)`；服务端规范化并持久化 activityId、ticketTypeId、数量（当前固定1）、价格/其他会影响结果的请求语义与版本，并计算 SHA-256 指纹；字段本身也保存用于比对，不仅依赖哈希。相同 ID 相同参数：终态返回保存的原始结果快照及订单 ID，进行中返回可查询的 pending；相同 ID 参数不同返回冲突，不得重执行或泄漏其他用户信息。订单取消不改最初购买响应快照；查询当前订单另行授权。取消后重购须新 ID。保留至少覆盖客户端重试、对账与审计窗口；归档或清除必须有防重放墓碑和明确产品策略，不能依赖 Redis TTL。

以下仅为候选 SQL，**不执行迁移**；约束、数据类型、索引与权限需要独立评审和实库验证。数据库和时间均为 UTC：

```sql
CREATE TABLE purchase_request_lab_design (
  user_id BIGINT UNSIGNED NOT NULL, request_id BINARY(16) NOT NULL,
  activity_id BIGINT UNSIGNED NOT NULL, ticket_type_id BIGINT UNSIGNED NOT NULL,
  quantity INT NOT NULL, payload_version SMALLINT NOT NULL, payload_hash BINARY(32) NOT NULL,
  state VARCHAR(24) NOT NULL, order_id BIGINT UNSIGNED NULL,
  result_code VARCHAR(40) NULL, response_snapshot JSON NULL,
  created_at DATETIME(3) NOT NULL, updated_at DATETIME(3) NOT NULL,
  PRIMARY KEY(user_id, request_id), UNIQUE KEY uq_request_order(order_id),
  KEY ix_request_recovery(state, updated_at),
  CHECK(quantity = 1), CHECK(state IN ('PENDING','COMMITTED','REJECTED')),
  FOREIGN KEY (user_id) REFERENCES users(id),
  FOREIGN KEY (activity_id, ticket_type_id) REFERENCES ticket_types(activity_id, id),
  FOREIGN KEY (order_id) REFERENCES orders(id)
) ENGINE=InnoDB;
CREATE TABLE inventory_projection_lab_design (
  ticket_type_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
  epoch BIGINT UNSIGNED NOT NULL, version BIGINT UNSIGNED NOT NULL,
  desired_available INT NOT NULL, desired_status VARCHAR(16) NOT NULL,
  dirty BOOLEAN NOT NULL, updated_at DATETIME(3) NOT NULL,
  KEY ix_projection_recovery(dirty, updated_at),
  FOREIGN KEY (ticket_type_id) REFERENCES ticket_types(id)
) ENGINE=InnoDB;
```

每次影响库存/可售状态的事务持有一致的票种/库存锁，**同一事务**递增投影 version、写入与事务提交后 MySQL 值一致的 desired_available/status 和 dirty；commit 后 worker 拉取持久 desired 投影。对于尚未经过协议的现有直接写入，不能启用此投影准确性假设。候选表对状态/订单关联、owner 与 snapshot 的 CHECK、业务外键、状态编码和版本溢出还需补全验证；不能直接当生产迁移。

C 的注册 PENDING 短事务先提交，重复请求按主键读取；之后购买事务中依固定锁顺序锁请求记录并 CAS，复核身份/参数、活动/票种状态、条件 UPDATE、插单、保存结果并标记 COMMITTED，原子提交。明确业务拒绝则在同一持有请求锁的事务内写 REJECTED 和响应，不能先回滚后不加 fencing 地写拒绝。异常回滚后记录仍 PENDING；进程或网络异常不等于回滚。恢复者先向 **MySQL 主库**获取同一请求行锁，等待或超时后重读终态；只有拿到锁且仍为 PENDING 才可按同一规则继续/终止，锁和状态防止旧事务与恢复并发成单。锁超时或无法确认主库提交结果时保留 pending，绝不声称失败或释放。

## 5. 预留与协调状态

Redis 候选 B 的记录最少含 userId、requestId、activityId、ticketTypeId、参数摘要、epoch、RESERVED/CONFIRMED/RELEASED、关联订单 ID（确认时）、版本和时间；与票种配额键同 slot，状态不自动过期。请求全局绑定与权威终态仍在 MySQL。`UNKNOWN/PENDING_RECONCILIATION` 是协调层观察/任务状态，不能作为 Redis 或正式订单的真实提交证明。正式订单只有现有 CONFIRMED/CANCELLED。

| 来源 → 目标 | 条件与重放 |
|---|---|
| 无 → RESERVED | 唯一 ID 绑定、有效 epoch 且 Lua 原子扣配额；同参数重放返回已有状态，不再扣 |
| RESERVED → CONFIRMED | 主库证明同请求订单已提交；幂等确认，不改变可用配额 |
| RESERVED → RELEASED | 主库持有请求锁，已持久写入不可再成单的拒绝/终止且没有已提交订单；先 fence 后释放；重复不增加 |
| CONFIRMED → CONFIRMED；RELEASED → RELEASED | 幂等返回原状态；重放不改库存 |
| RELEASED → RESERVED；CONFIRMED → RELEASED；RELEASED → CONFIRMED | 禁止；重购需新 ID；订单取消是独立业务事件，不是释放原预留 |
| 任何未知/损坏/epoch 不匹配 | 隔离并查询主库；不得靠超时或缺记录推断失败 |

B 尚需解决：主库终态决定后，已在网络中的旧 reserve/confirm 命令如何被 Redis 端可靠 fence；仅靠 MySQL 行锁、进程租约或尝试次数不能阻止延迟到达。没有经过证明的 fencing 与崩溃恢复就不能上线 B。

## 6. 正常、取消和恢复时序

```mermaid
sequenceDiagram
    participant U as 客户端
    participant S as 服务
    participant M as MySQL 主库
    participant W as 恢复/投影 worker
    participant R as Redis 影子
    U->>S: requestId + 票种（认证身份）
    S->>M: 注册或查询 PENDING，验证参数绑定
    S->>M: 请求行锁 + 校验 + 条件扣库存 + 订单 + COMMITTED + 投影版本（同事务）
    M-->>S: 提交结果或未知
    S-->>U: 保存的结果；未知则 pending
    W->>M: 扫描持久 dirty / pending
    W->>R: 按 epoch/version 幂等设置影子
    W->>M: 对版本 CAS 清 dirty
```

取消沿现有活动→票种→库存→订单锁顺序，在同一 MySQL 事务取消并返还库存，递增投影版本；提交后重复取消不再返还。投影不执行 `INCR`，只从已提交权威快照设置值。取消和购买恢复并发由库存/订单锁及请求终态约束决定；取消订单后原购买请求仍返回原购买结果，新购买使用新 ID，业务唯一约束允许取消后的新订单。若恢复看到已提交又已取消的订单，仍确认原购买已提交，不能将它当未成单释放。

```mermaid
sequenceDiagram
    participant S as 服务
    participant M as MySQL 主库
    participant W as 恢复任务
    S->>M: COMMIT
    M--xS: 响应丢失（结果未知）
    W->>M: 获取请求行锁并重新读取
    M-->>W: COMMITTED + 原订单（或 PENDING）
    Note over W,M: 仅持锁读到 PENDING 才能继续；不可因超时释放
```

## 7. 故障矩阵

表中 M 指主库权威请求/订单，R 指影子或 B 候选预留。C 对 Redis 没有释放动作；“释放”一列指出 B 的额外要求。所有场景在有效条件下最终目标为 MySQL `0<=M<=T` 与库存守恒；投影仅在隔离重建或追平后满足 Q=M。

| 注入位置 | MySQL 可能状态 / Redis 可能状态 | 重试、释放、权威与恢复动作；并发约束 |
|---|---|---|
| Redis 不可用 | M 不变或正常提交；R 旧/缺 | C 可按 MySQL 继续，dirty 保留重试；不释放，主库权威；可观测积压 |
| B 预扣成功后进程崩溃 | B 意图 PENDING；R RESERVED 或写后异常 | C 不发生预扣；B 扫持久意图，持请求锁核对主库，fence 后才可释放；未知时保留 |
| MySQL 提交前超时 | PENDING、在途或已回滚；R 旧 | 结果未知先按主库锁查询；不能盲重试或释放；持锁后按状态恢复 |
| MySQL commit 后响应丢失 | COMMITTED 或尚未知；R 旧 | 重读主库请求终态/订单；返回快照；无释放，重复请求同行锁 |
| Redis 确认失败 | M COMMITTED；B R RESERVED/CONFIRMED/缺 | 保留并幂等重试或重建；禁止释放；C 只重试影子投影 |
| Redis 释放失败 | B M 已持久拒绝且 fence；R RESERVED/RELEASED/缺 | C 无释放；B 同 epoch 同请求幂等重试，缺失/不一致隔离，禁止直接 INCR |
| 重复预扣 | B M PENDING；R 无/RESERVED/终态 | 仅相同身份参数、epoch 可重放；单次扣减；终态禁止再预扣 |
| 重复确认 | M COMMITTED；R RESERVED/CONFIRMED | 同订单同 epoch 幂等确认；不重复扣减；冲突隔离 |
| 重复释放 | M 确定拒绝；R RESERVED/RELEASED | 仅已 fence 的同请求可释放一次；并发 Lua 检查状态，缺失不补增 |
| 取消与恢复并发 | 订单可能 CONFIRMED/CANCELLED；R 陈旧 | 主库锁序和事务决定，恢复按购买请求已提交处理，不释放；取消只返还一次，投影按版本更新 |
| Redis AOF 丢数据 | M 任意终态；R 回退/缺失 | C 降级 MySQL，关闭影子可信标记并隔离重建；不从缺失推断释放或直接覆盖在途状态 |
| 配额键和记录不一致 | M 权威记录存在；R 计数/状态矛盾 | 停止使用该 epoch，保留证据；主库扫描和新 epoch 重建，禁止猜测修补 |
| 对账时新购买 | M 持续改变；R 版本竞争 | C 允许新请求；事务版本与 CAS 保证旧 worker 不能清新 dirty，追平后核对；B 重建需关闭入口并 drain/fence |
| 重复初始化 | M 稳定或变化；R 可能已有数据 | 禁止普通 SET 覆盖 live epoch；C 新 epoch 隔离构建，CAS 发布；B 必须关闭入口、隔离旧 token，失败保留旧数据供审计 |

## 8. 持久投影、重建、重试

C 的 worker 在主库读取 `(ticket,epoch,version,desired)`；对 Redis 使用单个原子操作，仅当同 epoch 且 version 大于当前版本时设置完整值，等版本仅在内容相等时视为成功，旧版本拒绝；不使用相对 INCR。成功后在 MySQL `WHERE epoch=? AND version=? AND dirty=true` 清 dirty，若期间有新提交则 CAS 失败并继续。若响应丢失，重放同版本安全。Redis 部分写、键缺失或回退不假设版本可信：标记影子不可信，以 MySQL 原始状态重新投影。影子永不作为交易准入，版本机制只用于最终收敛，不将过期值提升为权威。

重建流程：标记票种影子 UNTRUSTED；主库持票种/库存与投影行锁，递增 epoch 并写当前库存/状态与新版本，提交；在新 epoch 独立键空间幂等发布；继续消费新 epoch 更新，直到主库版本与 Redis 值一致后标记 READY。READY 仅表明检查时的影子状态，后续写入会再次有延迟；不得让 READY 授权售票。旧 worker 的 Redis 写只能针对旧 epoch 的独立键，不能改新键或主库新 epoch 的 dirty；清理旧键需确认无引用并按明确键删除。若要令 Redis 真正控制预扣，必须另做跨实例入口关闭、在途请求 drain、旧命令服务端 fencing、租约失效与恢复证明；普通双读或进程本地锁不够。

请求恢复按 `(state,updated_at)` 批量扫描，持行锁、核验身份绑定和终态后处理；死锁、锁超时、网络错误指数退避并加抖动（例如最多 5 次即时尝试、每次限时 2 秒），之后标记待人工/后台持续恢复并告警，**达到次数从不等于确定失败**。后台扫描有分页、上限、退避、租约/claim 和持久续扫；claim 仅用于分工，正确性仍由数据库锁/CAS 与 epoch 保证。不可用时请求保持 pending，不自动释放；监控 pending 年龄、dirty 年龄、重试、版本冲突、MySQL/Redis 不符和重建状态。活性依赖 MySQL 最终可用、任务持续运行、死锁可重试及人工处理永久错误；不是无条件保证。

## 9. Phase 3.2 可实施清单与阻断

1. 在隔离实验库设计并验证候选 DDL、requestId 规范化/身份绑定、原响应快照与业务唯一约束；先解决真实认证或只在隔离实验明确可信模拟身份。
2. 建立 MySQL 请求记录、库存/订单/结果原子事务与行锁恢复；验证同时重放、参数冲突、取消后重购、提交前后断连、超时、死锁、多个恢复者。
3. 在隔离环境实现事务内投影版本和非权威 worker、无覆盖初始化、epoch 与 CAS 清 dirty；测试乱序、重复、延迟旧命令、并发取消、重建和 Redis AOF 回退。
4. 证明 MySQL 库存守恒、请求一对一、未知结果不盲补偿、旧版本不能覆盖新版本；加入真实跨系统故障注入和持久证据后再讨论正式集成。
5. B 的 Redis 预扣须独立证明 token 绑定、严格 fencing、可靠恢复、取消/上下架/调整及重建期间隔离；当前均为阻断项。不能把模型或正常路径测试当成故障恢复通过。

未解决：认证与数据保留政策、DDL 约束和迁移、幂等结果的外部 API、旧路径和库存调整是否全部纳入版本事务、MySQL 主库故障切换及提交判定、Redis 部分写/数据回退检测、跨实例 fencing、容量/公平性和运维告警阈值。Phase 3.2 首先处理这些设计假设，不引入 MQ 或自动过期；完成后仍需另行授权正式接入。

## 10. 离线模型边界

`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 检查有限请求重放序列、参数冲突、提交响应丢失、投影顺序/epoch 和 dirty CAS。模型假定数据库行锁串行、事务原子提交与持久性、客户端身份可信，且只抽象一张票；没有模拟数据库隔离实现、并发调度、进程崩溃、网络、Redis Lua 中途错误、重建发布竞态或 B 的确认和释放。模型通过只表明给定抽象及有限序列的性质，不证明协议实现或真实系统故障恢复。
