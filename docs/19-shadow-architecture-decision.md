# Phase 3：Redis Shadow 研究收尾与架构决策

## 决策

**冻结 Redis Shadow 为隔离研究，保留 MySQL 同步购票作为当前演示基线（方案 B）。** 不把影子库存用于售罄判断或交易准入，不把实验作为生产级恢复方案。若以后有明确的查询、监控或缓存需求，可另行评估非权威 Redis 方案 C；当前不继续无限扩展方案 A 的生产级自动恢复。此决策不改变历史审验，尤其不把 Phase 3.3 和 3.3-R 的 FAIL 改为通过。

## 阶段成果与原始结论

| 阶段 | 原独立审验 | 已完成的范围 |
|---|---|---|
| 3.0 | [PASS WITH LIMITATIONS](reviews/phase-3.0-review.md) | 真实隔离 Redis Lua 原子预扣、重复请求及释放的小规模实验。 |
| 3.1 | [PASS WITH LIMITATIONS](reviews/phase-3.1-review.md) | MySQL-first 与 Redis 影子协调设计和有限离线模型。 |
| 3.2 | [PASS WITH LIMITATIONS](reviews/phase-3.2-review.md) | 隔离 MySQL 事务及版本化 Redis 影子、条件清 dirty 和受控重建试验。 |
| 3.3 | [FAIL](reviews/phase-3.3-review.md) | 独立 Redis 停止/恢复及部分异常检测通过；完整 fencing、自动重建及多项故障未完成。 |
| 3.3-R | [FAIL](reviews/phase-3.3-r-review.md) | 测试内 MySQL 代际指针/随机 token、候选隔离及三个子进程终止点有证据；完整 worker UNKNOWN、自动认领/修复和连续故障未完成。 |

各阶段详细设计分别见 [3.0](14-redis-lua-inventory-lab.md)、[3.1](15-redis-mysql-coordination-design.md)、[3.2](16-mysql-redis-shadow-integration.md)、[3.3](17-shadow-failure-recovery.md)、[3.3-R](18-shadow-fencing-remediation.md)。本次审验仅评价证据整理与决策，见 [3.3-S 审验](reviews/phase-3.3-s-review.md)。

## 能力与证据分类

| 类别 | 能力和限制 |
|---|---|
| 真实 MySQL/Redis 已验证 | 3.0 单机 Lua 的有限并发和 Redis 状态审计；3.2 库存/订单/事件同事务、版本 CAS、dirty 条件清理；3.3 独立 Redis 实际停启后的有限 worker 恢复，缺键和篡改检测；3.3-R 在 MySQL 指针及受控读写约束下的代际隔离与版本追赶。 |
| 确定性实验或离线模型 | 3.1 的单进程模型；3.3 的 TCP 发送后关闭接收端，不等于 worker 自身 UNKNOWN；3.3-R 测试专用子进程在认领、候选、发布提交前三个检查点被杀死，并由新进程显式重新认领。子进程、数据库和 Redis 是真实的，故障位置由屏障人为控制。 |
| 仅设计 | 可信身份绑定的请求级幂等、正式订单与影子的协调协议、完整持久 owner/lease、后台发现与生产运维流程。3.3-R `claim` 由调用者传入 runId、可抢占并递增代际，非可到期租约和自动调度服务。 |
| 明确失败或未验证 | 3.3、3.3-R 整体 FAIL；实际 worker 写后响应未知、完整进程崩溃点、重复自动修复、连续故障、真实 AOF 回退和 MySQL 主库切换均未验证。局部断言通过不改变这些结论。 |

## 正式链路与库存热点

自 Phase 2.4 起对比主源码、正式 Flyway V1/V2、正式 Compose 和 Phase 2 benchmarks 无变更；POM 中 Lettuce 依赖仅 test scope。`PurchaseService` 的条件扣减、订单插入和 `CancellationService` 的取消返还仍在 MySQL 事务中；正式 HTTP/API 没有 Redis 接入。库存 CHECK 约束范围，`uq_order_active` 约束同用户同活动的有效订单，不能替代 requestId 级幂等。当前演示无认证，传入 userId 不是可信身份。

MySQL 仍执行单票种库存行更新和订单事务。Shadow 是事后副本，既不拦截售罄请求，也不移除条件更新或热点锁；它本身不会降低该行竞争。Phase 2 的行锁证据见 [瓶颈分析](12-performance-bottleneck-analysis.md) 和 [连接池实验](13-hikari-pool-experiment.md)。单独 Lua 或影子耗时不能与完整 HTTP 购票吞吐比较，也没有实测证明 Shadow 提升购票性能。

## Fencing 的协议前提和局限

3.3-R 测试中 MySQL 控制行的 epoch/token 由事务内行锁生成；发布者必须在持锁时与当前记录比对并核对 Redis 候选。只有所有可信调用者通过此控制行、数据库本身可恢复且 token 不被泄露/伪造，才可以把这一行视为当前代际依据。旧 INIT/UPDATE 仍能创建或修改旧物理键；它们不成为当前影子的结论依赖读者从 MySQL 取得当前 epoch/token 并调用 `checkedRead`，而不是 Redis 拒绝旧写。

`checkedRead` 在 MySQL 行锁下要求 health=TRUSTED、verified=version，按当前 token 定位键，并检查 object、epoch、version、available 和 APPLIED；缺键、错误 epoch、旧 token 指向的缺失键、版本不符或值不符均阻断，缺失/不匹配会将健康状态标 UNTRUSTED；非 TRUSTED 或 verified 不符直接 BLOCKED。已提交的 TRUSTED 只是上次验证，不代表 Redis 之后未回退。Redis 数据丢失后当前键缺失会阻断；实验允许显式重新 claim，更高 epoch 构建候选，不能把旧键当作当前结果。

Redis 侧没有 ACL 或不可伪造的发布门禁；绕过 MySQL 指针的读者可读取旧键，外部写入者可篡改或删除当前键。MySQL 行锁不锁住 Redis，故 Redis 在读取/核验之后或发布提交之前丢失、回退、被外部更改等 TOCTOU 仍存在；跨系统强一致性、网络中延迟命令的普遍 fencing、自动安全恢复及生产可用性均未证明。Lua 原子执行也不提供脚本出错自动回滚。

## 未解决问题台账

严重程度按正式交易风险评估；本表“阻断”指不得以当前原型进入正式交易链路，而非阻止继续隔离研究。

| 问题 | 风险、现有证据 | 严重程度 / 阻断 | 未来解除条件 |
|---|---|---|---|
| 真实 worker 写后 UNKNOWN | 写成功响应丢失可能误判；只有原始 socket 丢接收侧及幂等确认，非 worker 完整路径 | 高 / 是 | 代理或网络注入真实 worker，持久 UNKNOWN，重试并验证。 |
| MySQL 已提交、未同步时进程崩溃 | 影子滞留；有重建认领后子进程终止，非该订单场景 | 高 / 是 | 在真实事务提交后、同步前强杀 worker，并由独立进程扫描恢复。 |
| Redis 已写、dirty 未确认时进程崩溃 | 结果未知和重复执行；有发布前强杀，不等价于同步 worker 场景 | 高 / 是 | 指定 Redis 写后、确认前屏障强杀并幂等恢复。 |
| 自动 worker 认领 | 重启后待处理任务可能长期滞留；现显式 runId 调用 | 高 / 是 | 持久扫描、限流、可观测错误、重启及多 worker 测试。 |
| 租约过期和多 worker | 已失效持有者可能延迟发布；当前是可抢占递增 token，非租约 | 高 / 是 | 持久租约、服务端 fencing、续租/过期及旧命令实测。 |
| 完整重复自动修复 | 反复重建可能误发布或不收敛；仅重复 publish 局部验证 | 高 / 是 | 多轮重复修复、崩溃与重启的端到端幂等验证。 |
| 连续故障 | 恢复过程再次中断可能留下未知状态；只测候选后单次 Redis 停机 | 高 / 是 | 在多个恢复阶段重复注入真实中断并核验安全与最终收敛。 |
| 真实 AOF 回退 | 丢失已验证状态；目前只是篡改键模拟回退 | 高 / 是 | 独立卷中安全复现 AOF 回退/恢复并验证检测，不破坏现有卷。 |
| MySQL 主库切换 | 权威提交和 epoch 可能出现未知结果；未测 | 高 / 是 | 定义持久性与切换模型，注入真实提交未知及代际恢复。 |
| 认证和 requestId 幂等 | 身份伪造、响应丢失后重试及跨票种误绑定；只有设计和简化实验唯一键 | 高 / 是 | 可信认证、持久参数绑定、原结果查询及冲突测试。 |
| 生产性能和容量 | 热点、排队和容器资源限制；仅本机 MySQL 基线，未有完整 Shadow 购票对照 | 中高 / 是，针对性能承诺 | 同业务链路的隔离公平对照、重复及长期测试，先完成正确性前提。 |

## 方案比较

| 维度 | A 继续生产级自动恢复 | B 冻结研究，MySQL 同步基线 | C 以后按需非权威缓存/监控 |
|---|---|---|---|
| 正确性与故障复杂度 | 必须补齐跨系统 fencing、结果未知和补偿；复杂度高 | 依赖现有 MySQL 事务与约束，跨系统交易风险不增加；仍需认证和幂等 | 查询必须容忍陈旧并有失效/回源策略；不得裁决订单 |
| 当前收益与成本 | 尚无完整链路性能收益证据，工程和验证成本高 | 可复现现有业务正确性与 Phase 2 基线，成本最低 | 只有出现具体读负载时才可量化；有缓存失效成本 |
| 复现与求职演示 | 能展示困难，但不应包装为已交付生产恢复 | 可展示完整交易、实验设计、失败与边界，结论可复核 | 可演示缓存策略，价值取决于实际需求及测量 |
| MySQL 热点库存行 | Shadow 同步本身不移除行更新；生产级恢复本身亦不保证减少竞争 | 保留已知热点 | 查询缓存或监控不自动减少购票库存行竞争 |

B 是当前决策；C 仅在明确业务需求和可量化指标出现时另立项目评审。A 留作有明确需求、预算和验收标准时的可选研究，不以 Redis 速度推断交易收益。

## 保留、对外描述和下一步

保留 `RedisInventoryLabIT`、`ShadowInventoryLabIT`、`ShadowRecoveryLabIT`、`ShadowFencingRemediationIT`、Lua、隔离 Compose 及原审验；测试存在真实停止并恢复专用 Redis 6384 和强制终止测试子进程的操作，复现前确认专用服务及隔离库，保留原有卷。README 只描述 MySQL 同步链路、隔离实验、部分验证与未完成项；不能称作生产级分布式库存一致性或可靠异步下单。

下一阶段优先围绕 MySQL 基线补可信认证、请求幂等、提交结果未知处理及相应集成测试；性能方面先定义完整业务链路和工作负载，再测量约束与瓶颈。若以后考虑 Redis，应先满足表内解除条件，单独制定安全与故障验收；本决策不自动启动下一阶段。
