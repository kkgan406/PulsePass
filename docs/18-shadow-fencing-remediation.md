# Phase 3.3-R：影子代际隔离和崩溃恢复实验

## 目标与原 FAIL

Phase 3.3 的 worker 能在隔离 Redis 真实停止后保留 dirty 并恢复，缺键、篡改和模拟回退能标 UNTRUSTED；但旧 INIT 仍能写旧 epoch 键，没有可信发布协议、自动重建或真实子进程崩溃证据。F04、F07、F09–F12、F16、F20 等未完成。本轮只针对独立测试 fixture，不接正式购票、取消、API、Flyway 或 Redis 交易准入。

## 本轮实验协议

[测试实现](../backend/src/test/java/com/pulsepass/shadowlab/ShadowFencingRemediationIT.java) 使用隔离 `pulsepass_bench.phase33r_control`：一行保存 available/version、epoch、随机 token、health 和 verified；实验不建正式订单，库存变化只是单行测试，不能凭本 fixture 声称订单守恒。读写仅在本机隔离环境。与 Phase 3.3 的既有表和 worker 并列，**不是将该 worker 升级成生产重建服务**。

1. claim 在 MySQL `FOR UPDATE` 下将 epoch 加一，生成随机 token，持久写 REBUILDING；后来的 claim 可抢占前者并产生更高 epoch/token。这里的认领不是带过期时间的租约，也无后台扫描，恢复调用者必须知道 runId。
2. Redis 候选键含 `{runId}:epoch:token` 的隔离标识；沿用 Phase 3.2 的 Lua INIT/UPDATE、版本比较和同版本冲突检测。旧命令可能仍写或重建旧键，**不是 Redis 服务端物理拒绝**，但不能更新新 token 键。
3. publish 锁定 MySQL 控制行，必须同时匹配当前 epoch/token 和 REBUILDING；在持锁期间用当前 MySQL version/available 追赶候选、读取核验，才在该事务中写 TRUSTED 和 verified 并提交。旧 claim 返回 FENCED；同一次已发布结果可返回 ALREADY_PUBLISHED。
4. `checkedRead` 锁行，只按 MySQL 当前 epoch/token 访问 Redis；仅当 TRUSTED、verified/version 和影子完全匹配时返回 MATCH，否则返回 BLOCKED，并在 Redis 缺失/异常时持久 UNTRUSTED。不能依赖 Redis 中单独的代际指针。Redis 全部实验键丢失后旧 INIT 即使重建旧键，也不会成为 MySQL 当前代际；当前键缺失被阻断，再由显式新 claim 进行重建。
5. 子进程在 claim、候选创建后或 Redis 校验后/MySQL 发布提交前打印带 PID 的 checkpoint 并阻塞；主进程 `destroyForcibly`，检查 MySQL 仍 REBUILDING/读路径 BLOCKED，启动全新进程重新 claim 新 epoch，构建并发布。它通过重新认领恢复，而非持久 owner 租约或后台自动发现。

此隔离机制依赖所有参与者只通过 MySQL 指针读取、遵守 MySQL 行锁/epoch/token 协议、Redis 候选键访问受控以及 MySQL 权威持久性。Redis 本身未实施权限隔离，也不能阻止不遵循协议的写入；`checkedRead` 只证明读取时匹配，不能保证随后 Redis 不变。MySQL 锁内访问 Redis 有超时和长锁风险；Redis 数据在校验后、数据库提交前回退等故障仍未证明。普通 worker 与新 rebuilder 尚未整合，发布失败、未知响应、领取后自动扫描/租约和进程重启自动恢复均不是完整实现。

## 真实测试与故障

三轮测试并发执行两个 claim，并把旧 claim 延迟到新代际发布之后；在候选构建后提交新 MySQL 版本，publish 在行锁下追赶该版本。删除新旧实验键后重放旧 INIT：它可创建旧物理键，但按 MySQL 当前指针的读路径 BLOCKED、健康标为 UNTRUSTED，然后显式重新 claim 发布。该结果仅适用于受控实验入口，不意味着任意客户端无法读取旧键。

真实子进程的 claim、candidate、publication 三类 checkpoint 各三轮，记录 PID、强制终止退出码、恢复进程 PID 和 MySQL/Redis 最终查询。发布 checkpoint 位于 Redis 结果核对后、MySQL TRUSTED 更新之前，进程终止使事务释放；新进程重新认领。没有测到 MySQL 已提交业务订单但尚未同步、或生产 worker 写后 dirty 未确认时的真正进程崩溃。

专用 Redis 6384 在候选构建后真实 stop，publish 抛异常且 MySQL 保留 REBUILDING；start 后显式新 claim 恢复并拒绝旧 claim，三轮。它不是两次连续故障完整恢复测试。完整 F01–F20 和 PID/查询输出见[审验](reviews/phase-3.3-r-review.md)。

## 未完成与准入

尚未实现真实同步器网络代理丢响应并持久 UNKNOWN、可靠扫描和租约、普通 worker/重建互斥、重复完整修复、连续故障、真实 AOF 回退/损坏、跨进程延迟 Redis 命令与 MySQL 崩溃切换的完整覆盖。实验无可信认证或正式订单，也未运行性能对照。不能宣称满足 Phase 3.3-R 完整安全及恢复验收；Phase 3.4 正式交易或公平性能对照仍被阻断。
