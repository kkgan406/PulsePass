# Phase 3.3 独立审验

## 基本信息、隔离与 Git

- **PASS**：2026-11-23（Asia/Shanghai）；Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker Engine 29.9.2/Compose 5.6.1、MySQL 8.4.7、Redis 7.4.7。`java -version`、`.\mvnw.cmd -version`、`docker version`、`docker compose version` 已执行，退出 0。
- **PASS**：起始分支 `experiment/phase-3-shadow-recovery`，HEAD `5ca3f4c`，Phase 3.2 已提交且工作区干净；`git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 已执行，remote 无输出。未创建分支、提交、推送或合并。
- **PASS**：新增 `infra/compose.redis-recovery-lab.yaml`、`backend/src/test/java/com/pulsepass/shadowlab/ShadowRecoveryLabIT.java`、`docs/17-shadow-failure-recovery.md`、本审验。没有修改正式购票、取消、API、Flyway V1/V2、库存结构或 Hikari；保护文件 git diff 为空。
- **PASS**：MySQL 使用既有隔离 `pulsepass_bench` 3309 的 `phase33_inventory`/`phase33_orders`；Redis 使用独立项目 `pulsepass-phase33-redis-recovery`、网络 `pulsepass-phase33-recovery-network`、卷 `pulsepass-phase33-recovery-data`，镜像 redis:7.4.7，回环 6384。Phase 3.0 的 6383 未停止。`docker compose -f infra/compose.redis-recovery-lab.yaml up -d` 退出 0；测试中仅 stop/start 新服务，未删除卷。

## 实际执行和数量

- **PASS**：以 `.local/jdk21` 下 JDK 设置 JAVA_HOME 和 PATH；从被忽略的 `.env` 加载 TEST_DB/BENCH_DB 用户密码，目标分别为本机 3308 `pulsepass_test` 和 3309 `pulsepass_bench`。在 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ShadowRecoveryLabIT,ShadowInventoryLabIT,RedisInventoryLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0、Tests run **33**、Failures 0、Errors 0、Skipped 0；其中新 Phase 3.3 矩阵 1、Phase 3.2 矩阵 1、Phase 3.0 矩阵 1、既有 MySQL 回归 30。日志在忽略目录 `backend/target/phase33-final.log`：

```text
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 11.81 s -- in com.pulsepass.ActivityTicketApiIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.342 s -- in com.pulsepass.CancellationIT
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.505 s -- in com.pulsepass.concurrency.MysqlConcurrencyLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.792 s -- in com.pulsepass.PulsePassApplicationTests
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.113 s -- in com.pulsepass.PurchaseIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.852 s -- in com.pulsepass.redislab.RedisInventoryLabIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.575 s -- in com.pulsepass.SchemaConstraintsIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.095 s -- in com.pulsepass.shadowlab.ShadowInventoryLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.355 s -- in com.pulsepass.shadowlab.ShadowRecoveryLabIT
[INFO] Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
```

- **PASS**：增加 TCP 接收侧关闭与同步/对账并发实验后，单独执行相同 Maven 参数但 `-Dtest=ShadowRecoveryLabIT`，退出 0、Tests run 1、Failures 0、Errors 0、Skipped 0；下方逐轮结果来自 `backend/target/phase33-latest.log`。既有 32 项回归取自前一次完整执行，新改动仅位于新增测试类。
- **PASS**：`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 退出 0，4 项通过；该模型不是本轮故障实测。

## F01–F20 逐项审验

实测为真实 MySQL + 独立 Redis；每一覆盖场景三轮。并发购买/取消、同步/对账使用 CountDownLatch 和 Future 限时；旧 dirty 确认直接执行限定 SQL，而不是声称真实 worker 并发。

| ID | 结果 | 证据及边界 |
|---|---|---|
| F01 | **PASS** | 初始查询匹配、verified=0、TRUSTED。 |
| F02 | **PASS** | 实际停止 6384 Redis 后 MySQL 购买提交；worker 连接失败 UNKNOWN，dirty/LAGGING 保留。 |
| F03 | **PASS** | 启动容器后新 worker 对象扫描并同步，库存7/版本5、verified=5。不是进程重启。 |
| F04 | **NOT RUN** | 真 TCP 发送 Lua 后关闭接收侧，Redis 实际版本被独立查询，worker 重试 ALREADY_APPLIED；但没有验证 worker 自身在写后断链将结果持久标为 UNKNOWN。 |
| F05 | **PASS** | 连续 worker 操作 ALREADY_APPLIED，不重复修改库存。 |
| F06 | **PASS** | 旧版本 SQL 清 dirty 影响 0 行；仅条件 SQL，非实际两个 worker 并发屏障。 |
| F07 | **NOT RUN** | 没有子进程中断或真实 worker 崩溃/重启。 |
| F08 | **PASS** | 旧版本 Lua 返回 STALE_VERSION。 |
| F09 | **NOT RUN** | 当前原型不执行 epoch 切换；未证明延迟旧 UPDATE。 |
| F10 | **NOT RUN** | 旧 INIT 和数据丢失后 fencing 未证明；禁用自动重建。 |
| F11 | **NOT RUN** | 无并发重建实现。 |
| F12 | **NOT RUN** | 无重建期间持续提交的本阶段实现。 |
| F13 | **PASS** | 删除本 run Redis 键后对账 MISMATCH，MySQL 持久 UNTRUSTED，worker BLOCKED。 |
| F14 | **PASS** | 修改影子库存后对账 MISMATCH 并持久 UNTRUSTED。 |
| F15 | **PASS** | 将 Redis version/available 回退至旧值，worker 预检设 UNTRUSTED；为确定性篡改，不是实际 AOF 回退。 |
| F16 | **NOT RUN** | 自动修复尚未实现；未测重复修复。 |
| F17 | **PASS** | 两线程同时启动同步和对账，对账返回 PENDING 或 MATCH，等待完成后重新查询 MATCH；三轮通过。 |
| F18 | **PASS** | MySQL 购买回滚后 version 保持2，库存及有效订单守恒。 |
| F19 | **PASS** | 两线程购买与取消并发三轮，库存8、有效订单2、version4。 |
| F20 | **NOT RUN** | 未在恢复过程中再次使 Redis 故障。 |

## 逐轮故障和查询证据

测试读取 MySQL 当前库存和有效订单数，检查 `initial=available+active`，然后读取 Redis。持锁协议条件下同步完成点检查 epoch、version、available；系统发生故障或未遵守协议的外部写入时不声称跨系统原子快照。F04 为实际写后关闭接收端的确定性注入，不是生产 worker 的完整 UNKNOWN 测试。

```text
AUDIT F01/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=10 active=0 version=0 epoch=1 dirty=false verified=0 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F06/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=true verified=0 health=LAGGING redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F05/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F08/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F18/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F19/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=8 active=2 version=4 epoch=1 dirty=false verified=4 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=4, available=8, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
AUDIT F02/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=4 health=LAGGING redis={}
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F03/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=7 active=3 version=5 epoch=1 dirty=false verified=5 health=TRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=5, available=7, syncStatus=APPLIED}
AUDIT F14/1 run=d2983c1f-644b-41c4-bacc-03326b95b6e7 initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=5 health=UNTRUSTED redis={object=d2983c1f-644b-41c4-bacc-03326b95b6e7, epoch=1, version=5, available=0, syncStatus=APPLIED}
AUDIT F17/1 run=7c2a432d-2a3e-4ad0-992a-400ac2bfc880 initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=7c2a432d-2a3e-4ad0-992a-400ac2bfc880, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F04/1 run=9dad2f89-1c96-4db9-a3ac-1c79ed3c3d90 initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=9dad2f89-1c96-4db9-a3ac-1c79ed3c3d90, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F13/1 run=950db162-12f0-4834-9008-7c3d31e6a95e initial=10 available=10 active=0 version=0 epoch=1 dirty=true verified=0 health=UNTRUSTED redis={}
AUDIT F15/1 run=fe02c50e-b01e-481b-a63f-21aacd53d9fd initial=10 available=9 active=1 version=1 epoch=1 dirty=true verified=1 health=UNTRUSTED redis={object=fe02c50e-b01e-481b-a63f-21aacd53d9fd, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F01/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=10 active=0 version=0 epoch=1 dirty=false verified=0 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F06/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=8 active=2 version=2 epoch=1 dirty=true verified=0 health=LAGGING redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F05/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F08/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F18/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F19/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=8 active=2 version=4 epoch=1 dirty=false verified=4 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=4, available=8, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
AUDIT F02/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=4 health=LAGGING redis={}
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F03/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=7 active=3 version=5 epoch=1 dirty=false verified=5 health=TRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=5, available=7, syncStatus=APPLIED}
AUDIT F14/2 run=1ca1d628-4da5-4a3a-827b-4e12a83bea9e initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=5 health=UNTRUSTED redis={object=1ca1d628-4da5-4a3a-827b-4e12a83bea9e, epoch=1, version=5, available=0, syncStatus=APPLIED}
AUDIT F17/2 run=95ebdb73-04a9-4d21-b1f2-2a4c164768cb initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=95ebdb73-04a9-4d21-b1f2-2a4c164768cb, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F04/2 run=e2f0a26a-4350-4198-9111-fb89bfe20431 initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=e2f0a26a-4350-4198-9111-fb89bfe20431, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F13/2 run=37d6db64-5120-4eb2-930b-5fb559ad86fd initial=10 available=10 active=0 version=0 epoch=1 dirty=true verified=0 health=UNTRUSTED redis={}
AUDIT F15/2 run=83335e67-b489-4ec7-ac9d-22230aa900cb initial=10 available=9 active=1 version=1 epoch=1 dirty=true verified=1 health=UNTRUSTED redis={object=83335e67-b489-4ec7-ac9d-22230aa900cb, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F01/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=10 active=0 version=0 epoch=1 dirty=false verified=0 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F06/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=8 active=2 version=2 epoch=1 dirty=true verified=0 health=LAGGING redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT F05/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F08/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F18/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=8 active=2 version=2 epoch=1 dirty=false verified=2 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT F19/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=8 active=2 version=4 epoch=1 dirty=false verified=4 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=4, available=8, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
AUDIT F02/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=4 health=LAGGING redis={}
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F03/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=7 active=3 version=5 epoch=1 dirty=false verified=5 health=TRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=5, available=7, syncStatus=APPLIED}
AUDIT F14/3 run=637f4719-91c6-41b7-a30a-4afcdf9c76ab initial=10 available=7 active=3 version=5 epoch=1 dirty=true verified=5 health=UNTRUSTED redis={object=637f4719-91c6-41b7-a30a-4afcdf9c76ab, epoch=1, version=5, available=0, syncStatus=APPLIED}
AUDIT F17/3 run=d2edc9c8-b42c-4206-8e6d-4e3e5619bcfe initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=d2edc9c8-b42c-4206-8e6d-4e3e5619bcfe, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F04/3 run=6972e6b9-4717-4c9b-9980-cac5eb5d6a27 initial=10 available=9 active=1 version=1 epoch=1 dirty=false verified=1 health=TRUSTED redis={object=6972e6b9-4717-4c9b-9980-cac5eb5d6a27, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT F13/3 run=8a6f31ec-82bc-4706-8aad-564ecaeda2ff initial=10 available=10 active=0 version=0 epoch=1 dirty=true verified=0 health=UNTRUSTED redis={}
AUDIT F15/3 run=f77eeb42-6176-498f-92fa-8c64f10556bc initial=10 available=9 active=1 version=1 epoch=1 dirty=true verified=1 health=UNTRUSTED redis={object=f77eeb42-6176-498f-92fa-8c64f10556bc, epoch=1, version=0, available=10, syncStatus=APPLIED}
```

## 审验限制和后续阻断

- **PASS**：测试后容器状态 healthy；`docker exec ... SELECT` 查询 `phase33_inventory`、`phase33_orders` 行数为 `0 0`，独立 Redis `DBSIZE` 为 0（仅 DB0）；退出 0。CLI 提示命令行密码警告，但未输出密码。仅按具体 runId 删除；容器、网络与卷保留。
- **PASS**：`git diff --check`、最终 `git status`、`git diff --stat`、`git ls-files --others --exclude-standard` 和受保护文件差异检查已执行；未跟踪文件不计入普通 diff stat。
- **PASS WITH LIMITATIONS**：新增文件有限密码和密钥模式扫描无命中；不能证明无所有秘密。原始日志在 Git 忽略的 target 下。
- **FAIL**：可信 epoch fencing 和自动重建未实现；旧 INIT、延迟命令、数据丢失后发布和多 worker/重建故障未验证。为避免不安全自动修复，worker 对 UNTRUSTED/REBUILDING fail closed。
- **NOT RUN**：worker 真实进程崩溃、写入后真实 worker 响应丢失、并发重建、故障恢复再次中断、Redis AOF 恢复、MySQL 故障切换、正式业务集成和 HTTP 性能测试。
- **N/A**：本轮无正式 API 改动、生产迁移、MQ 或 Redis 准入。
- **风险**：Redis 可在预检与写入之间回退；持锁仍不能约束未遵循协议的外部 Redis 写入；health=TRUSTED 是上次观察而非持续保证；网络等待期间持数据库行锁。自动发现回退和重建、可信读路径、版本/epoch fencing、真实进程恢复及正式身份幂等仍是后续阻断。

## 最终审验结论

**FAIL**：受控的真实 Redis 停止/恢复与部分检测已完成，但本阶段要求的可信 fencing、自动重建与多项真实故障验证尚未完成。已采用阻断不可信影子的实验策略，不能宣称完整故障恢复或允许进入正式交易。
