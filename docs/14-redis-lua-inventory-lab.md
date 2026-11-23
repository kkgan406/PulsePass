# Phase 3.0：独立 Redis + Lua 库存实验

## 背景和职责

Phase 2.3/2.4 捕获单票种库存 UPDATE 的行锁等待；池大小 5/10/20 的短测没有在所有负载下带来稳定收益，详见 [分析](12-performance-bottleneck-analysis.md) 和 [连接池实验](13-hikari-pool-experiment.md)。因此研究 Redis 预扣的正确性，而非宣称解决性能瓶颈。MySQL 仍是正式订单及库存事实来源；本实验完全独立，未创建订单、HTTP 接口或跨系统事务。

## 环境和运行

`infra/compose.redis-lab.yaml` 固定 `redis:7.4.7`，独立项目、网络和命名卷，端口仅 `127.0.0.1:6383`，无密码，仅本机实验。AOF 开启、`appendfsync everysec`，关闭 RDB 定时快照；异常断电仍可能丢失最近写入，磁盘/卷损坏也可能丢数据；不保证生产持久性。禁止对其他实例清库。运行：

```powershell
docker compose -f infra/compose.redis-lab.yaml up -d
Set-Location backend
$env:JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd -B -ntp test '-Dtest=RedisInventoryLabIT'
Set-Location ..
docker compose -f infra/compose.redis-lab.yaml stop
```

停止不删除卷。测试通过后按完整精确键删除本轮数据，不使用通配删除；进程崩溃时可能遗留键，需根据输出 runId 精确核实处理。

## 模型与脚本

每轮 UUID 形成 `pulsepass:lab:{runId}:available` 字符串和 `pulsepass:lab:{runId}:reservations` 哈希；大括号内相同 hash tag 使两键在 Redis Cluster 同槽，集群本轮未测试。`KEYS[1..2]` 是这两个键；`ARGV[1]` 是 1–80 字符的字母数字或连字符 requestId，`ARGV[2]` 是可信调用方提供的初始库存（0 到 10 亿）。调用方必须绑定正确 runId、库存及初始值；脚本不验证键名与初始值的真实性，不能用于不可信客户端。无 TTL，避免在本实验中静默丢失去重记录。

[reserve.lua](../backend/src/test/resources/redis-lab/reserve.lua) 检查参数、类型、整数格式、库存上界和状态，然后按已有 `RESERVED` 返回 `ALREADY_RESERVED`、已有 `RELEASED` 返回 `ALREADY_RELEASED`、无库存返回 `SOLD_OUT`，否则 `DECR` 并 `HSET RESERVED`，返回 `RESERVED`。[release.lua](../backend/src/test/resources/redis-lab/release.lua) 复用检查，缺失记录返回 `NOT_FOUND`，已释放返回 `ALREADY_RELEASED`，库存已满或异常返回 `INVALID_STATE`，否则 `INCR` 并设 `RELEASED`。错误状态、类型或参数返回 `INVALID_STATE`。新尝试必须使用新 requestId。

Lua 在 Redis 内连续执行，其他客户端命令不会在脚本中间穿插。原子执行不等于回滚：预检降低可预见错误，但若第一个写入之后出现 OOM、服务器故障等运行错误，之前写入可能保留，不能认为脚本像数据库事务一样自动撤销；应停止使用并对账，不能盲目补货。

## 测试矩阵与实际结果

Java 21、Lettuce 测试依赖和真实独立 Redis；每个场景三轮，不同 UUID。最多 20 个工作线程，起始门及 Future 均有超时；每个并发请求独立连接。100 请求分批调度，起始门不保证所有请求同时抵达 Redis。返回值实际为 `java.lang.String`。结果由实际 `GET` 和 `HGETALL` 审计，而非只依赖返回计数。逐轮 runId、查询值见[审验](reviews/phase-3.0-review.md)。

| 场景 | 三轮均观察到 |
|---|---|
| A 新请求，初始10 | RESERVED；可用9，活动1 |
| B 初始0 | SOLD_OUT；可用0，活动0 |
| C 重复请求 | RESERVED、ALREADY_RESERVED；可用9，活动1 |
| D/E 释放及重复释放 | RELEASED、ALREADY_RELEASED；可用10，活动0，状态 RELEASED |
| F 两请求竞争1张 | 1 RESERVED、1 SOLD_OUT；可用0，活动1 |
| G 100请求竞争10张 | 10 RESERVED、90 SOLD_OUT；可用0，活动10 |
| H 20线程同一ID | 1 RESERVED、19 ALREADY_RESERVED；可用9，活动1 |
| I 释放与重复请求竞争 | 释放成功；旧ID最终 ALREADY_RELEASED，新ID可预留；守恒 |
| J 键缺失、非法/负数/超上限库存、错误类型、缺失记录、非法ID、错误状态 | 明确拒绝；检查未意外改变库存或创建预留；错误状态保留供诊断，清除注入后守恒 |

每轮有效状态满足 `0 <= available <= initial` 和 `initial = available + count(RESERVED)`；错误注入中的缺失或非法库存使该公式无法计算，修复注入后重新审计。详见审验。JUnit 报告为一个矩阵测试，不应误称为 30 个 JUnit 测试。

## 故障及跨系统边界

- Redis 预留成功、MySQL 未创建订单：会占用库存；需要持久化意图、订单状态查询、超时处理及对账补偿。
- MySQL 已提交但 Redis 确认响应丢失：本轮没有确认操作；结果可能未知，需要按持久业务标识查询 MySQL 并幂等协调，不能盲目释放。
- 客户端重复请求：同一 runId/requestId 在记录存在时去重；记录丢失、过期、跨 run 或参数误绑定不受保护。
- Redis 重启：AOF 可以恢复部分数据，但可能丢失最近写入；未实测重启和恢复。
- Redis 数据丢失：去重及库存状态均可能丢失，需要从可信数据重建并对账，不能只靠 Lua。
- 预留记录过期：当前没有 TTL；未来若过期，旧请求可能再次扣减，必须先设计可恢复的状态和过期策略。
- 重复释放：记录存在且未被篡改时不会重复增加库存；网络超时后仍需查询状态。
- Java 进程预留后崩溃：Redis 记录仍可能存在，尚无扫描器、补偿、对账或 MQ。

Redis Lua 仅保障单实例内脚本不被其他命令交错；不构成 MySQL 与 Redis 的分布式事务。后续业务集成需要可信唯一标识、持久化、结果未知处理、对账与受控补偿，是否采用 MQ 另行设计。本轮未进行故障注入、集群测试或性能压测；不将 Lua 耗时与 Phase 2.2 HTTP RPS 比较，公平对照留到 Phase 3.4。
