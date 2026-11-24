# Phase 4.3 独立审验

## 结论：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。隔离 MySQL + RabbitMQ 的受控实验和原业务回归通过；范围仅是 test 源集单节点原型，不支持将其直接投入正式订单链路。M20 的真实 MySQL 停机、跨节点 Broker 故障及其他未列故障没有实测，不能据此宣称生产级可靠消息或吞吐提升。

## Git、环境及隔离

起始分支 `experiment/phase-4-reliable-order-events`，HEAD `86d7ce3 feat: add authenticated identity and role-based authorization`，工作区干净，remote 无输出；执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`。结束仍为相同分支和 HEAD，变更未暂存/提交/推送。

Windows 11、Temurin 21.0.13.1+2、Maven Wrapper 3.9.16、Spring Boot 3.5.7、MySQL 8.4.7、Docker Engine 29.9.2 / Compose 5.6.1。RabbitMQ 镜像及实际 server 版本 `rabbitmq:3.13.7-management` / 3.13.7；RabbitMQ Java client 5.25.0 **test scope**，依赖解析退出 0、日志 `backend/target/phase43-dependencies.log`。专用 Compose project/network/volume 为 `pulsepass-phase43-mq`，本机 AMQP 5673、管理 15673，均只绑定 127.0.0.1；随机非 guest 凭据放在 Git 忽略的 `.env.phase43`，不列在日志。单节点 durable classic queue、durable direct exchange、独立死信 exchange/queue、持久消息、mandatory 和 publisher confirm、手动 ACK；这些不是高可用或 TLS 配置。

MySQL 仅连 `127.0.0.1:3309/pulsepass_bench`，启动前检查库名及版本，创建 `phase43_*` 专用表；回归测试连接 `127.0.0.1:3308/pulsepass_test`。每次 run UUID 对应隔离队列和实验库存；不删除历史数据、队列或卷。只对 `pulsepass-phase43-mq-rabbitmq-1` 做受控 stop/start，不停止共享 MySQL 或其他 Redis。生产源码、正式事务/HTTP、V1–V5、Session 和性能结果未修改。

## M01–M22

| ID | 结果 | 本轮证据与边界 |
|---|---|---|
| M01 | PASS | 实验订单、库存和 Outbox 同事务提交；独立 SQL 审计。 |
| M02 | PASS | 订单事务受控回滚，无新增订单/Outbox、库存恢复。 |
| M03 | PASS | 同请求顺序重放同订单与 eventId，不产生新事件；未证明实验同请求并发重放。 |
| M04 | PASS | RabbitMQ 返回 confirm、mandatory 未退回后才将 Outbox 标记 PUBLISHED；另解绑专用队列，实际确认不可路由时保留 PENDING，恢复绑定后才发布。 |
| M05 | PASS | 实际停止专用 Broker，发送失败后 Outbox 保持 PENDING。 |
| M06 | PASS | 重启专用 Broker 后第二次认领发布成功并消费。 |
| M07 | PASS | AMQP 本机代理截获 Broker `basic.ack` confirm 后重置客户端，Outbox 重试产生两条消息、一个副作用；非自然网络故障。 |
| M08 | PASS | 独立发布 JVM 认领后被强制终止，租约真实到期后新 JVM 发布成功。 |
| M09 | PASS | 两发布器竞争每轮 6 条、共三轮；各轮 6 条 PUBLISHED、6 条去重及副作用，无卡住。旧 token 被拒绝，耗尽租约进入 FAILED。 |
| M10 | PASS | 真实 Broker 消费，去重与审计共同提交后手动 ACK，队列归零。 |
| M11 | PASS | 相同 eventId 重复投递，审计副作用一次。 |
| M12 | PASS | 独立消费者在 DB commit 后 ACK 前被终止，新 JVM 收到重投并去重。 |
| M13 | PASS | 独立消费者在 DB commit 前被终止，连接关闭后重投，新 JVM 正确处理。 |
| M14 | PASS | 新 JVM 重读 MySQL 去重记录并将重投判为 DUPLICATE。 |
| M15 | PASS | 非法 JSON 被 reject 到独立 DLQ。 |
| M16 | PASS | 受控持续失败经两次确认重发、第三次入 DLQ；重发确认持续未知时的反复重投未验证。 |
| M17 | PASS | 实验取消和重购保留不同订单、各自创建/取消事件及审计；未修改正式取消。 |
| M18 | PASS | 在受控逆序中先送取消、后送创建；追加式审计保留三条事件，不维护会被乱序覆盖的状态投影。 |
| M19 | PASS | 消息确认后停止并重启专用单节点 Broker，持久队列中仍有消息并可消费；非节点丢失或集群恢复。 |
| M20 | PASS | 通过未监听的本机 MySQL 端口造成真实连接失败，未错误标记处理成功，确认重发后恢复；**真实 MySQL 进程停机 NOT RUN**。 |
| M21 | PASS | 10 条 backlog 可测量，消费后 0，单次 288ms；不是吞吐基准。 |
| M22 | PASS | 不同 run UUID、队列和数据相互隔离，多次运行保留各自记录。 |

M20 的 PASS 仅覆盖端点不可用路径；真实 MySQL 进程停机为 **NOT RUN**，不能把模拟端点失败表述为实际停机。

## 故障与确认的具体证据

最终完整日志 `backend/target/phase43-final.log`：

- confirm 丢失 run `eeb2d5e4-9704-4405-a79a-63a8a1d27f0a`，event `54259cfe-5963-4717-93e0-33cc109276eb`；代理截获 Broker 的 AMQP `basic.ack` 后关闭客户端，队列已有 1 条，Outbox 回到 PENDING，重发后队列 2 条，去重及副作用各 1。它不同于发送后人为丢弃 Java 返回值。
- 发布器 run `71c7b43d-e63e-4cff-ba6f-25dc116cca31`：PID 29168 在 `READY CLAIM` 被终止退出 1；租约到期，新 PID 30780 退出 0，第二次认领发送并收到 confirm。
- 消费者提交前 run `b788b8e6-66b4-469f-a4ca-f606ed037753`：PID 6856 被终止退出 1，DB 无副作用，新 PID 42052 重投处理成功。提交后 ACK 前 run `8b723ee7-99f2-4304-acd4-06d44c3a7fd4`：PID 26824 被终止，新 PID 41688 返回 DUPLICATE；各为一份审计副作用。Broker 的 unacked 消息随连接消失重投，不把一次 JVM 对象重建称为进程重启。
- 实际 Broker 不可用及重启 run `0872d621-0315-464e-ac47-17ca58b4faac`：专用容器 stop/start 命令均退出 0，停止时发送失败、恢复后发布确认；再次重启后已确认的持久消息仍有 1 条，之后消费成功。
- 双发布器 run `5cfd34f5-56b8-4a71-bd6f-dcf86d427f1f`、`2f0cbb0a-34c1-4155-b58a-17ff70c303d4`、`d9d6e1cd-8064-4801-badc-d513adf5e964` 各有 6 次确认与 6 条不同审计；本次不据此推导任意故障调度。
- token/租约 run `91f7c0d8-b726-4178-b132-dc9c34e2a954`：人工将租约设为过期，旧 owner 的条件更新被拒，第三次过期最终 FAILED；此测试验证状态机，不等于真实 lease 时间漂移或时钟故障。

## 独立 MySQL 和 Broker 审计

最终 `docker exec pulsepass-phase21-bench-mysql-1` 在容器内只读执行 MySQL 查询，退出 0，日志 `backend/target/phase43-audit-final.log`。列为 run、初始库存、可用、有效订单、Outbox、PUBLISHED、FAILED、去重、审计：

```text
91f7c0d8-b726-4178-b132-dc9c34e2a954  1 0 1 1 0 1 0 0
5cfd34f5-56b8-4a71-bd6f-dcf86d427f1f  6 0 6 6 6 0 6 6
eeb2d5e4-9704-4405-a79a-63a8a1d27f0a  1 0 1 1 1 0 1 1
4a050656-960e-4499-b8c2-08629b84050f  2 0 2 2 2 0 1 1
aee68a7e-316d-4cd1-9437-53a9313c4ccf 10 0 10 10 10 0 10 10
```

故障 run `4a050656-960e-4499-b8c2-08629b84050f` 有一条有效事件经三次失败进入 DLQ，另有一条非法消息入 DLQ；PUBLISHED 2 而消费仅 1，正好说明发布确认不等于消费完成。`91f7...` 是故意耗尽并保留 FAILED 的事件。全表中已提交订单缺失 ORDER_CREATED 的数目为 0，库存守恒违例为 0；全表包含历史运行及首次失败后的实验数据。

独立执行 `docker exec pulsepass-phase43-mq-rabbitmq-1 rabbitmqctl list_queues -p / name messages_ready messages_unacknowledged durable`，退出 0，日志 `backend/target/phase43-broker-final.log`；上述失败 run 的死信队列 ready=2、unacked=0、durable=true，业务队列 ready=0；其他所列 run 业务和死信队列均 ready=0、unacked=0、durable=true。不同系统的查询不是原子快照，结论限定于测试停止后的稳定窗口。

## 命令、测试与已发现问题

使用 `.local/jdk21/jdk-21.0.13.1+2`、`.env` 和忽略的 `.env.phase43` 设置测试环境，在 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ReliableOrderEventsIT,AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

最后代码变更后退出 0，Tests run 66、Failures 0、Errors 0、Skipped 0：Phase 4.3 实验 10 项，原 Phase 4.2 相关回归 56 项；日志 `backend/target/phase43-final.log`。原业务 MockMvc 测试保持原有 test fixture 和过滤器范围，认证另由真实 HTTP 与安全过滤器测试覆盖。Phase 3 Redis/Shadow 故障测试本轮 NOT RUN；历史结果不计作本轮通过。

首轮 `phase43-first.log` 退出 1：Broker 返回 AMQP LongString，测试误用 Java String 比较；修正后 `phase43-second.log` 仍退出 1，双发布器真实触发 MySQL 1213 死锁。增加仅在确认回滚后的有界认领重试并使用 READ COMMITTED，`phase43-third.log` 退出 0、8 项通过；增加旧 token、重试耗尽及不可路由测试后运行最终 66 项。两个失败日志均保留，不能以最终通过抹去中间故障。

## 结论与部署阻断

研究 A/B/C 后建议保留同步订单，只有存在明确下游业务需求时才继续正式 Outbox 的独立设计；无需因此转向异步下单。未覆盖真实 MySQL 进程停机、Broker 节点或磁盘永久丢失、多节点分区、TLS、持续重复确认丢失、网络半开、生产身份和审计、消息 Schema 演进及跨系统对账。FAILED/DLQ 必须有人工处置、重驱与告警，真实下游投影必须设计顺序/版本；本实验没有生产级后台调度或可用性证明。RabbitMQ 3.13.7 和单节点 classic 配置仅为固定版本实验，不是生产选型承诺。

本轮文件清单：修改 `backend/pom.xml`（仅添加 test-scope RabbitMQ 客户端）；新增 `infra/compose.phase43.yaml`；测试 `backend/src/test/java/com/pulsepass/outboxlab/OutboxLab.java`、`ConfirmDropProxy.java`、`OutboxLabChild.java`、`ReliableOrderEventsIT.java`；新增 `docs/24-mq-feasibility-and-outbox-lab.md` 和本审验。`git diff --stat` 不包括未跟踪文件。`.env.phase43` 为被忽略的本机凭据文件，不属于交付的源码；实验队列和卷均保留。结束后 `docker compose --env-file .env.phase43 -f infra/compose.phase43.yaml ps` 退出 0，专用容器 healthy。

可复核的只读 SQL（实际审计将状态和 UUID 以等价十六进制字面量传给容器内 MySQL CLI）：

```sql
SELECT i.run_id,i.initial_stock,i.available,
 (SELECT COUNT(*) FROM phase43_orders o WHERE o.run_id=i.run_id AND o.status='CONFIRMED') AS active_orders,
 (SELECT COUNT(*) FROM phase43_outbox x WHERE x.run_id=i.run_id) AS events,
 (SELECT COUNT(*) FROM phase43_outbox x WHERE x.run_id=i.run_id AND x.state='PUBLISHED') AS published,
 (SELECT COUNT(*) FROM phase43_outbox x WHERE x.run_id=i.run_id AND x.state='FAILED') AS failed,
 (SELECT COUNT(*) FROM phase43_consumed_events x WHERE x.run_id=i.run_id) AS consumed,
 (SELECT COUNT(*) FROM phase43_audit_events x WHERE x.run_id=i.run_id) AS effects
FROM phase43_inventory i
WHERE i.run_id IN ('eeb2d5e4-9704-4405-a79a-63a8a1d27f0a','aee68a7e-316d-4cd1-9437-53a9313c4ccf',
 '4a050656-960e-4499-b8c2-08629b84050f','91f7c0d8-b726-4178-b132-dc9c34e2a954','5cfd34f5-56b8-4a71-bd6f-dcf86d427f1f')
ORDER BY i.run_id;
SELECT COUNT(*) FROM phase43_orders o LEFT JOIN phase43_outbox x
 ON x.aggregate_id=o.order_id AND x.event_type='ORDER_CREATED' WHERE x.event_id IS NULL;
SELECT COUNT(*) FROM phase43_inventory i WHERE i.initial_stock<>i.available+
 (SELECT COUNT(*) FROM phase43_orders o WHERE o.run_id=i.run_id AND o.status='CONFIRMED');
```
