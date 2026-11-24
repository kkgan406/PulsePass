# 同步购票与订单查询（本地演示）

> Phase 4.2 更新：本地订单请求现从 Session 认证上下文获取身份，活动和票种写入要求管理员。当前认证契约与安全限制见 [Phase 4.2](23-authentication-authorization.md)。

> Phase 4.1 更新：订单写入和查询默认拒绝未认证访问；购票还要求幂等键。以下是 Phase 1 本地演示的历史描述，当前契约与限制见 [Phase 4.1 集成](22-purchase-idempotency-integration.md)。

当前无认证、授权或用户注册接口，传入的 `userId` 仅用于本地演示，不是可信身份；不要将购票或订单查询接口公开。测试用户应在隔离测试库中受控创建。默认仅监听 127.0.0.1。

`POST /api/v1/purchases`：

```json
{"userId": 1001, "ticketTypeId": 2001}
```

用户和票种 ID 均须为正的 Java long。成功返回 201 和订单 Location，例如：

```json
{"orderId":1,"activityId":10,"ticketTypeId":2001,"userId":1001,"status":"CONFIRMED","priceSnapshot":199.50,"createdAt":"2030-01-01T00:00:00Z"}
```

`GET /api/v1/orders/{id}` 返回相同订单信息和 200；不存在返回 404。订单查询没有所有权授权，仅供本地使用。

购票在一个 MySQL 事务内检查用户，按活动、票种顺序对主键行加共享锁，然后以数据库 UTC 时间检查 `[sale_starts_at,sale_ends_at)`。活动和票种均须为 ON_SALE；价格来自锁定的票种记录。每次只购买一张：先检查活动维度有效订单，再通过条件 UPDATE 扣一张库存，并插入 CONFIRMED 订单；数据库唯一索引是最终一人一单保障。订单失败时库存更新随事务回滚。CONFIRMED 表示票务资格，非支付成功。

HTTP 状态及错误内容：400 参数错误；404 用户、票种或订单不存在；409 `Not on sale`、`Outside sale window`、`Active order already exists`、`Sold out` 或票种活动变化；500 `Internal server error` 表示意外数据库或服务错误。库存记录缺失视为内部数据错误，不当作售罄。数据库死锁、锁等待超时及连接异常不自动重试；提交结果未知时应先查证，不能盲目重新下单。

售票资格以锁定后数据库时间为准，事务可能在售票结束后提交。未来活动状态、售票时间、票种价格或状态修改必须按活动→票种顺序对相同行加排他锁；目前没有对应管理更新接口。一人一单不是完整请求幂等；取消及库存返还见 [订单取消](09-order-cancellation.md)，请求幂等键、支付、正式身份与授权均未实现。
