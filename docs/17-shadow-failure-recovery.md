# Phase 3.3：影子库存故障恢复实验

## 目标与前一阶段复核

Phase 3.2 的库存、version、dirty 和事件同 MySQL 事务提交，清 dirty 比对 epoch/version；epoch 持久保存在 MySQL。Redis 普通 UPDATE 禁止创建缺失键，但旧 INIT 仍可创建旧代际键，未证明可信发布与 fencing。S03/S04 仅连接未监听端口，S16 仅丢弃调用结果；S09 首次因订单外键先于库存更新造成锁升级死锁，现为库存先锁。Phase 3.2 所有数据审计是受控测试时的查询，不是长期一致性证明。

本轮在 `pulsepass_bench` 中使用新表 `phase33_inventory`、`phase33_orders`，保留 Phase 3.2 表；只供测试，不影响生产业务、Flyway 或现有 Redis。库存、版本和 dirty 同事务修改。实验行包含初始库存、available、version、MySQL epoch、dirty、last verified version、health、错误码和更新时间；订单以 runId/requestId 唯一。实验没有事件表，也不等于正式订单或请求身份设计。

## 恢复和健康状态

[ShadowRecoveryLabIT](../backend/src/test/java/com/pulsepass/shadowlab/ShadowRecoveryLabIT.java) 内 `ShadowRecoveryWorker` 扫描 dirty 且 LAGGING 行。工作时对 MySQL 行 `FOR UPDATE`，读取当前代际、版本和 Redis 状态；低于 verified、键缺失或格式异常时持久置 UNTRUSTED，禁止 worker 自动写入。可同步时调用 Phase 3.2 CAS；APPLIED/ALREADY_APPLIED 后重新读取 Redis，只有匹配才按 epoch/version 条件清 dirty、保存 verified、设 TRUSTED。连接异常结果记 UNKNOWN_REDIS、保留 dirty/LAGGING；重复工作幂等。MySQL 行锁使遵循本协议的 worker 串行；测试里网络操作持锁是易理解的实验取舍，不应直接用于生产，也不能阻止不遵循协议的 Redis 外部写入。连接在写入后中断的真实 worker 路径和锁连接丢失的竞态尚未注入。

健康含义：TRUSTED 仅表示上次成功校验时匹配；LAGGING 表示存在待处理或未知同步；UNTRUSTED 表示缺失、回退、冲突或不可验证；REBUILDING 是预留状态，本轮不支持进入或自动退出。库存变更使 TRUSTED→LAGGING；成功校验 LAGGING→TRUSTED；异常检测转 UNTRUSTED，worker 遇到 UNTRUSTED/REBUILDING 拒绝处理。**UNTRUSTED 不直接转 TRUSTED**；自动修复和重建未实现。worker 运行前检查已验证版本，避免在已经观测到回退时静默覆盖；Redis 在预检后回退、被外部篡改或数据全部丢失仍有竞态。

MySQL 持久 health=TRUSTED、dirty=false 不保证 Redis 随后未重启或丢数据。实验中每次使用可信判断需主动进行对账，不能把存储的 health 作为独立可信证明；尚无生产级重启通知、周期扫描或可靠读屏障，无法自动检测所有回退。

## 对账、epoch 和 fail-closed

`ShadowReconciler` 对同一 MySQL 行加锁，若 dirty 返回 PENDING；否则读取 Redis 完整对象、epoch、version、available、状态，核验与 MySQL/verified 对应后报告 MATCH；缺失、落后或冲突则持久 UNTRUSTED。Redis 不可用同样持久不可信。此实验锁可排除遵守该协议的 MySQL 修改及 worker，但不能锁住独立 Redis 客户端或故障，结果只代表读取时观察，不构成跨系统原子快照；默认只检测，不自动修复。

比较：仅 Redis epoch 无法应对数据丢失；单次 MySQL epoch 查询后写 Redis 有检查/写入竞态；MySQL 锁配合独立 epoch 键可降低同协议内竞争，但无法撤销在网络中的旧 INIT，也未解决发布读路径与崩溃切换。因此本轮**禁用自动重建及旧代际重发布路径**，只允许测试新 UUID 的一次初始键创建；没有声称完成 epoch fencing。测试内部直接调用的 INIT 不具备生产级授权或防延迟证明。要恢复 UNTRUSTED，必须后续设计可信代际发布、跨进程 fencing、旧 INIT 延迟及并发重建测试；当前不自动把影子恢复为可信。

## 故障实验与结果

使用独立 Compose `pulsepass-phase33-redis-recovery`、网络 `pulsepass-phase33-recovery-network`、卷 `pulsepass-phase33-recovery-data`，Redis 7.4.7、回环 6384。Phase 3.0/3.2 共享的 6383 没有停止。测试中每轮真实停止 6384 容器、MySQL 提交、worker 连接失败保留待同步，启动容器后新 worker 对象扫描并同步；三轮均通过。这里的“新对象”不是独立进程重启。

另以真实 TCP socket 发送 Lua EVAL 后关闭接收侧，通过独立 Redis 连接查询确认服务执行，然后由 worker 幂等确认；该请求路径没有证明 worker 本身在断链时持久标记 UNKNOWN，也不能声称覆盖所有网络丢包。测试以数据库行及 Redis 查询审计。详细 F01–F20、逐轮证据和实际命令见[独立审验](reviews/phase-3.3-review.md)。

## 边界与下一步

没有实现可信旧 INIT fencing、并发重建、自动修复、真实 worker 进程崩溃恢复、真实 worker 写后响应丢失注入或 Redis 再次中断恢复；这些是本阶段未完成要求。未证明 MySQL 与 Redis 强一致或可用于正式订单。每轮实验只清理精确 runId 数据；隔离服务和卷保留。Phase 3.4 如涉及完整业务公平性能对照，须先完成缺失的 fencing、恢复、身份幂等和故障验证；目前只能进行明确标注为隔离实验的工作，不具备正式集成或性能收益结论的准入证据。
