# Phase 3.3-S 独立审验

## 基本信息与 Git

- **PASS**：2026-11-23，Asia/Shanghai；Windows 11、Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker Engine 29.9.2/Compose 5.6.1；隔离 MySQL 8.4.7 和 Redis 7.4.7。`java -version`、`.\mvnw.cmd -version`、`docker compose version`、`docker version --format '{{.Server.Version}}'` 已执行且退出 0。
- **PASS**：起始分支 `docs/phase-3-shadow-closure`，HEAD `4b31e3e fix: harden Redis shadow fencing and crash recovery`；工作区干净，Phase 3.3-R 已提交。执行 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`；remote 无输出。不创建分支或提交。
- **PASS**：本轮仅修改 `README.md`，新增 `docs/19-shadow-architecture-decision.md` 与本审验；未修改实验实现、正式源码、正式 API、Flyway 或配置。`git diff --check` 退出 0，README 有 CRLF 转换提示。

## 证据与隔离检查

- **PASS**：复核 Phase 3.0–3.3-R 的实验文档、独立审验、三个 Shadow 测试类、Redis Lua、正式购票/取消代码和 V1/V2；架构决策按真实 MySQL/Redis、确定性/模型、仅设计、失败或未验证四类列出证据，保留局限。
- **PASS**：`git diff --name-status 5fd6b90..HEAD -- backend/src/main benchmarks infra/compose.yaml infra/compose.test.yaml infra/compose.perf.yaml infra/compose.perf-pool.yaml` 无输出；对 POM 的唯一差异为 test scope Lettuce。`rg -n -i 'redis|lettuce|shadow' backend/src/main backend/pom.xml` 仅命中该测试依赖。该比较以 Phase 2.4 提交为基准，不能代表外部环境的全部部署配置。
- **PASS**：本机 perf 应用 `Invoke-RestMethod http://127.0.0.1:8081/actuator/metrics/hikaricp.connections.max` 退出 0，VALUE=10；仅证明该运行实例。工作区 `git diff -- docs/reviews/phase-3.3-r-review.md` 无输出，原结论仍为 **FAIL**；Phase 3.3 也仍为 **FAIL**。3.0–3.2 原结论均为 PASS WITH LIMITATIONS。
- **PASS**：决策记录明确 MySQL 仍是演示链路，Redis Shadow 不参与交易准入；旧 INIT 可重建旧物理键，当前读路径的隔离依赖 MySQL 指针和协议参与者，未宣称彻底解决 Redis/MySQL TOCTOU。

## 实际运行的测试

- **PASS**：从 `.local/jdk21` 设置 JAVA_HOME 和 PATH，从本机被忽略的 `.env` 读取 MYSQL_USER/MYSQL_PASSWORD 到测试环境变量；TEST_DB_URL 指向本机 `127.0.0.1:3308/pulsepass_test`，BENCH_DB_URL 指向 `127.0.0.1:3309/pulsepass_bench`。在 backend 执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=ShadowFencingRemediationIT,ShadowRecoveryLabIT,ShadowInventoryLabIT,RedisInventoryLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 **0**，Tests run **36**，Failures **0**、Errors **0**、Skipped **0**；回归输出在被忽略的 `backend/target/phase33s-regression.log`。其中 3.3-R 为 3 个 JUnit 方法，3.3、3.2、3.0 各 1 个矩阵测试，原有 MySQL 回归 30 项；矩阵内部场景不是额外 JUnit 测试。

```text
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 12.39 s -- in com.pulsepass.ActivityTicketApiIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.291 s -- in com.pulsepass.CancellationIT
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.591 s -- in com.pulsepass.concurrency.MysqlConcurrencyLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.824 s -- in com.pulsepass.PulsePassApplicationTests
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.098 s -- in com.pulsepass.PurchaseIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.790 s -- in com.pulsepass.redislab.RedisInventoryLabIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.654 s -- in com.pulsepass.SchemaConstraintsIT
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 46.98 s -- in com.pulsepass.shadowlab.ShadowFencingRemediationIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.959 s -- in com.pulsepass.shadowlab.ShadowInventoryLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 10.14 s -- in com.pulsepass.shadowlab.ShadowRecoveryLabIT
[INFO] Tests run: 36, Failures: 0, Errors: 0, Skipped: 0
```

- **PASS**：`python -m unittest discover -s docs/models -p test_phase31_model.py -v` 退出 0，Ran 4 tests，OK；是离线模型而非跨系统故障测试。
- **PASS**：既有故障测试临时停止并恢复独立 Redis 6384、强制终止测试子进程；没有停止正式 MySQL 或 Redis 6383。测试后 `docker compose ... ps` 两 Redis 均 healthy，实验 DB 的 phase32 三表、phase33 两表及 phase33r 控制表查询行数 `0 0 0 0 0 0`，两隔离 Redis 的 DB 0 `DBSIZE` 均为 0；相应查询退出 0。MySQL CLI 输出命令行密码使用警告，未输出密码。卷、表、容器和既有日志保留；DBSIZE 只代表各自 DB 0。

## 未完成、风险和结论

- **NOT RUN**：本轮没有新做真实 worker 写后响应丢失、完整 worker 进程故障、持续自动扫描/租约、多 worker 过期 fencing、重复完整自动修复、连续故障、真实 AOF 回退、MySQL 主库切换及完整业务性能对照；已有测试通过不改变这些缺口。
- **PASS**：决策台账为上述各项和认证、请求级幂等、生产容量记录严重程度、正式部署阻断及解除条件。冻结 Shadow 为隔离研究，保留 MySQL 同步基线；未来非权威缓存/监控需另行按需求评估。
- **PASS WITH LIMITATIONS**：有限凭据模式扫描仅检查新增/修改文本，不证明不存在所有秘密。无原始敏感日志或临时缓存纳入 Git。
- **PASS**：结束 `git status`、`git diff --check`、`git diff --stat`、`git ls-files --others --exclude-standard` 已执行，未跟踪文档不出现在普通 diff stat；未 commit、push、merge、tag 或清理既有卷。

## 最终审验结论

**PASS**：Phase 3.3-S 的证据整理、文档和架构决策通过审验；该结论不表示 Redis Shadow 的生产级故障恢复已通过，原 Phase 3.3 和 3.3-R 均保持 FAIL。
