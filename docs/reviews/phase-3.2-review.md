# Phase 3.2 独立审验

## 环境、Git 和范围

- **PASS**：2026-11-23 Asia/Shanghai，Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7，Docker Engine 29.9.2 / Compose 5.6.1，MySQL 8.4.7，Redis 7.4.7；Java、Maven、Docker 版本命令已执行。起始 `git status` 干净，分支 `experiment/phase-3-mysql-redis-shadow`，HEAD `bac54b8`；Phase 3.1 已提交。`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 已执行，remote 无输出。
- **PASS**：变更新增 `backend/src/test/java/com/pulsepass/shadowlab/ShadowInventoryLabIT.java`、`backend/src/test/resources/shadow-lab/cas.lua`、`docs/16-mysql-redis-shadow-integration.md`、本审验。正式 PurchaseService、CancellationService、API、Flyway V1/V2、正式库存和 Hikari 配置无差异；实验只在测试源集。
- **PASS WITH LIMITATIONS**：使用现有独立 `pulsepass_bench`，仅建 `phase32_inventory`、`phase32_orders`、`phase32_events` fixture，不改 Flyway；每 run UUID 独立。Redis 仅本地 `127.0.0.1:6383` 的 7.4.7，专用 `pulsepass:shadow:lab:{runId}:epoch:<epoch>`；没有使用 FLUSH 或通配删除。表结构及独立 Redis 卷保留。

## 运行与失败记录

- **FAIL（已修正）**：在 backend 运行 `.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ShadowInventoryLabIT'`，首轮退出 1，Tests run 1、Errors 1；S09 并发 MySQL 返回 deadlock，原因是先插外键订单后更新库存的锁升级。失败输出保存在忽略的 `backend/target/phase32-first-failure.log`。更改为先库存后订单，后续单独矩阵退出 0；不能据此断言生产不会死锁。
- **PASS**：设置 `.local/jdk21` 为 JAVA_HOME 并将 bin 前置 PATH；从本机忽略的 `.env` 将 MYSQL_USER/MYSQL_PASSWORD 赋给 TEST_DB/BENCH_DB 用户与密码，URL 分别为 `jdbc:mysql://127.0.0.1:3308/pulsepass_test` 和 `jdbc:mysql://127.0.0.1:3309/pulsepass_bench`。在 backend 运行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ShadowInventoryLabIT,RedisInventoryLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0，Tests run **32**，Failures 0、Errors 0、Skipped 0；每个 Redis/影子矩阵各为一个 JUnit 测试，其他 30 为原有回归。输出 `backend/target/phase32-final.log` 被 Git 忽略：

```text
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 13.59 s -- in com.pulsepass.ActivityTicketApiIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.674 s -- in com.pulsepass.CancellationIT
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.895 s -- in com.pulsepass.concurrency.MysqlConcurrencyLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.907 s -- in com.pulsepass.PulsePassApplicationTests
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.211 s -- in com.pulsepass.PurchaseIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.957 s -- in com.pulsepass.redislab.RedisInventoryLabIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.723 s -- in com.pulsepass.SchemaConstraintsIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 9.796 s -- in com.pulsepass.shadowlab.ShadowInventoryLabIT
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0
```

- **PASS**：增强 S13 屏障后另行执行上述 Maven 命令的 `-Dtest=ShadowInventoryLabIT`，退出 0，Tests run 1、Failures 0、Errors 0、Skipped 0；逐轮证据以下次结果为准，日志 `backend/target/phase32-latest.log`。
- **PASS**：`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 退出 0，4 项通过；离线模型不是实际双系统故障验证。

## 场景矩阵

每个场景在真实 MySQL 和 Redis 实验实例上的测试代码按三轮执行；S09 使用两线程起始门和 Future 限时，S13 采用 latch 精确控制 MySQL epoch 提交后、Redis 新键初始化前发生库存提交；其余延迟通过有序调用控制。

| ID | 状态 | 证据和限制 |
|---|---|---|
| S01 | **PASS** | 购买事务提交、Redis APPLIED，库存9/版本1一致。 |
| S02 | **PASS** | 购买后显式 ROLLBACK，库存10/版本0/事件0。 |
| S03 | **NOT RUN** | 仅访问未监听的本地端口模拟连接不可达；未停止实际 Redis，也未将该失败注入同步器；MySQL 事务已提交且 dirty 保留。 |
| S04 | **NOT RUN** | 在 S03 的模拟连接失败后正常同步成功，但未验证真实同步器网络异常后的重试流程。 |
| S05 | **PASS** | 相同版本值返回 ALREADY_APPLIED。 |
| S06 | **PASS** | 新版本先到后旧版本返回 STALE_VERSION。 |
| S07 | **PASS** | 同版本不同值返回 VERSION_CONFLICT，原影子不变。 |
| S08 | **PASS** | 两次 MySQL 提交后倒序同步，最终版本2/库存8。 |
| S09 | **PASS** | 两线程并发购买，最终库存8、有效订单2、版本及事件2；重复请求回滚。 |
| S10 | **PASS** | 取消一次库存9、有效订单1、版本3；重复取消失败。 |
| S11 | **PASS** | 删除本 run 影子键后 UPDATE 返回 MISSING，显式新 epoch 重建。 |
| S12 | **PASS WITH LIMITATIONS** | 缺失旧键的旧 UPDATE 返回 MISSING；旧键仍存在时延迟旧同步只作用旧键，不清新 epoch dirty，当前影子不变；未注入跨进程延迟 INIT。 |
| S13 | **PASS WITH LIMITATIONS** | MySQL epoch 提交后、Redis 初始化前通过屏障插入库存提交，三轮重建均包含新版本；并发多次重建和其他时序未覆盖。 |
| S14 | **PASS** | 重复同步返回 ALREADY_APPLIED，无破坏。 |
| S15 | **PASS** | 错误类型和非法库存数据被拒绝，原值不意外改变。 |
| S16 | **NOT RUN** | 人为丢弃已执行 Redis 写的结果，重试 ALREADY_APPLIED 并清 dirty；未注入真实网络超时。 |
| S17 | **PASS WITH LIMITATIONS** | 同一 INIT 重复不覆盖、旧版本 INIT 被拒绝；并发重建/延迟 INIT 未测。 |
| S18 | **PASS WITH LIMITATIONS** | 人为篡改 Redis 可用数，对账返回 MISMATCH、同步 VERSION_CONFLICT；未实现持久隔离或自动修复。 |

## 每轮查询证据

以下由测试查询 MySQL 后再读取 Redis；审计为测试线程结束后的读数，`dirty=true` 或 S18 注入破坏时不要求两系统相等。`events=version` 仅是该受控实验规则的核验，不证明所有事件内容或生产历史。S12-existing 是旧 epoch 键存在的额外检查。

```text
AUDIT S01/1 run=c89b0ded-368a-44e8-ad32-15c8217c4a84 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=c89b0ded-368a-44e8-ad32-15c8217c4a84, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S02/1 run=98e4ccf8-deb8-484b-8fe8-c7f4330da34a initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=98e4ccf8-deb8-484b-8fe8-c7f4330da34a, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S03/1 run=f28723e3-4648-4783-9c7e-d2a91df5b9d7 initial=10 available=9 active=1 version=1 epoch=1 dirty=true events=1 redis={object=f28723e3-4648-4783-9c7e-d2a91df5b9d7, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S04/1 run=f28723e3-4648-4783-9c7e-d2a91df5b9d7 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=f28723e3-4648-4783-9c7e-d2a91df5b9d7, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S05/1 run=1ea76bd2-c40f-4ecc-b9a7-8fa5bde317de initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=1ea76bd2-c40f-4ecc-b9a7-8fa5bde317de, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S06/1 run=59f116a2-540d-4177-8661-6d0facea8a66 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=59f116a2-540d-4177-8661-6d0facea8a66, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S07/1 run=59f116a2-540d-4177-8661-6d0facea8a66 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=59f116a2-540d-4177-8661-6d0facea8a66, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S08/1 run=837b6161-4b4a-4f4b-93fb-166177289029 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=837b6161-4b4a-4f4b-93fb-166177289029, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S09/1 run=34965fc6-c80c-428e-ab79-e71ebda1efbf initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=34965fc6-c80c-428e-ab79-e71ebda1efbf, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S10/1 run=34965fc6-c80c-428e-ab79-e71ebda1efbf initial=10 available=9 active=1 version=3 epoch=1 dirty=false events=3 redis={object=34965fc6-c80c-428e-ab79-e71ebda1efbf, epoch=1, version=3, available=9, syncStatus=APPLIED}
AUDIT S11-S12/1 run=93858faf-f739-4b7d-9b46-4c2ac6edace8 initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=93858faf-f739-4b7d-9b46-4c2ac6edace8, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S12-existing/1 run=0482494c-423f-4323-8e39-ae555cb6bdcb initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=0482494c-423f-4323-8e39-ae555cb6bdcb, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S13/1 run=3a207f15-40b2-4a76-a633-519452dd3d66 initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=3a207f15-40b2-4a76-a633-519452dd3d66, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S14/1 run=3a207f15-40b2-4a76-a633-519452dd3d66 initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=3a207f15-40b2-4a76-a633-519452dd3d66, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S15/1 run=4a264516-650d-480c-bc2b-99c0bcecb680 initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=4a264516-650d-480c-bc2b-99c0bcecb680, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S16/1 run=4ac7c27c-18fd-4aca-82b2-8e2689aca88d initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=4ac7c27c-18fd-4aca-82b2-8e2689aca88d, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S17/1 run=4ac7c27c-18fd-4aca-82b2-8e2689aca88d initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=4ac7c27c-18fd-4aca-82b2-8e2689aca88d, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S18/1 run=4ac7c27c-18fd-4aca-82b2-8e2689aca88d initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=4ac7c27c-18fd-4aca-82b2-8e2689aca88d, epoch=1, version=2, available=7, syncStatus=APPLIED}
AUDIT S01/2 run=4ced5bbc-0c56-4020-ad8a-328508c7fca5 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=4ced5bbc-0c56-4020-ad8a-328508c7fca5, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S02/2 run=8aad9867-7a04-470c-ac48-e7cdb18ba507 initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=8aad9867-7a04-470c-ac48-e7cdb18ba507, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S03/2 run=75521dfd-80f3-488b-b972-07658351ad99 initial=10 available=9 active=1 version=1 epoch=1 dirty=true events=1 redis={object=75521dfd-80f3-488b-b972-07658351ad99, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S04/2 run=75521dfd-80f3-488b-b972-07658351ad99 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=75521dfd-80f3-488b-b972-07658351ad99, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S05/2 run=4e3e9b4f-f50d-4de1-9234-d4823ce5c4cd initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=4e3e9b4f-f50d-4de1-9234-d4823ce5c4cd, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S06/2 run=ff605900-dea3-4173-a8ac-a9e2f5525b08 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=ff605900-dea3-4173-a8ac-a9e2f5525b08, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S07/2 run=ff605900-dea3-4173-a8ac-a9e2f5525b08 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=ff605900-dea3-4173-a8ac-a9e2f5525b08, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S08/2 run=b1c1892f-bee2-4f66-bbe5-c5710cdb4b6e initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=b1c1892f-bee2-4f66-bbe5-c5710cdb4b6e, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S09/2 run=de9d29d5-4f1f-431e-b7c2-fae4d0ad809e initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=de9d29d5-4f1f-431e-b7c2-fae4d0ad809e, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S10/2 run=de9d29d5-4f1f-431e-b7c2-fae4d0ad809e initial=10 available=9 active=1 version=3 epoch=1 dirty=false events=3 redis={object=de9d29d5-4f1f-431e-b7c2-fae4d0ad809e, epoch=1, version=3, available=9, syncStatus=APPLIED}
AUDIT S11-S12/2 run=e9678846-8a5f-4e09-b9c6-7a8eea537732 initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=e9678846-8a5f-4e09-b9c6-7a8eea537732, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S12-existing/2 run=42b383f7-ebbf-4b8f-904b-264d10af5fa4 initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=42b383f7-ebbf-4b8f-904b-264d10af5fa4, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S13/2 run=f692a379-5f5c-4404-a689-4156951b90b7 initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=f692a379-5f5c-4404-a689-4156951b90b7, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S14/2 run=f692a379-5f5c-4404-a689-4156951b90b7 initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=f692a379-5f5c-4404-a689-4156951b90b7, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S15/2 run=3028addf-ef46-4492-ad2b-5e6609143127 initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=3028addf-ef46-4492-ad2b-5e6609143127, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S16/2 run=4f4f4bb7-e039-4502-b460-95278e6bc2e7 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=4f4f4bb7-e039-4502-b460-95278e6bc2e7, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S17/2 run=4f4f4bb7-e039-4502-b460-95278e6bc2e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=4f4f4bb7-e039-4502-b460-95278e6bc2e7, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S18/2 run=4f4f4bb7-e039-4502-b460-95278e6bc2e7 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=4f4f4bb7-e039-4502-b460-95278e6bc2e7, epoch=1, version=2, available=7, syncStatus=APPLIED}
AUDIT S01/3 run=90fb546b-a402-441d-868f-14e68299461b initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=90fb546b-a402-441d-868f-14e68299461b, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S02/3 run=0ccc33d3-802a-45c2-8889-f9edc29a7930 initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=0ccc33d3-802a-45c2-8889-f9edc29a7930, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S03/3 run=0a512a28-d119-4f00-b709-f3792c8ba613 initial=10 available=9 active=1 version=1 epoch=1 dirty=true events=1 redis={object=0a512a28-d119-4f00-b709-f3792c8ba613, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S04/3 run=0a512a28-d119-4f00-b709-f3792c8ba613 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=0a512a28-d119-4f00-b709-f3792c8ba613, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S05/3 run=133db28d-7388-4510-8495-8682b72692c0 initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=133db28d-7388-4510-8495-8682b72692c0, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S06/3 run=a0502266-bf83-4097-b7c2-23a639c96399 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=a0502266-bf83-4097-b7c2-23a639c96399, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S07/3 run=a0502266-bf83-4097-b7c2-23a639c96399 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=a0502266-bf83-4097-b7c2-23a639c96399, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S08/3 run=a98f3238-ae35-4e29-8314-b067a251eba1 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=a98f3238-ae35-4e29-8314-b067a251eba1, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S09/3 run=2406f469-7f6e-426c-9f33-9fd47f78209d initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=2406f469-7f6e-426c-9f33-9fd47f78209d, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S10/3 run=2406f469-7f6e-426c-9f33-9fd47f78209d initial=10 available=9 active=1 version=3 epoch=1 dirty=false events=3 redis={object=2406f469-7f6e-426c-9f33-9fd47f78209d, epoch=1, version=3, available=9, syncStatus=APPLIED}
AUDIT S11-S12/3 run=dba475bb-d89f-4d7a-be26-66cdf7115f7b initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=dba475bb-d89f-4d7a-be26-66cdf7115f7b, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S12-existing/3 run=c15493ec-558a-4146-9e8b-bc2aaab8726f initial=10 available=10 active=0 version=0 epoch=2 dirty=false events=0 redis={object=c15493ec-558a-4146-9e8b-bc2aaab8726f, epoch=2, version=0, available=10, syncStatus=APPLIED}
AUDIT S13/3 run=705d66bf-7194-42c4-9b25-3b9cf5fde44a initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=705d66bf-7194-42c4-9b25-3b9cf5fde44a, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S14/3 run=705d66bf-7194-42c4-9b25-3b9cf5fde44a initial=10 available=9 active=1 version=1 epoch=2 dirty=false events=1 redis={object=705d66bf-7194-42c4-9b25-3b9cf5fde44a, epoch=2, version=1, available=9, syncStatus=APPLIED}
AUDIT S15/3 run=34183159-4780-4641-a904-2a48e64b640f initial=10 available=10 active=0 version=0 epoch=1 dirty=false events=0 redis={object=34183159-4780-4641-a904-2a48e64b640f, epoch=1, version=0, available=10, syncStatus=APPLIED}
AUDIT S16/3 run=41af048a-8994-43f7-808c-2cbfe768cab2 initial=10 available=9 active=1 version=1 epoch=1 dirty=false events=1 redis={object=41af048a-8994-43f7-808c-2cbfe768cab2, epoch=1, version=1, available=9, syncStatus=APPLIED}
AUDIT S17/3 run=41af048a-8994-43f7-808c-2cbfe768cab2 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=41af048a-8994-43f7-808c-2cbfe768cab2, epoch=1, version=2, available=8, syncStatus=APPLIED}
AUDIT S18/3 run=41af048a-8994-43f7-808c-2cbfe768cab2 initial=10 available=8 active=2 version=2 epoch=1 dirty=false events=2 redis={object=41af048a-8994-43f7-808c-2cbfe768cab2, epoch=1, version=2, available=7, syncStatus=APPLIED}
```

## 清理、风险与结论

- **PASS**：测试在 try-with-resources 中按 runId 精确删除本轮三表记录及明确记录的 Redis epoch 键；最终 `docker exec pulsepass-phase21-bench-mysql-1 ... SELECT` 查询三表行数 `0 0 0`，Redis `DBSIZE` 为 0（仅独立实例 DB 0），两命令退出 0。MySQL CLI 输出了命令行密码警告，未输出密码；没有清理卷或其他数据。进程被强杀时可能留下本轮记录。
- **PASS**：`git diff --check` 退出 0；Git status、stat、未跟踪文件检查在结束时执行。保护文件差异为空。未 commit、push、merge、tag。
- **PASS WITH LIMITATIONS**：有限的秘密模式扫描不能证明不存在所有秘密；target 原始日志被忽略，不加入 Git。
- **NOT RUN**：Redis 停机及重启、AOF 回退、真实网络超时/丢包、MySQL 提交响应丢失、进程强杀恢复、并发重建、旧 INIT 延迟、Cluster、生产部署、HTTP 性能对比及正式业务联调。
- **N/A**：本轮无正式 Redis 准入、MQ、正式迁移或生产回滚。
- **阻断**：影子键回退/丢失的可靠发现、持久 UNTRUSTED 状态、受信任的 epoch 发布和旧命令 fencing、并发重建、可恢复 worker、正式身份与请求幂等、故障注入、真实对账隔离均需补全。现有 INIT 是测试内部操作；不能将 Redis key 自身作为可信 fencing 权威。

## 最终结论

**PASS WITH LIMITATIONS**：完成隔离原型与受控场景测试；S03、S04、S16 的真实故障未完整执行，不能声称真实跨系统故障恢复通过，也不能据此接入正式交易。
