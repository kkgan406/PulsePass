# 订单约束与状态

## 当前状态

`CONFIRMED` 表示票务资格已确认，是唯一的有效状态，不表示已付款；`CANCELLED` 表示已取消、无效，保留历史。当前一次购买一张票；允许取消并重新抢票，取消必须在同一事务将 CONFIRMED 条件更新为 CANCELLED 并返还一张对应库存，重复取消不得重复返还；若库存返还失败则回滚状态变更。本地演示采用活动开始前截止规则，身份仅为客户端传入 ID 的匹配检查，正式权限待设计，详见 [订单取消](09-order-cancellation.md)。未来可能考虑 PENDING、TIMEOUT、COMPENSATING，目前均未设计或实现；新增有效状态时须同步迁移生成列表达式、CHECK 和相关测试。

## 方案比较

| 方案 | 保障与局限 | 取消后重购与并发 |
| --- | --- | --- |
| A：UNIQUE(user_id, activity_id) | 数据库保证历史上也只能有一笔；过度限制，无法保留多笔历史。 | 取消后仍占用键，不能重购；并发插入只有一个成功。 |
| B：状态生成列 + UNIQUE(user_id, active_activity_id) | CONFIRMED 映射 activity_id，CANCELLED 映射 NULL；数据库保证最多一笔有效订单，保留历史。 | 取消提交后可重购；并发插入相同非 NULL 键时，一个成功，其他等待后冲突或在前者回滚后继续。取消与购买竞争同一唯一键时以数据库锁和提交结果为准。 |
| C：先 SELECT 再 INSERT | 仅是体验优化，不保证并发安全；两个事务可能都查不到并插入。 | 无数据库唯一约束时并发可产生重复有效订单，取消后也同样存在风险。 |

推荐 B。MySQL 唯一索引允许多个 NULL；这里 user_id 非空，只有无效订单的生成列为 NULL。表达式必须覆盖全部有效状态，状态本身由 NOT NULL 和 CHECK 限制。唯一冲突应识别具体索引，回滚整个购票事务（包括已扣库存），再返回重复订单；其他唯一冲突不得误报。预查询不能代替最终约束。

订单冗余 activity_id 是为了按活动而非票种限制一人一单。`ticket_types` 的 UNIQUE(activity_id, id) 与 `orders(activity_id, ticket_type_id)` 的组合外键保证订单活动与票种所属活动一致，另有 orders.user_id 和 activity_id 的外键。不要只校验两个 ID 分别存在。所有方案仅为设计，尚未经 MySQL 验证。
