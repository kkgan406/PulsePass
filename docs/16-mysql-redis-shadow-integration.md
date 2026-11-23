# Phase 3.2：MySQL-first Redis 影子库存隔离实验

## 范围与 Phase 3.1 对照

本实验只在测试源集执行，不接入正式购票、取消或 API，不用 Redis 作准入。Phase 3.1 推荐 MySQL 持久权威 + 版本化 Redis 影子；本轮使用 `pulsepass_bench` 的独立前缀表以及 Phase 3.0 隔离 Redis 的独立命名空间。与 Phase 3.1 的持久请求及正式订单协调设计相比，本实验仅有每 run 的最小订单唯一键，不实现认证、请求参数绑定、响应重放、正式订单、后台恢复服务或生产可用的发布协议。没有 MQ、真实跨系统事务或性能比较。

## 数据与事务

实验表由测试 `CREATE TABLE IF NOT EXISTS` 创建，保留表结构，不纳入 Flyway：`phase32_inventory` 以 run UUID 为主键，含初始库存、可用数、version、epoch、dirty 和范围 CHECK；`phase32_orders` 以 `(run_id, request_id)` 唯一约束保留 CONFIRMED/CANCELLED；`phase32_events` 以 `(run_id,version)` 记录库存变更。购买先条件更新库存并增加 version、再插入订单和事件，全部一个 MySQL 事务；取消先锁库存，再变更订单、增加可用数及版本并记录事件。重复请求的唯一冲突和重复取消导致事务回滚。已提交 MySQL 状态不依赖 Redis 成功；dirty 同事务置位。实验不是正式用户级幂等协议。

每次事务提交创建一个事件，版本与库存同行递增；回滚都不产生已提交变更。受控实验限定初始 10，无其他库存调整，逐场查询 `initial = available + count(CONFIRMED)`，同时核对 version 与事件数。测试中的审计在场景完成、所有测试线程等待后执行；并发活动中的跨系统单次双读不证明一致性。

## 影子与同步

键 `pulsepass:shadow:lab:{runId}:epoch:<epoch>`，hash 存 object、epoch、version、available、syncStatus=APPLIED。APPLIED 仅表示该 Redis 版本已写入，**不表示当前与 MySQL 相等**；dirty=false 只是该版本曾被同步。`ShadowInventorySynchronizer` 从 MySQL 读取已提交快照，调用 [CAS Lua](../backend/src/test/resources/shadow-lab/cas.lua)，得到 APPLIED/ALREADY_APPLIED 后，仅用同 `(runId,epoch,version)` 条件清 dirty；旧版本不能清除新变化。失败或冲突不回滚 MySQL。

Lua 检查输入、键类型、数据格式、对象和 epoch；普通 UPDATE 对缺失键返回 MISSING，等版本同值 ALREADY_APPLIED，不同值 VERSION_CONFLICT，旧版本 STALE_VERSION；INIT 不无条件覆盖已有记录。整数以不超过 9 位的规范十进制字符串表示，超过实验范围拒绝；使用一条 HSET 写字段，仍不宣称 Lua 出错有事务回滚。测试端口故障不能说明 Redis 真实崩溃或 AOF 恢复。

## epoch、对账与重建

MySQL 行锁保护持久 epoch 递增；新 epoch 使用独立键，INIT 明确创建；普通 UPDATE 不能在缺键时创建。旧 worker 即使在旧键仍存在时写入，也只能操作旧 epoch 的键；MySQL CAS 不会清当前 epoch 的 dirty，测试读取当前影子必须先取 MySQL epoch。旧键删除使用精确键。新 MySQL 变更与重建版本竞争时，旧版本清 dirty 的条件失败，再同步最新值。重建并非完整的发布服务：INIT 仅是测试内部调用，不是经过授权校验的可公开接口；崩溃时 INIT、并发多个重建、Redis 键回退及读路径 fencing 均未得到完整验证，不能将此原型部署到正式业务。

`reconcile()` 双次读取 MySQL 快照并检查 dirty，期间变化返回 PENDING；同快照下比较 Redis 内容，返回 MATCH/MISMATCH。它仅报告读取时的观察，之后仍可发生新提交；未实现后台扫描、持久 UNTRUSTED 标记或自动修复。Redis 断开、键缺失、VERSION_CONFLICT 均不能从错误推断 MySQL 回滚；必须保留或恢复同步意图，诊断后才重建。

## 实测与问题

真实 MySQL 8.4.7、Redis 7.4.7；`ShadowInventoryLabIT` 为 1 个 JUnit 矩阵测试，每场景三轮。逐轮实际库存、版本、Redis 状态和场景结论见[独立审验](reviews/phase-3.2-review.md)。100% 的通过断言只适用于测试的受控路径：Redis 不可用通过访问未监听端口模拟，并非停掉实际服务；结果未知是执行 Redis 写后人为丢弃返回值，未注入真实网络超时；重建并发屏障发生在 MySQL epoch 提交后、Redis 初始化前，不覆盖多个重建和全部故障时序。不能据此声称自动故障恢复或跨系统强一致。

首轮并发测试真实触发 MySQL 死锁：实验订单外键先取得库存相关锁、再尝试库存更新导致锁升级冲突；首轮退出 1。修改为先条件更新库存、再插订单及事件后，后续三轮并发与完整回归退出 0。统一锁序不能证明今后没有死锁。版本冲突测试保留不同值供诊断，测试结束仅清理该 run 键和行。

## 未完成与后续

真实 Redis 停机/重启、AOF 回退、网络超时/丢包、MySQL 提交未知、旧 INIT 延迟及多重建竞争、影子数据回退检测、后台扫描持久化、对账读隔离和正式身份/幂等均未验证；不得将该实验用于正式购票。下一阶段应先补全可信 epoch 发布/恢复和持久 UNTRUSTED 状态，并在独立环境注入真实网络及进程故障后重新审验，再讨论任何业务接入。
