# Phase 3.1 独立审验

## 基本信息与范围

- **PASS**：2026-11-23，Asia/Shanghai；Windows 11，Temurin Java 21.0.13.1，Maven Wrapper 3.9.16，Spring Boot 3.5.7；Redis 7.4.7，MySQL 测试连接目标 8.4.7。`java -version`、`.\mvnw.cmd -version` 退出 0。
- **PASS**：起始 `git status` 显示分支 `design/phase-3-redis-mysql-coordination`、工作区干净；`git log -5 --oneline` 显示 HEAD `f1c699d test: add isolated Redis Lua inventory reservation lab`，Phase 3.0 已提交；`git branch -avv`、`git remote -v`、`git diff --check` 已执行，remote 无输出。故未新建分支或覆盖用户变更。
- **PASS**：末态同一分支及 HEAD；修改 README，新增 `docs/15-redis-mysql-coordination-design.md`、`docs/models/test_phase31_model.py`、本审验。新增文件不在 `git diff --stat` 中，使用 `git ls-files --others --exclude-standard` 另行核对。没有修改正式服务、API、迁移、订单状态机或 Hikari 配置。
- **PASS**：`docker ps` 和 `docker compose -f infra/compose.redis-lab.yaml ps` 显示隔离 Redis healthy、已有 MySQL 服务运行。读取 `http://127.0.0.1:8081/actuator/metrics/hikaricp.connections.max` 的 `Invoke-RestMethod` 提权后退出 0，VALUE=10；这是运行中的 Phase 2 perf 应用指标，不证明所有其他部署的值。首次普通沙箱读此端口因访问权限退出 1，随后读取成功；应用 YAML 未显式配置该上限。

## Phase 3.0 证据与差距

| 检查 | 结论 |
|---|---|
| **PASS** | Redis Compose 在 `infra/compose.redis-lab.yaml`；Lua 在 `backend/src/test/resources/redis-lab/`；测试在 `backend/src/test/java/com/pulsepass/redislab/RedisInventoryLabIT.java`。 |
| **FAIL（已有实验限制）** | runId 随机但初始化使用普通 SET，未阻止重复覆盖；预留 hash 只有 ID 和状态，不绑定用户、票种或订单，不足以恢复。 |
| **PASS WITH LIMITATIONS** | 正常 Lua 原子执行且记录完整时，状态检查可防双释放；未实测并发双释放，脚本写后错误可能部分写入，不是回滚事务。 |
| **PASS WITH LIMITATIONS** | 对库存和记录键类型、部分状态和参数做了预检查；键名归属、hash slot、全量记录、真实初始库存可信度未检查。 |
| **NOT RUN** | 无法将 A–J 对应到 R01–R16：仓库中未找到其原始验收定义；不能推断通过。并发释放、重复初始化、错误 hash 类型、跨票种 ID、确认、重启/数据丢失及联合故障未被 Phase 3.0 证明。 |
| **PASS** | 已复核库存范围约束、有效订单唯一索引、V1/V2、活动→票种→库存→订单的实际主要锁顺序；索引与外键额外锁及所有管理操作仍需后续实测。 |

## 设计检查

| 项目 | 结论和限制 |
|---|---|
| **PASS** | 对比 Redis-first、持久意图加 Redis-first、MySQL-first 加影子；选后者作为 Phase 3.2 隔离实现，Redis 绝不裁决正式库存。 |
| **PASS** | 定义 MySQL M、总库存 T、确认订单 C 与 `T=M+C` 的前提；影子 Q 可暂时过期，只在追平、一致快照下等于 M；候选预扣的 H 与确认滞留单独定义。 |
| **PASS** | 设计按可信用户及 requestId 绑定参数、同参重放、异参冲突、已取消历史与新 ID 重购、原响应快照；当前无认证是正式集成阻断。 |
| **PASS** | 区分 Redis RESERVED/CONFIRMED/RELEASED、协调 pending 和正式订单状态；未知提交先锁定主库查询，禁止盲目释放。 |
| **PASS WITH LIMITATIONS** | 设计持久请求行、同事务结果、dirty 版本、CAS 与 epoch 影子重建，规定取消竞争和旧命令边界；DDL 仅候选，实际约束、锁与故障恢复尚未验证。 |
| **PASS** | 覆盖 14 个指定故障位置、可能状态、重试/释放条件、权威依据和收敛目标；风险未描述为已解决。 |
| **NOT RUN** | 候选 B 的完整跨实例 fencing、确认/释放模型与正确性证明；Redis 影子用于交易准入或正式接入。 |

安全不变量（设计目标而非实测跨系统保证）：一个 `(user, requestId)` 只绑定一组参数和最多一个订单；MySQL 事务维护库存非负及业务唯一性；未知结果不得补偿；提交订单的候选预留不得释放；旧 epoch/版本不得覆盖新投影；只有排空并追平后比较跨系统值。活性依赖主库恢复、恢复任务与人工处理；持久未决状态不因重试耗尽变成失败。

## 实际命令与结果

- **PASS**：设置 `JAVA_HOME` 指向 `.local/jdk21` 内 JDK 并将 bin 前置 PATH；测试库 URL 为 `jdbc:mysql://127.0.0.1:3308/pulsepass_test`，bench 为 `jdbc:mysql://127.0.0.1:3309/pulsepass_bench`；从本机忽略的 `.env` 加载 MYSQL_USER/MYSQL_PASSWORD 到各 TEST_DB/BENCH_DB 环境变量。于 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=RedisInventoryLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0；Tests run **31**，Failures **0**，Errors **0**，Skipped **0**。其中 RedisInventoryLabIT 为 1 个 JUnit 矩阵测试（A–J 三轮），PulsePassApplicationTests 1、SchemaConstraintsIT 7、ActivityTicketApiIT 6、PurchaseIT 7、CancellationIT 7、MysqlConcurrencyLabIT 2，共既有回归 30。Maven 输出在忽略的 `backend/target/phase31-test.log`。Redis 测试后 `docker compose -f infra/compose.redis-lab.yaml exec -T redis redis-cli DBSIZE` 退出 0、返回 0（仅该实例 DB 0）；未删除卷。

- **PASS**：`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 退出 0，Ran **4** tests，OK。测试为单进程抽象模型，假定行锁串行、事务原子和身份可信；不是 Redis/MySQL 联合故障测试。没有验证预扣释放、实际 SQL/锁、网络故障或 crash recovery。
- **PASS**：`git diff --check` 退出 0，README 仅有 CRLF 转换提示。Git 状态、stat 和未跟踪文件清单末次复核；未 commit、push、merge、tag。
- **PASS WITH LIMITATIONS**：对本轮 README、新文档、模型和审验执行凭据模式扫描，无实质凭据命中；有限模式扫描无法证明不存在所有秘密。没有把 target 日志或缓存加入 Git。

## 未验证假设、阻断和不适用项

- **NOT RUN**：Redis 与 MySQL 跨系统故障注入、生产 API 集成、数据库迁移、真正的状态机/worker 实现、幂等确认和释放并发、Redis 重建、AOF 数据回退、旧命令 fencing、性能对比。
- **NOT RUN**：候选 SQL 在 MySQL 中执行、唯一索引/外键/死锁行为、不同隔离级别与 MySQL 主库故障切换；候选注册表外键与非法请求的拒绝持久化策略还需补全。
- **N/A**：本设计未改变正式购票路径，不需要宣称线上灰度、生产容量、MQ 或回滚部署测试。
- **PASS WITH LIMITATIONS**：Phase 3.2 前需先确定可信身份、幂等保留与 API、候选 DDL 和非法请求处理、覆盖所有库存写路径的版本更新，以及 MySQL 提交结果恢复语义。若进一步采用 Redis 预扣，还须先证明持久 token、跨实例/延迟命令 fencing、对账及安全重建；当前不具备这些条件。

## 最终审验结论

**PASS WITH LIMITATIONS**：Phase 3.1 设计、离线模型与既有实验回归已完成；模型和正常环境测试不证明真实 Redis/MySQL 故障恢复或强一致性。正式交易链路没有接入该设计。
