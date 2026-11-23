# Phase 3.3-R 独立审验

## 环境与 Git

- **PASS**：2026-11-23 Asia/Shanghai；Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、MySQL 8.4.7、Redis 7.4.7、Docker Engine 29.9.2/Compose 5.6.1。起始 `git status` 干净，分支 `fix/phase-3-shadow-fencing-recovery`，HEAD `723dad5`；Phase 3.3 已提交。`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 已执行，remote 无输出。
- **PASS**：新增 `backend/src/test/java/com/pulsepass/shadowlab/ShadowFencingRemediationIT.java`、`docs/18-shadow-fencing-remediation.md`、本审验。保护文件 PurchaseService、CancellationService、API、Flyway V1/V2、正式库存及 Hikari 未改。实验 MySQL 为 3309 `pulsepass_bench.phase33r_control`；Redis 是隔离 Compose `pulsepass-phase33-redis-recovery` 6384，6383 未停止。测试只删除自己的 runId 及记录的候选键。

## 测试命令与结果

- **PASS**：JAVA_HOME 指向 `.local/jdk21` 的 JDK 21，bin 前置 PATH；TEST_DB/BENCH_DB 用户和密码从本机 Git 忽略 `.env` 加载，目标为本机 3308 `pulsepass_test`、3309 `pulsepass_bench`。backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ShadowFencingRemediationIT,ShadowRecoveryLabIT,ShadowInventoryLabIT,RedisInventoryLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0，Tests run **36**、Failures 0、Errors 0、Skipped 0；Phase 3.3-R 为 3 个 JUnit 方法，Phase 3.3/3.2/3.0 各 1 个矩阵，原有 MySQL 回归 30。输出在忽略的 `backend/target/phase33r-final.log`。

```text
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 11.49 s -- in com.pulsepass.ActivityTicketApiIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.974 s -- in com.pulsepass.CancellationIT
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.538 s -- in com.pulsepass.concurrency.MysqlConcurrencyLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.765 s -- in com.pulsepass.PulsePassApplicationTests
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.986 s -- in com.pulsepass.PurchaseIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.950 s -- in com.pulsepass.redislab.RedisInventoryLabIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.757 s -- in com.pulsepass.SchemaConstraintsIT
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 32.68 s -- in com.pulsepass.shadowlab.ShadowFencingRemediationIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.974 s -- in com.pulsepass.shadowlab.ShadowInventoryLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 9.654 s -- in com.pulsepass.shadowlab.ShadowRecoveryLabIT
[INFO] Tests run: 36, Failures: 0, Errors: 0, Skipped: 0
```

- **PASS**：增加发布事务 checkpoint 和所有候选键丢失场景后，用相同 Maven 参数但 `-Dtest=ShadowFencingRemediationIT` 单独重新运行，退出 0，Tests run 3、Failures 0、Errors 0、Skipped 0；逐轮结果为 `backend/target/phase33r-latest.log`。既有测试取自前次完整运行，后续只修改新增测试类。
- **PASS**：最后加强旧 UPDATE 为实际修改旧键后，执行相同 Maven 参数加 `-Dtest=ShadowFencingRemediationIT#fencingAndConcurrentRebuild`，退出 0，Tests run 1、Failures 0、Errors 0、Skipped 0；三轮查询摘要如下（`backend/target/phase33r-fencing.log`）：

```text
AUDIT F09-F12-F16/1 run=a88006cd-990c-47c7-8957-c002c9534ad9 available=9 version=1 epoch=3 token=83d1a64a-6804-440a-80be-d4ff7fee5618 health=TRUSTED verified=1 redis={object=a88006cd-990c-47c7-8957-c002c9534ad9, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/1 run=a88006cd-990c-47c7-8957-c002c9534ad9 available=9 version=1 epoch=4 token=a807cfcc-ca2d-4b54-b7fb-07756573d2e4 health=TRUSTED verified=1 redis={object=a88006cd-990c-47c7-8957-c002c9534ad9, epoch=4, version=1, available=9, syncStatus=APPLIED}
AUDIT F09-F12-F16/2 run=80a98aba-4c1b-4238-8116-4d629bad7ff2 available=9 version=1 epoch=3 token=3091f7d5-80d2-418a-a427-a446d10bd5b3 health=TRUSTED verified=1 redis={object=80a98aba-4c1b-4238-8116-4d629bad7ff2, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/2 run=80a98aba-4c1b-4238-8116-4d629bad7ff2 available=9 version=1 epoch=4 token=523f008f-63e8-4279-82ba-320ab7ce4714 health=TRUSTED verified=1 redis={object=80a98aba-4c1b-4238-8116-4d629bad7ff2, epoch=4, version=1, available=9, syncStatus=APPLIED}
AUDIT F09-F12-F16/3 run=1289010c-44ab-4c8f-947d-eebddbbce9f6 available=9 version=1 epoch=3 token=74709e6d-9321-453b-9b71-6ec466b79a79 health=TRUSTED verified=1 redis={object=1289010c-44ab-4c8f-947d-eebddbbce9f6, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/3 run=1289010c-44ab-4c8f-947d-eebddbbce9f6 available=9 version=1 epoch=4 token=0b2fe0f2-ca69-4abe-92e8-1b2f17c35bae health=TRUSTED verified=1 redis={object=1289010c-44ab-4c8f-947d-eebddbbce9f6, epoch=4, version=1, available=9, syncStatus=APPLIED}
```

- **PASS**：`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 退出 0，4 项通过，仅离线模型。

## F01–F20

PASS 指下述具体实验，不代表完整跨系统协议获生产验证；NOT RUN 包括部分子场景未实现。每个新增并发或崩溃场景均三轮，旧 Phase 3.3 矩阵三轮；屏障使用 CountDownLatch 或子进程输出 checkpoint。

| ID | 结果 | 实际证据或缺口 |
|---|---|---|
| F01 | **PASS** | Phase 3.3 正常同步及对账。 |
| F02 | **PASS** | 独立 6384 容器实际停止时 MySQL 提交，dirty 保留。 |
| F03 | **PASS** | 容器启动后 worker 对象扫描并同步；不是进程重启。 |
| F04 | **NOT RUN** | Phase 3.3 原始 socket 请求发送后关闭接收侧并查询写入，但未在真实同步 worker 路径经代理断链并持久 UNKNOWN。 |
| F05 | **PASS** | Phase 3.3 重复同步幂等。 |
| F06 | **PASS** | Phase 3.3 旧版本条件清 dirty 影响 0 行；非真实 worker 双线程竞争。 |
| F07 | **NOT RUN** | 新测试在认领后、候选完成后和发布事务提交前各杀死子进程三轮，新进程重认领恢复；未覆盖 MySQL 订单提交后未同步及真实同步 worker Redis 已写/dirty 未确认两处。 |
| F08 | **PASS** | Phase 3.3 旧版本返回 STALE_VERSION。 |
| F09 | **PASS** | 旧代际 UPDATE 在新代际发布后仍可作用旧键，但 MySQL 当前指针、checkedRead 和当前影子未改变；受协议入口假设约束。 |
| F10 | **PASS** | 删除本 run 全部候选键后旧 INIT 可重建旧物理键，MySQL 当前指针不变，checkedRead BLOCKED/UNTRUSTED；显式新 claim 恢复。不是 Redis ACL 级禁止旧写。 |
| F11 | **PASS** | 两线程并发 claim 三轮，MySQL 行锁分配不同 epoch/token，较旧 claim 的 publish 返回 FENCED；无 lease 或多主环境。 |
| F12 | **PASS** | 新代际 candidate 后 MySQL 库存版本推进，publish 锁行并追赶到版本1；三轮。 |
| F13 | **PASS** | Phase 3.3 删键对账标 UNTRUSTED。 |
| F14 | **PASS** | Phase 3.3 改库存对账标 UNTRUSTED。 |
| F15 | **PASS** | Phase 3.3 确定性篡改旧版数据后 worker 标 UNTRUSTED；真实 AOF 回退 NOT RUN。 |
| F16 | **NOT RUN** | 同一 publish 重放返回 ALREADY_PUBLISHED，但完整自动修复的重复扫描/重建尚未实现。 |
| F17 | **PASS** | Phase 3.3 worker/对账并发，受控行锁下最终 MATCH。 |
| F18 | **PASS** | Phase 3.3 事务回滚不推进版本。 |
| F19 | **PASS** | Phase 3.3 购买/取消并发三轮，库存与有效订单守恒。 |
| F20 | **NOT RUN** | 本轮在候选后停止 Redis、启动后新 claim 恢复三轮；尚未覆盖故障恢复过程中再次故障的完整连续故障。 |

## 新测试原始关键证据

`AUDIT` 为实际查询；重建 fixture 只有库存行，没有正式订单，不能将它的 `available` 直接解释为订单守恒。子进程 PID、故障屏障和强制终止退出码由主测试输出；新进程重新 claim，而非同一进程捕获异常。

```text
AUDIT F09-F12-F16/1 run=5e4b03d2-dfd2-415a-8d6d-874a806770fd available=9 version=1 epoch=3 token=fb18078a-72b0-47fd-ac83-72b5328775c2 health=TRUSTED verified=1 redis={object=5e4b03d2-dfd2-415a-8d6d-874a806770fd, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/1 run=5e4b03d2-dfd2-415a-8d6d-874a806770fd available=9 version=1 epoch=4 token=e1112629-cac4-4dfc-8ecd-1ac54498d07e health=TRUSTED verified=1 redis={object=5e4b03d2-dfd2-415a-8d6d-874a806770fd, epoch=4, version=1, available=9, syncStatus=APPLIED}
AUDIT F09-F12-F16/2 run=fd5b57cc-c4e4-4ae7-8185-3e3d37a3797a available=9 version=1 epoch=3 token=127ccecb-2d1d-40e2-9c58-c04e322162ab health=TRUSTED verified=1 redis={object=fd5b57cc-c4e4-4ae7-8185-3e3d37a3797a, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/2 run=fd5b57cc-c4e4-4ae7-8185-3e3d37a3797a available=9 version=1 epoch=4 token=d58daed2-7339-4601-b9d6-541ad3d0cd68 health=TRUSTED verified=1 redis={object=fd5b57cc-c4e4-4ae7-8185-3e3d37a3797a, epoch=4, version=1, available=9, syncStatus=APPLIED}
AUDIT F09-F12-F16/3 run=0b42cc6b-9fb2-4d16-a7bd-97c0898df1fe available=9 version=1 epoch=3 token=9ec1c4b4-258c-4def-9c0b-d1d2f66f8210 health=TRUSTED verified=1 redis={object=0b42cc6b-9fb2-4d16-a7bd-97c0898df1fe, epoch=3, version=1, available=9, syncStatus=APPLIED}
AUDIT F10-all-keys-lost/3 run=0b42cc6b-9fb2-4d16-a7bd-97c0898df1fe available=9 version=1 epoch=4 token=9b4382b7-f514-465b-8573-225e0560cc09 health=TRUSTED verified=1 redis={object=0b42cc6b-9fb2-4d16-a7bd-97c0898df1fe, epoch=4, version=1, available=9, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F20/1 run=2f242089-e466-4554-8b71-2bcf30ff137d available=10 version=0 epoch=2 token=0ac36dfb-61af-4201-8d22-9e4a33a4dcd5 health=TRUSTED verified=0 redis={object=2f242089-e466-4554-8b71-2bcf30ff137d, epoch=2, version=0, available=10, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F20/2 run=7523d2ec-47f5-462e-a5f6-583953c55f0d available=10 version=0 epoch=2 token=d737a06c-abdd-461b-85c5-e7f68148816d health=TRUSTED verified=0 redis={object=7523d2ec-47f5-462e-a5f6-583953c55f0d, epoch=2, version=0, available=10, syncStatus=APPLIED}
DOCKER stop exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Stopping   Container pulsepass-phase33-redis-recovery-redis-1 Stopped  
DOCKER start exit=0  Container pulsepass-phase33-redis-recovery-redis-1 Starting   Container pulsepass-phase33-redis-recovery-redis-1 Started  
AUDIT F20/3 run=b5daf269-d67a-4bc8-9b95-6b992fd082ec available=10 version=0 epoch=2 token=bdff28e6-df07-4de0-bc4b-ee3248c19617 health=TRUSTED verified=0 redis={object=b5daf269-d67a-4bc8-9b95-6b992fd082ec, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT claim pid=11120 epoch=1 token=7cf2d286-9f86-44ac-a036-8ad17aa22784
KILLED pid=11120 exit=1 point=claim
CHILD RESUMED pid=32464 epoch=2 token=3cf6a61c-2465-41ea-8f4c-6243bb9c2804 exit=0
AUDIT F07-claim/1 run=6377ad17-f214-402d-8494-f617d50933eb available=10 version=0 epoch=2 token=3cf6a61c-2465-41ea-8f4c-6243bb9c2804 health=TRUSTED verified=0 redis={object=6377ad17-f214-402d-8494-f617d50933eb, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT candidate pid=34384 epoch=1 token=e8af5dc5-d916-4a90-b7a6-0e3069ca7cac
KILLED pid=34384 exit=1 point=candidate
CHILD RESUMED pid=32544 epoch=2 token=034ae5b8-09bf-4f87-b0c9-653072e7bc0f exit=0
AUDIT F07-candidate/1 run=48805a21-2641-4f05-875c-c046e270946c available=10 version=0 epoch=2 token=034ae5b8-09bf-4f87-b0c9-653072e7bc0f health=TRUSTED verified=0 redis={object=48805a21-2641-4f05-875c-c046e270946c, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT publication pid=41240 epoch=1 token=28b4fe28-d550-4eda-90c5-4f3ed1719ac7
KILLED pid=41240 exit=1 point=publication
CHILD RESUMED pid=26008 epoch=2 token=aef3ff12-3f56-4c83-bd95-ffcf0ca0833b exit=0
AUDIT F07-publication/1 run=db651e58-0971-45b1-8d02-666075bc862f available=10 version=0 epoch=2 token=aef3ff12-3f56-4c83-bd95-ffcf0ca0833b health=TRUSTED verified=0 redis={object=db651e58-0971-45b1-8d02-666075bc862f, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT claim pid=16748 epoch=1 token=f1f662e6-a2ee-4cea-8b52-1d3c0e9d9d6a
KILLED pid=16748 exit=1 point=claim
CHILD RESUMED pid=35972 epoch=2 token=2f85c08e-15ed-43d7-a13d-edc10e877889 exit=0
AUDIT F07-claim/2 run=1a120e42-a486-41a4-908b-b2461130bd8b available=10 version=0 epoch=2 token=2f85c08e-15ed-43d7-a13d-edc10e877889 health=TRUSTED verified=0 redis={object=1a120e42-a486-41a4-908b-b2461130bd8b, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT candidate pid=12956 epoch=1 token=1060b7e1-da36-4137-bed9-abc2ae7f2415
KILLED pid=12956 exit=1 point=candidate
CHILD RESUMED pid=35860 epoch=2 token=c8d2f04d-8239-4262-9f14-9453cd985914 exit=0
AUDIT F07-candidate/2 run=86b181bc-3819-475d-9cff-4e204a765951 available=10 version=0 epoch=2 token=c8d2f04d-8239-4262-9f14-9453cd985914 health=TRUSTED verified=0 redis={object=86b181bc-3819-475d-9cff-4e204a765951, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT publication pid=33812 epoch=1 token=0b004c85-b5fe-4a11-a3b4-5f92c0b108ef
KILLED pid=33812 exit=1 point=publication
CHILD RESUMED pid=21688 epoch=2 token=62ef9c9e-2b81-40b9-b397-d1c5e7490300 exit=0
AUDIT F07-publication/2 run=87cf6771-d40f-4558-9703-d74fb534d75c available=10 version=0 epoch=2 token=62ef9c9e-2b81-40b9-b397-d1c5e7490300 health=TRUSTED verified=0 redis={object=87cf6771-d40f-4558-9703-d74fb534d75c, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT claim pid=38072 epoch=1 token=bfc53d02-5dcc-4f7a-97db-4b072c3efba0
KILLED pid=38072 exit=1 point=claim
CHILD RESUMED pid=40928 epoch=2 token=32925e4f-407d-4e8e-9021-ce031c7823fe exit=0
AUDIT F07-claim/3 run=39a42596-dbd6-456d-a306-09c231ae8875 available=10 version=0 epoch=2 token=32925e4f-407d-4e8e-9021-ce031c7823fe health=TRUSTED verified=0 redis={object=39a42596-dbd6-456d-a306-09c231ae8875, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT candidate pid=26232 epoch=1 token=066476e6-b56a-4258-abf8-ce7c112fd76b
KILLED pid=26232 exit=1 point=candidate
CHILD RESUMED pid=20720 epoch=2 token=9fc921da-1ffc-4971-880e-1b90bc3e1b00 exit=0
AUDIT F07-candidate/3 run=be623537-ae01-416a-b4d1-587a7888749d available=10 version=0 epoch=2 token=9fc921da-1ffc-4971-880e-1b90bc3e1b00 health=TRUSTED verified=0 redis={object=be623537-ae01-416a-b4d1-587a7888749d, epoch=2, version=0, available=10, syncStatus=APPLIED}
CHILD CHECKPOINT publication pid=44964 epoch=1 token=c137a71c-6787-475e-b82d-cf82ab2f2f6e
KILLED pid=44964 exit=1 point=publication
CHILD RESUMED pid=36680 epoch=2 token=e22e366b-7504-42fb-9464-f255bbcd1d33 exit=0
AUDIT F07-publication/3 run=7a08ce3d-30e2-4084-a3bd-a307b63454a2 available=10 version=0 epoch=2 token=e22e366b-7504-42fb-9464-f255bbcd1d33 health=TRUSTED verified=0 redis={object=7a08ce3d-30e2-4084-a3bd-a307b63454a2, epoch=2, version=0, available=10, syncStatus=APPLIED}
```

## 清理、问题与结论

- **PASS**：测试后 `phase33r_control` 为 0 行，独立 6384 Redis DB 0 为 0 键；6384 和 6383 均 healthy。实验表、容器、网络及卷保留；不清理其他 runId 或卷。测试运行中异常强制中断仍可能残留数据。
- **PASS**：最终 `git status`、`git diff --check`、`git diff --stat`、`git ls-files --others --exclude-standard` 已执行；新增文件不包含在普通 diff stat。未提交、push、merge、tag。
- **PASS WITH LIMITATIONS**：有限凭据模式扫描命中测试输出中的 `token=` 字符串拼接，人工核对为每次运行生成的 UUID，非凭据；不能证明没有所有秘密。原始测试日志在 Git 忽略的 `backend/target/`。
- **FAIL**：自动发现/认领租约、正式 worker 与 rebuilder 集成、真实 worker UNKNOWN 代理故障、完整进程崩溃点、重复自动修复及连续故障没有实现或验证；安全性依赖所有读写遵守 MySQL 指针及 token 协议，Redis 侧无 ACL fencing。Redis 故障和外部写入在读取/发布间的竞态不能排除。
- **NOT RUN**：真实 AOF 回退/损坏、Redis 发布时结果未知、MySQL 主库故障切换、生产负载、正式业务联调及 Phase 3.4 性能对照。
- **N/A**：本轮无正式 API 接入、正式迁移、MQ、生产部署。

## 最终审验结论

**FAIL**：代际隔离及三个真实子进程中断点的受控实验通过，但本轮要求的完整 fencing、自动恢复和关键 UNKNOWN/连续故障测试未完成，不满足正式业务或 Phase 3.4 公平性能对照的准入条件。
