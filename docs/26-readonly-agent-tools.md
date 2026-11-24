# Phase 5.0 只读工具设计（未实现）

本文件记录开发前的源码核对及拟议边界，不代表 Phase 5.0 已交付。正式购票仍是同步 MySQL 事务；Redis Shadow 和 RabbitMQ Outbox 均为隔离实验。

## 现有能力与复用

`OperationalMetrics` 在进程内预注册购票结果计数器；`created`、`replay`、`recovered`、`sold_out`、`active_order`、`key_conflict`、`unknown` 具有不同语义，不能作为订单账本或历史窗口。`DiagnosticsController` 使用 registry 的 `find` 读取指标并返回 Actuator 健康和 Hikari 快照，但当前假设每种 gauge 只有一个连接池；增加独立只读池后必须改为明确匹配业务池标签。`CorrelationFilter` 校验或生成 UUID，并在 finally 清理 MDC；线程池任务须显式传递及清理关联 ID。

Security 使用 Session 和 CSRF，`AccountFreshnessFilter` 依据数据库中的 enabled、role 和 auth_version 检查旧 Session。`TrustedIdentity` 只提供 user ID，不能单独证明管理员权限或账号仍有效；工具执行边界必须自行使用可信身份和实时权限复核。现有 Actuator 汇总 health 可能包含其他依赖，因此不能未经筛选就等同正式 MySQL 健康。

`orders.created_at` 是 `DATETIME(3)`；订单写入使用 `UTC_TIMESTAMP(3)`。固定查询应将 UTC instant 转换为 UTC 的 `LocalDateTime`，采用 `[from,to)`，统计创建于该区间的订单的当前状态，不代表区间内取消动作。已有索引 `(user_id, created_at)` 的首列不是时间；无用户条件的全局时间查询不能假定可高效使用该索引，必须对隔离数据库执行 EXPLAIN 并记录实际成本，不修改历史迁移。

## 拟议方案与未决验证

仅注册五个固定只读工具；注册表不可变，拒绝重复名称和白名单外定义。输入采用强类型、严格字段校验，拒绝未知字段、任意 SQL、命令、URL 和反射。每次调用携带服务端可信上下文，执行前检查实时 ADMIN；线程池使用固定线程数、有界队列和从入队开始计算的单调时钟截止时间。拒绝策略返回 BUSY，不在请求线程执行。综合诊断在同一任务内调用共享只读服务并传递剩余预算，避免嵌套线程池死锁。

订单查询需要独立最小权限 MySQL 用户和小连接池，禁止回退到业务写账户。连接获取、网络、SQL 查询及总预算均需有限制，且通过真实隔离故障验证查询停止与连接回收，不能仅凭 Future 取消推断。权限、流式请求体上限、完整 JSON 响应上限和 MDC 清理均需实测。结果应包含执行 ID、来源、UTC 观察时间、范围、状态与局限；缺失值为 null，不伪造零。诊断规则引用具体证据，不能把累计售罄、瞬时等待或假设解释为当前库存、行锁或长期性能结论。

Phase 4.4 O21 的外部 Prometheus 抓取是 NOT RUN；本轮尚未部署或验证采集器。只有完成最小权限身份、实际抓取和样本时间验证后才可改变该结论。

详细实现、接口、测试、账户配置及部署命令尚未完成，不能将本文作为运行手册。

## 2026-11-24 续作：实现及当前边界

以上是上一轮的历史状态，保留以说明当时未交付。续作增加了 `com.pulsepass.agent` 包、固定五工具的注册表、执行器及 `/api/v1/admin/agent/tools` API。最终审验与尚未满足的条件以 [审验记录](reviews/phase-5.0-review.md) 为准，本实现尚不能作为生产 Agent 接入的依据。

`GET /api/v1/admin/agent/tools` 返回名称、描述、对象 schema、超时及只读标记；`POST /api/v1/admin/agent/tools/execute` 接受 `{"tool":"get_purchase_metrics","arguments":{}}`。订单统计和综合诊断必须传入 `{"from":"2026-11-24T00:00:00Z","to":"2026-11-24T06:00:00Z"}`；区间最长 24 小时。对象字段和类型严格校验，HTTP 请求最多 8192 字节，序列化结果最多 16384 字节；溢出返回完整错误 JSON。现有登录 Session、CSRF 和账号实时检查仍适用；执行器在排队前再次核实 ADMIN。

结果含 executionId、tool、status、observedAt、source、scope、data、limitations、errorCode；未提供的数据为 null。业务 Hikari gauge 按业务数据源的实际 pool 名称查找；`hikaricp.connections` 是总连接数，active/idle/pending/max 为各自后缀。指标为非原子采样，购票计数为本进程累计观察。固定诊断规则检查 MySQL DOWN、饱和且等待、累计售罄、累计重放及证据缺失，发现包含规则和来源证据；不能将这些观察直接认定为行锁原因、当前库存或长期趋势。

独立只读池由 `PULSEPASS_AGENT_READONLY_URL`、`PULSEPASS_AGENT_READONLY_USERNAME`、`PULSEPASS_AGENT_READONLY_PASSWORD` 配置；不配置时订单工具返回 UNAVAILABLE。配置不完整或用户名与业务账号相同会拒绝启动。不要把凭据写进仓库；此名称检查不能证明账户确实没有其他权限，部署者仍需独立审计 GRANT。仅隔离测试库可使用专门账号 `GRANT SELECT ON pulsepass_test.orders TO ...`；账户、密码和主机范围由安全的本地管理渠道创建。连接池最大 2、获取超时 1 秒、网络连接 1 秒、socket 1.5 秒、SQL 查询超时及 MySQL MAX_EXECUTION_TIME 均为 1 秒。SQL 固定且绑定 UTC 参数；MySQL 优化器在隔离样本中选择全表扫描，因此这些限制不能证明大表负载安全。

执行器目前使用 2 个 worker、8 个队列位、基本工具 2 秒和综合诊断 5 秒，饱和返回 BUSY，入队等待计入截止时间。Future 超时会取消任务，但不等于 JDBC 操作必然停止；隔离测试中单次 `SELECT SLEEP` 超时后连接可恢复，不覆盖所有驱动和网络故障。尤其业务数据源的连接获取沿用原 Hikari 配置，取消后是否能在所有故障条件下及时释放 worker 尚未证明。以上限制目前写在代码中，尚未实现全部配置化。对于收集到部分证据后总预算用尽的情形，当前可能返回 TIMEOUT 而非保留 PARTIAL 证据。

续作没有部署 Prometheus Server；O21 和 T23 仍为 NOT RUN。无具备最小权限抓取身份的已验证方案，不能把管理员 Session 或 Actuator 文本读取当作真实抓取。完整验证与未通过条件见审验记录。
