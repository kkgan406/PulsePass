# Phase 4.3：MQ 可行性与可靠订单事件实验

## 现有事实与目标

正式购票仍为同步 MySQL 交易：身份来自 Session，`IdempotentPurchaseService` 在同一个事务中认领请求、调用 `PurchaseService` 校验活动和售票窗口，按活动→票种→库存→订单的顺序扣库存、创建订单并保存成功快照。提交后 HTTP 201 表示订单资格已确认，不代表付款完成；同键重放返回原快照而不创建新订单。取消将原订单标为 CANCELLED 并返还库存，重购是新订单。Phase 4.2 仅为本地 Session 认证，仍有 HTTPS、限流等部署限制。Phase 2 的 MySQL 基线与锁等待证据表明库存行是热点之一；旧 k6 数据不是本轮 MQ 性能结果。Redis Shadow 仍冻结为非权威研究。

本轮只在 test 源集和 `pulsepass_bench.phase43_*` 表研究订单事件；没有修改正式交易、HTTP 语义、Flyway 或生产启动路径。事件消费者只写隔离审计表，不处理支付、短信或真实用户通知。

## 方案比较

| 维度 | A 全部同步 | B 同步订单 + Outbox 异步事件 | C 持久接收 + MQ 异步创建订单 |
|---|---|---|---|
| HTTP | 201 表示订单已提交 | 201 语义不变，事件稍后处理 | 通常 202 表示已接收，另查最终结果；不能把接收称为购票成功 |
| 库存及状态 | MySQL 原事务和唯一约束 | 订单/库存/Outbox 同事务；仍有热点 | 消费者仍须执行库存事务；需持久接收、排队、处理中、成功/失败等状态 |
| 热点及性能 | 已测基线；库存行竞争 | 不去除该锁，额外 Outbox 写和后台流量；无本轮吞吐测量 | 排队可改变到达曲线，但不自动移除行锁，也可能增加延迟和积压 |
| 幂等、补偿、对账 | 请求幂等；提交未知需查询 | 还需发布确认、重复消费去重、死信及对账 | 同样需要，并须处理排队、售罄、超时、取消与补偿 |
| 观察和恢复 | 相对简单，关注数据库错误和库存 | 增加 backlog、租约、确认、失败和延迟指标及恢复运维 | 需完整请求生命周期、队列等待、消费结果及对账，复杂度更高 |
| 展示与成本 | 展示事务/锁/基线，成本最低 | 可展示事务消息边界和故障证据，成本中等 | 可展示异步状态机，但未有需求和性能证据支撑较高成本 |

当前建议 A 作为正式基线，B 作为本轮隔离实验；没有可靠的业务需求证明 C 的订单创建异步化值得引入。将 B 集成正式订单前必须有真实的下游需求、事务边界/容量分析和本实验未覆盖的故障验证。

RabbitMQ 适合当前单机 AMQP、路由、publisher confirm、手动 ACK 和死信研究，部署相对简单；Kafka 的持久分区日志、重放和大规模流处理更适合多消费者与长期事件流，但涉及分区顺序、offset、保留和集群运维。本轮选择 RabbitMQ，不代表已做二者性能或可靠性对比。

## 环境与事件模型

独立 Compose 项目 `pulsepass-phase43-mq` 使用实际验证 `rabbitmq:3.13.7-management`，本机 `127.0.0.1:5673` / `127.0.0.1:15673`，专用网络和 `phase43_rabbit_data` 卷。`.env.phase43` 被忽略，需本机设置 `PHASE43_RABBIT_USER`、`PHASE43_RABBIT_PASSWORD`，不能使用 guest；更换容器环境不会自动更改已有卷里的账户。客户端 `amqp-client` 5.25.0 是 Maven test scope；非默认应用配置，没有自动启动消费者。测试要求本机 MySQL 8.4.7 `pulsepass_bench` 和上述 Broker；所有 run 使用 UUID、独立队列/交换机、专属数据，不删除历史。该单节点 classic queue 非高可用集群，端口未开启 TLS，只可用于本机实验。

`phase43_inventory` 与 `phase43_orders` 模拟库存和订单；`phase43_outbox` 包含 eventId、runId、aggregateId、eventType、schemaVersion、JSON payload、状态、尝试次数、认领 token 和租约；`phase43_consumed_events` 及 `phase43_audit_events` 以 `(consumerName,eventId)` 去重和存审计。订单创建/库存扣减/ORDER_CREATED 事件在同一 InnoDB 事务，回滚则三者都撤销；同请求顺序重放读取原订单和 eventId，数据库唯一索引限制每订单同类事件。取消和库存返还与 ORDER_CANCELLED 同事务。消息包含版本、类型、事件、订单和实验 run 标识，不包含密码、Cookie、Session 或用户个人资料。

## 发布、消费及故障语义

每个 run 建立 durable direct exchange、durable classic queue、独立 durable 死信 exchange/queue，使用 routing key `event`；消息 deliveryMode=2。发布器先在 MySQL 按 run 使用 `FOR UPDATE SKIP LOCKED` 认领，带随机 owner token、两秒实验租约和最多三次尝试；提交认领后才发布，使用 mandatory、return 检查及 publisher confirm。只有确认且未退回才按当前 token 条件更新 PUBLISHED。网络异常和确认未知可能已送达，事件回 PENDING 或达到上限 FAILED，不删除记录；过期认领可被新 token 接手，过期且耗尽上限转 FAILED，需人工检查/重驱。认领的 1213/1205 仅在明确回滚后最多重试三次，认领提交未知则停止并等待租约，不盲目确认。旧持有者即使失效仍可能发送重复消息，但不能用旧 token 标记新认领成功。

PUBLISHED 只表示该发布尝试收到 Broker 确认且未退回，**不表示消费者完成**，也不证明跨故障域永久保存。消费者使用 RabbitMQ `basicGet` 和手动 ACK，解析并验证事件版本、run、事件类型、UUID 和 messageId；在一个本地 MySQL 事务插入去重记录及审计副作用，提交后 ACK。重复事件不重复写副作用；事务异常不以处理成功 ACK。临时故障在确认已重新发布后 ACK 原消息，消息头计数最多三次，随后 reject 到死信；非法消息直接 reject 到死信。若重发确认本身不确定则不 ACK 原消息，可能重复或反复重投，生产需要退避、告警和运维策略；classic queue 的死信转发本身不等于跨节点可靠投递。

整体为受控条件下的 **at-least-once 投递及数据库局部幂等副作用**，不是 exactly-once。Broker confirm 不等于 consumer ACK，consumer ACK 也不等于外部系统业务完成。审计仅追加不可变事件，不覆盖订单状态，因此取消事件先于创建事件时不会把状态错误地写回旧值；真实状态投影仍需版本、顺序和补偿设计。

## 实测、对账与取舍

M01–M22 逐项、真实/模拟故障分类、命令及审计详见 [独立审验](reviews/phase-4.3-review.md)。实验实际启动/重启独立 RabbitMQ、用网络代理丢弃 Broker 的 AMQP publisher ack、强制终止独立发布器与消费者进程，并在三轮双发布器竞争中核验。数据库端点不可用通过连接受控的未监听本机端口模拟，未停止共享 MySQL。Broker 重启仅验证单节点、持久消息和已有卷；不能推断集群副本、磁盘丢失或网络分区表现。

在选定稳定点，用独立数据库连接对账库存、订单、事件、消费去重与审计，再用 RabbitMQ 管理命令检查队列；这是受控窗口下的观测，不是对所有跨系统状态的原子证明。一个十条积压样本记录了清空耗时，仅验证可观测性，不能作为吞吐基准。Outbox 事务增加写量、索引和后台扫描；真实集成需设计规模化清理、扩容、死信处置、版本和幂等保留期、监控、认证/TLS、HA、Broker 灾备、持续故障和独立系统对账，再做与完整正式购票链路一致的性能对照。
