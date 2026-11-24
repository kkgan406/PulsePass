# Phase 4.4：观测与只读诊断基础

## 范围与现状

Phase 4.3 的 RabbitMQ/Outbox 是隔离实验，未证明异步购票带来吞吐收益；正式链路继续使用同步 MySQL，HTTP 201/409/503、请求幂等和订单/库存约束不变。正式 Session 认证仍仅供本机演示。Spring Boot 已有 Actuator、Micrometer、HTTP/JVM/CPU 和 Hikari 指标；此前仅暴露 health/info，其中安全白名单只允许 health。本轮复用这些 meter，增加受限业务观察、关联日志和管理员只读摘要；没有把 Redis 或 RabbitMQ 实验指标混入正式业务，也没有 LLM、Agent 或写操作工具。

Phase 2 的短时本机 k6 和 Hikari 实验仅是历史对照：负载、应用版本和认证链路与本轮不同，不能直接比较。库存条件更新、订单与请求记录仍是 MySQL 权威事实；例如有效订单数只能通过相应数据库快照查询，不能把 HTTP 201 或进程计数当作数据库总数。

## 指标契约

以下为 Micrometer 原始名称；Prometheus exposition 的计数器通常使用下划线并带 `_total`。新增标签全部为代码枚举，绝不将用户、订单、请求键、Session、Cookie、密码、CSRF 或 SQL 参数放入标签。所有新增计数单位是次数，窗口为当前进程启动至今，重启后清零；不是持久账本。

| 指标 | 固定标签与含义 | 来源和限制 |
|---|---|---|
| `pulsepass.purchase.attempts` | 无标签 | 进入幂等协调器的调用次数；不含控制器校验或安全层提前拒绝的 HTTP 请求。 |
| `pulsepass.purchase.results` | `result=created,replay,recovered,sold_out,active_order,key_conflict,unknown,other_business,system_error` | created 在事务模板成功提交返回之后观察；replay 为既有成功键；recovered 为事务结果不确定后查得成功，不断言其是新订单；unknown 不是确定失败。已有失败快照重放按对应业务错误归类。 |
| `pulsepass.cancellation.results` | `result=success,already_cancelled,forbidden,not_found,db_error,unknown,other` | controller 调用取消事务后观察；提交结果不确定归 unknown，DB_ERROR 是异常观察，不代表权威回滚结论。安全过滤器和参数验证在 controller 前拒绝的不计入。 |
| `pulsepass.security.events` | `result=login_success,login_failure,authentication_rejected,authorization_rejected` | Security 登录处理、认证/授权拒绝及失效 Session；包括已认证 CSRF 拒绝，不记录用户名。 |
| `pulsepass.database.events` | `kind=deadlock_observed,lock_timeout_observed,rollback_retry,outcome_uncertain,other_error` | 幂等协调器中 SQLException 1213/1205、确认回滚后的重试、事务结果不确定及部分 DB 异常观察；不是全库错误统计。测试注入使用隔离进程和测试 registry，不能当作生产故障。 |

`created` 和 `replay` 是服务进程观察结果：观察可能因进程在提交后崩溃而漏计；recovered 有意不归为 created。取消不回退此前 created 观察。对账时分别报告观察时间、进程生命周期和隔离 MySQL 查询结果。业务调用总数、HTTP 请求总数、已提交订单数量和当前有效订单数各有不同分母与范围。

复用的指标包括 `http.server.requests`（Timer，Prometheus `http_server_requests_seconds_*`；累计 count/秒数及配置的 histogram buckets，可由具备足够样本的历史采集器计算分位数）、`hikaricp.connections.active` / `.idle` / `.pending` / `.max`（瞬时连接数）、`jvm.memory.used`、`process.cpu.usage`。实际测试确认对应 Prometheus 格式文本存在；没有外部时间序列系统时无法计算可信历史窗口或错误率，不能伪造 p95。默认 HTTP 路由标签应使用框架路由模板，测试检查具体订单 ID 未进入该标签；长期需要持续审查所有自定义 meter 的基数。

## 关联日志、健康及权限

`X-Correlation-ID` 接受标准 UUID 格式（36 字符、有效版本/variant）；缺失、过长或格式错误由服务端生成 UUID，响应返回该值。过滤器以 key=value 记录 `event`、correlation_id、固定方法、状态、`result` 分类和耗时毫秒；日志级别格式也输出 MDC 中的关联 ID，使同一请求内的应用错误日志可以关联；不记录请求体、Cookie、凭据或异常消息。异常仍按原语义传播，finally 清理 MDC；异步分派/复杂链路的上下文传播尚未设计。客户端不应将密钥、个人数据或请求幂等键复用为关联 ID；格式校验无法证明 UUID 不含敏感含义。现有其他日志同样需要持续审查，不能保证外部依赖永不记录敏感数据。

公开的 `/actuator/health` 仅返回最小健康状态（不公开详情）。`GET /actuator/metrics/**`、`GET /actuator/prometheus` 和 `GET /api/v1/admin/diagnostics/summary` 仅 ADMIN；匿名和普通用户拒绝。默认服务仍只绑定本机，既有 Session/CSRF 和订单所有权规则不变。Prometheus registry 已集成，ADMIN 使用真实 HTTP 登录后可直接读取 Prometheus 格式；没有部署 Prometheus 服务、没有设置持久采集凭据，实际 Prometheus 服务器抓取 **NOT RUN**。若后续部署采集器，必须先单独设计最小权限认证、TLS、网络和凭据轮换，不能匿名开放。

## 管理员诊断摘要

`GET /api/v1/admin/diagnostics/summary` 不接受业务参数、任意 SQL 或写操作。它返回 `observedAt`、Actuator health 状态、当前进程购票分类计数、HTTP timer 累计次数和耗时秒数、单个 Hikari pool 的 active/idle/pending/max 瞬时值。每类标注来源和时间范围；若没有 HTTP timer、没有或存在多个 pool gauge、数值不是有限值，则相应项目 `available=false`，gauge 的 `value=null`。`historicalWindow` 明确无历史存储，`databaseOrderTotals` 明确未由该摘要查询，均为 unavailable，不伪造零。摘要没有用户或订单明细；health 状态可能依赖内建健康检查，非事务级一致快照。

## 后续 Agent Tool 契约草案（本轮未实现工具）

公共只读响应包络：`{observedAt, source, window, status: available|unavailable|error, data, reason?}`。以下均需 ADMIN 或未来单独授予的只读服务身份；每次调用必须记录操作者、工具、允许的窗口和结果状态，不记录密码、Cookie、Session、用户/订单/请求键。返回 unavailable 或 error 时，未来回答必须说明缺失，不能推测值。

| 候选工具 | 参数及最大范围 | 预计数据来源/延迟及输出 | 权限与失败语义 |
|---|---|---|---|
| `get_system_health` | 无；单次当前快照 | Actuator status，`{status}`；实时快照，可能受检查耗时影响 | 只读管理权限；检查异常或依赖不可用返回 error/unavailable，不能当作健康。 |
| `get_purchase_metrics` | `window=process_lifetime`；不接受任意时间范围 | 本进程分类计数及启动生命周期，`{attempts,results,authoritative:false}`；采样时刻近实时 | 不提供订单 ID；进程重启重置，多实例须注明每实例；历史窗口 unavailable。 |
| `get_database_pool_metrics` | 无；单次快照 | 已验证 Hikari gauge，`{active,idle,pending,max}`，单位连接数；近实时 | 缺失或多 pool 未明确聚合时 unavailable，不返回 URL、用户名或 SQL。 |
| `get_recent_error_summary` | 预留 `window<=24h`；当前不实现 | 将来需有受控日志/时间序列存储，`{countsByFixedCategory}`，延迟取决于采集 | 当前始终 unavailable；禁止将当前内存计数伪装为过去 24 小时。 |
| `get_operational_diagnostics` | 无；单次当前快照 | 当前管理员摘要的健康、累计计数、连接池与缺失项 | 明确各字段来源和窗口，不允许自由 SQL、库存调整或账号管理。 |

## 验证与限制

O01–O22 实际结果、权限测试、真实 MySQL 对账、受控故障等级、日志与回归见 [独立审验](reviews/phase-4.4-review.md)。真实 HTTP 测试与 MockMvc 业务回归分别记录；外部 Prometheus、Grafana 和分布式 tracing 均未部署。新指标、日志、直方图和诊断请求都有资源开销，本轮没有受控 A/B 性能测试，不能声称零开销。未解决认证/限流/HTTPS、历史存储、集中日志脱敏、跨实例聚合和事务事实对账前，不能将草案工具交给自主 Agent 执行生产决策或自动处置。
