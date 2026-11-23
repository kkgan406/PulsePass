# 数据库逻辑设计

本设计面向 MySQL 8.0.16 或更高版本的 InnoDB，以确保 CHECK 约束生效；尚未执行 DDL 或连接数据库。所有表和约束名称为设计名称。ID 采用 BIGINT UNSIGNED 自增主键，应用侧以 64 位数处理并约定范围；外键列类型和无符号属性必须与被引用列一致。删除使用 RESTRICT，避免删除交易历史；更新主键不允许。所有字段默认 NOT NULL，除非特别注明。

## 字段

### users

| 字段 | 类型 | 约束及用途 |
| --- | --- | --- |
| id | BIGINT UNSIGNED | PK，AUTO_INCREMENT，用户标识 |
| created_at | DATETIME(3) | 创建时间 |

### activities

| 字段 | 类型 | 约束及用途 |
| --- | --- | --- |
| id | BIGINT UNSIGNED | PK，AUTO_INCREMENT |
| name | VARCHAR(128) | 活动名称 |
| starts_at | DATETIME(3) | 活动开始时间 |
| sale_starts_at | DATETIME(3) | 销售开始，含边界 |
| sale_ends_at | DATETIME(3) | 销售结束，不含边界；CHECK sale_starts_at < sale_ends_at |
| status | VARCHAR(16) | CHECK IN ('DRAFT','ON_SALE','CLOSED') |

### ticket_types

| 字段 | 类型 | 约束及用途 |
| --- | --- | --- |
| id | BIGINT UNSIGNED | PK，AUTO_INCREMENT |
| activity_id | BIGINT UNSIGNED | FK → activities.id |
| name | VARCHAR(64) | 票种名称 |
| price | DECIMAL(10,2) | 当前单价，CHECK price >= 0 |
| status | VARCHAR(16) | CHECK IN ('ON_SALE','CLOSED') |

UNIQUE(activity_id, id) 提供组合外键的被引用键；UNIQUE(activity_id, name) 避免同一活动的票种重名。名称的大小写和尾空格比较由最终字符集、排序规则决定，需在 DDL 中明确。

### inventories

| 字段 | 类型 | 约束及用途 |
| --- | --- | --- |
| id | BIGINT UNSIGNED | PK，AUTO_INCREMENT |
| ticket_type_id | BIGINT UNSIGNED | FK → ticket_types.id，UNIQUE |
| total | INT | 核定总量，CHECK total >= 0 |
| available | INT | 可售量，CHECK available >= 0 AND available <= total |

唯一外键保证每票种至多一条库存，不能保证至少一条；创建票种和库存必须在同一事务完成，并对缺失记录告警。调整总量也需事务控制，不能仅凭 CHECK 保证已售数量的业务正确性。

### orders

| 字段 | 类型 | 约束及用途 |
| --- | --- | --- |
| id | BIGINT UNSIGNED | PK，AUTO_INCREMENT |
| user_id | BIGINT UNSIGNED | FK → users.id |
| activity_id | BIGINT UNSIGNED | FK → activities.id，活动维度约束 |
| ticket_type_id | BIGINT UNSIGNED | 与 activity_id 组成外键，引用 ticket_types(activity_id, id) |
| price_snapshot | DECIMAL(10,2) | 下单时单价，CHECK price_snapshot >= 0 |
| status | VARCHAR(16) | CHECK IN ('CONFIRMED','CANCELLED') |
| active_activity_id | BIGINT UNSIGNED，允许 NULL | STORED 生成列：CONFIRMED 时为 activity_id，否则为 NULL；不可由应用写入 |
| created_at | DATETIME(3) | 订单创建时间 |

UNIQUE(user_id, active_activity_id) 保障每用户每活动至多一笔 CONFIRMED；CANCELLED 生成 NULL，允许保留多笔历史记录。组合外键同时验证活动与票种匹配；单独两个外键不够。状态 CHECK 和 NOT NULL 防止未知状态绕过唯一约束。约束在 [订单约束](05-order-constraints.md) 中详述。

金额采用 DECIMAL 而非浮点数，避免二进制浮点误差；价格范围和币种假设人民币、最大值 99999999.99，范围调整需迁移。状态采用字符串和 CHECK，便于阅读且约束取值。时间统一存 UTC 的 DATETIME(3)，应用负责转换，售卖判断以数据库当前 UTC 时间为准；DATETIME 本身不保存时区。需要确保所有连接的时区和时间来源一致。

## 关系与索引

```mermaid
erDiagram
    USERS ||--o{ ORDERS : places
    ACTIVITIES ||--o{ TICKET_TYPES : contains
    TICKET_TYPES ||--|| INVENTORIES : has
    ACTIVITIES ||--o{ ORDERS : includes
    TICKET_TYPES ||--o{ ORDERS : selected_in
    USERS {
        bigint id PK
        datetime created_at
    }
    ACTIVITIES {
        bigint id PK
        varchar name
        datetime starts_at
        datetime sale_starts_at
        datetime sale_ends_at
        varchar status
    }
    TICKET_TYPES {
        bigint id PK
        bigint activity_id FK
        varchar name
        decimal price
        varchar status
    }
    INVENTORIES {
        bigint id PK
        bigint ticket_type_id FK
        int total
        int available
    }
    ORDERS {
        bigint id PK
        bigint user_id FK
        bigint activity_id FK
        bigint ticket_type_id FK
        decimal price_snapshot
        varchar status
        bigint active_activity_id
        datetime created_at
    }
```

除主键和上述唯一索引外，`orders(activity_id, ticket_type_id)` 支撑组合外键及按票种查订单；`orders(user_id, created_at)` 支撑用户历史订单查询；`ticket_types(activity_id, id)` 支撑活动票种查找与组合引用。外键所需索引应显式命名，避免重复索引；具体执行计划在实现后实测。ER 图中活动到订单和票种到订单两条线由组合外键共同保证。票种与库存业务上恰好一对一，但数据库声明约束仅保障至多一条。
