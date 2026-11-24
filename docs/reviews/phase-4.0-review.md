# Phase 4.0 独立审验

## 结论：FAIL（未完成要求的故障验证）

实验代码和部分真实数据库证据已交付，但 I14、I16、I19 的要求没有实测；不能据此认定阶段完整通过或正式接入就绪。首次运行还发现测试场景共享键，修正隔离后重跑通过；保留原失败日志。这里 PASS 仅表示该表述对应的有限实验，不是生产证明。

## 环境、Git 和变更

2026-11-24 Asia/Shanghai；Windows 11、Temurin 21.0.13.1+2（`.local/jdk21/jdk-21.0.13.1+2`）、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker client 29.9.2、MySQL 8.4.7。起始 `feature/phase-4-purchase-idempotency-lab`，HEAD `100ae98 docs/phase-3-shadow-closure`，工作区干净；`4b31e3e` 及收尾提交均在历史中；remote 无输出。起始执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`，成功。结束未提交、未推送；实际新增本审验、`docs/20-purchase-idempotency-lab.md` 和 test 目录 `backend/src/test/java/com/pulsepass/idempotency/` 两个 Java 文件。正式业务、API、V1/V2、基准和 Redis 未修改。

本机 Docker 容器已有隔离 MySQL，沙箱内访问受限，实际测试通过授权的沙箱外命令执行。实验仅连接本地 `127.0.0.1:3309/pulsepass_bench`，启动前验证库名和 8.4.7，建表仅用 `phase40_*`；回归连接 `127.0.0.1:3308/pulsepass_test`。凭据从忽略的 `.env` 装入进程环境，不写入文档或日志。未删除卷、历史 runId 或已有数据；本实验数据保留。实验表使用运行时随机化时间基准 ID；首轮复用用户请求键导致冲突，修正后各场景使用不同用户命名空间。不能把数据库名校验视为完整权限隔离。

## 矩阵

| ID | 结果 | 实际证据和限制 |
|---|---|---|
| I01 | PASS | 首次订单、库存和成功请求记录查询。 |
| I02 | PASS | 同键原结果相等且库存未再次扣减。 |
| I03 | PASS | 20 并发三轮，每轮 20 个响应相同订单，库存扣一次。 |
| I04 | PASS | 变更票种触发指纹冲突。 |
| I05 | PASS | 变更活动触发指纹冲突。 |
| I06 | PASS | 数量 1 改为 2，已有键触发指纹冲突；实验不支持首次数量 2。 |
| I07 | PASS | 新键已有有效订单得到 ACTIVE_ORDER，库存守恒。 |
| I08 | PASS | 受控 SQL 取消后旧键返回原快照；不覆盖正式取消并发。 |
| I09 | PASS | 同上取消后新键创建新订单，旧订单保留。 |
| I10 | PASS | 零库存返回持久 SOLD_OUT，无订单。 |
| I11 | PASS | 三轮两用户一库存，每轮一个成功、一个售罄。 |
| I12 | PASS | 订单插入后受控抛异常，库存、订单及请求认领均回滚。 |
| I13 | PASS | `commit()` 成功后测试代码人为丢弃返回值，重试读取原结果；**真实连接在提交响应前断开 NOT RUN**。 |
| I14 | NOT RUN | 提交前只人为抛异常并正常回滚，未断开真实连接，也未验证权威不确定结果判定。 |
| I15 | PASS | 三轮同用户两个键，每轮一个成功、一个 ACTIVE_ORDER；库存守恒。 |
| I16 | NOT RUN | 实验服务代码有最多三次的已确认回滚重试，但未对其注入真实死锁或锁等待；旧并发实验的锁等待测试不能替代。 |
| I17 | PASS | 修改票种价格后原快照不变，新订单采用新价。 |
| I18 | PASS | 将快照改为 `corrupt` 后拒绝重放，恢复后可读；未证明针对恶意协调篡改的完整性。 |
| I19 | NOT RUN | 新建服务对象可重读数据库，但未重启服务或客户端进程。 |
| I20 | PASS | 两个可信测试用户使用同一字符串键分别成功，互不冲突。 |

## 命令和运行结果

在 `backend` 设置上述 JDK，读取本地 `.env`，设置 BENCH_DB_URL、TEST_DB_URL；使用本地 Maven settings：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PurchaseIdempotencyLabIT'
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

- 首次实验命令退出 1：3 个方法，0 failures、2 errors，原因是场景间用户和 requestId 复用；日志 `backend/target/phase40-lab-first-failure.log`。
- 修正后第二条命令退出 0：33 个方法、0 failures、0 errors、0 skipped，其中既有 MySQL 30 项、当时实验 3 项；日志 `backend/target/phase40-regression.log`。
- 增加数量冲突、快照损坏、跨用户测试并强化重放比对后，第一条命令退出 0：实验 4 个方法、0 failures、0 errors、0 skipped；日志 `backend/target/phase40-final.log`。既有 30 项在最终实验代码变更前运行，正式代码未变。
- Redis/Shadow 故障回归 NOT RUN：本次未修改其代码，也未将其接入交易。历史结果不可当作本轮运行。

## 独立数据库审计

通过 `docker exec` 在容器内运行 MySQL CLI，只读聚合 phase40 表；首次组合查询前 3 条成功、最后一条 SQL 因引号转义失败，退出 1；随后以十六进制状态字面量重跑校验，退出 0。所有运行（包括首次失败和后续重跑）保留的数据：库存 31 行，initial 合计 305、available 合计 277；订单 CONFIRMED 28、CANCELLED 2；请求 SUCCEEDED 30、FAILED_FINAL 18、PROCESSING 0。`initial_stock <> available + confirmed orders` 的库存行数 0；同用户同活动重复有效订单组数 0；成功请求缺失订单或用户不一致数 0。上述为全表聚合，包含此前失败轮留下的数据，并非单次运行计数。每个并发轮次的库存、活动订单和成功请求数量另见最终日志中的 `PHASE40 AUDIT`。

故障证据等级、保留期、锁顺序与未解决风险详见设计文档。最终状态为隔离研究部分证据，进入正式 API 实现前必须完成缺失故障验证与认证等条件。
