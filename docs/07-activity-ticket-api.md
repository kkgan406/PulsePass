# 活动与票种 API（本地演示）

服务默认仅监听 `127.0.0.1`。接口没有身份认证或权限控制，仅用于本地开发，不应公开。初次启动会对 `DB_URL` 指向的库执行 Flyway，需先确认目标库安全。

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| POST | `/api/v1/activities` | 创建活动 |
| GET | `/api/v1/activities/{id}` | 查询活动 |
| GET | `/api/v1/activities?page=0&pageSize=20` | 按 ID 升序分页；page 从 0 开始，pageSize 1–100 |
| POST | `/api/v1/activities/{id}/ticket-types` | 事务性创建票种及初始库存 |
| GET | `/api/v1/activities/{id}/ticket-types` | 按 ID 升序列出活动票种 |
| GET | `/api/v1/ticket-types/{id}` | 查询票种及库存 |

活动创建 JSON 示例：

```json
{"name":"音乐节","startsAt":"2030-02-01T08:00:00.123+08:00","saleStartsAt":"2030-01-01T08:00:00+08:00","saleEndsAt":"2030-01-31T08:00:00+08:00","status":"DRAFT"}
```

票种创建 JSON 示例：

```json
{"name":"普通票","price":199.50,"initialStock":100,"status":"ON_SALE"}
```

创建返回 201 和 `Location`，查询返回 200；参数错误 400，资源不存在 404，活动关闭或同活动票种名称重复 409，意外错误 500。错误响应示例 `{"error":"Invalid request"}`；不向客户端返回 SQL 和堆栈。

创建活动响应示例：

```json
{"id":1,"name":"音乐节","startsAt":"2030-02-01T00:00:00.123Z","saleStartsAt":"2030-01-01T00:00:00Z","saleEndsAt":"2030-01-31T00:00:00Z","status":"DRAFT"}
```

票种响应示例：`{"id":1,"activityId":1,"name":"普通票","price":199.50,"status":"ON_SALE","total":100,"available":100}`。活动状态为 `DRAFT` 或 `ON_SALE` 时可新增票种，`CLOSED` 不可；票种状态为 `ON_SALE` 或 `CLOSED`。名称比较由 MySQL `utf8mb4_0900_as_cs` 决定。库存是 0 到 2147483647 的整数；价格为 0 至 99999999.99、最多两位小数。

时间必须含 UTC 偏移，最多毫秒精度、转换到 UTC 后年份在 1000–9999；数据库 `DATETIME(3)` 按 UTC 存取，响应使用 UTC。ID 接受 Java `long` 的正数范围（1 到 9223372036854775807），小于 MySQL `BIGINT UNSIGNED` 的上限；业务数据不应使用其余区间。

未实现活动状态变更、抢票、订单、库存修改和认证。票种与库存创建在同一事务中；尚未验证与未来活动状态更新之间的并发协议。
