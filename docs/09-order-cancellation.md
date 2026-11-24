# 订单取消（仅本地演示）

> Phase 4.2 更新：本地订单请求现从 Session 认证上下文获取身份，活动和票种写入要求管理员。当前认证契约与安全限制见 [Phase 4.2](23-authentication-authorization.md)。

> Phase 4.1 更新：订单写入和查询默认拒绝未认证访问；购票还要求幂等键。以下是 Phase 1 本地演示的历史描述，当前契约与限制见 [Phase 4.1 集成](22-purchase-idempotency-integration.md)。

`POST /api/v1/orders/{id}/cancel`，请求 `{"userId":1001}`。ID 为正的 Java long。首次成功返回 200 和状态为 `CANCELLED` 的订单；参数错误 400，订单不存在 404，用户 ID 不匹配 403 `ORDER_FORBIDDEN`，重复取消 409 `ORDER_ALREADY_CANCELLED`，活动已开始 409 `CANCELLATION_DEADLINE_PASSED`，状态或关联冲突 409 `ORDER_STATE_CONFLICT`，数据库或库存异常返回安全的 500。

客户端 `userId` 只是演示匹配，不是身份认证。服务默认监听本机，不得将无认证的购票、取消、订单查询公开；正式系统必须从认证上下文确定身份并授权。

状态机只允许通过该接口将 `CONFIRMED → CANCELLED`，历史订单保留；没有直接恢复接口。成功取消后用户可通过正常购票创建新的订单。状态条件更新防止重复返还，但不构成带 Idempotency-Key 的完整请求幂等：重复请求返回 409。未实现支付、退款或订单超时。数据库本身没有禁止其他直接 SQL 把 CANCELLED 改回 CONFIRMED，因此所有写入路径必须遵守该状态机。

取消截止以锁定活动的 `starts_at` 和事务内数据库 `UTC_TIMESTAMP(3)` 判定：当前时间严格早于开始时间才允许取消，达到或超过即拒绝。客户端不能指定判断时间；这是本阶段演示规则，不是支付退款政策。

取消事务先普通读取订单定位关联，再依次对活动、票种取主键共享锁，按票种唯一键对库存 `FOR UPDATE`，对订单主键 `FOR UPDATE`；在锁下重新校验身份、归属、状态和截止时间。然后执行 `UPDATE orders SET status='CANCELLED' WHERE id=? AND status='CONFIRMED'`，及 `UPDATE inventories SET available=available+1 WHERE ticket_type_id=? AND available<total`。两次更新必须各影响一行，否则抛异常并整体回滚；库存缺失和库存已满分别作为内部数据错误记录，不视作取消成功。

购票为活动共享锁→票种共享锁→库存更新→订单插入；取消先锁库存再锁订单，使这两条路径对同一库存优先，减少反向持锁。普通定位查询在 REPEATABLE READ 下为快照读，`FOR SHARE`/`FOR UPDATE` 为当前读；不得用前者替代锁后复核。未来活动开始时间、状态和票种价格等修改必须按活动→票种顺序对相同行获取排他锁。唯一索引及未来写入路径仍可能产生死锁，锁等待超时和死锁均不能视为业务成功，也不自动重试；提交结果未知应先查证。
