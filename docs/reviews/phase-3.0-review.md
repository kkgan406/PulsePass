# Phase 3.0 独立审验

## 基本信息和 Git

- **PASS**：2026-11-23（Asia/Shanghai），Windows、Java 21、Spring Boot 3.5.7、Maven Wrapper 3.9.16。开始时 `git status` 干净，分支 `experiment/phase-3-redis-lua`，HEAD `5fd6b90 perf: compare HikariCP pool sizes under ticket contention`；Phase 2.4 已提交。`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 已执行，remote 无输出。没有创建分支或提交。
- **PASS**：文件变更为 README、测试作用域 Lettuce 依赖、独立 Compose、两个测试 Lua、测试类、实验文档和本审验。正式服务、API、迁移和订单状态机未改动。

## Redis 隔离与设计

- **PASS**：`docker version` 显示 Engine 29.9.2，Compose 5.6.1；`docker images` 起初无 Redis，现有 MySQL 容器保持运行。`docker info --format '{{.NCPU}} CPUs / {{.MemTotal}} bytes'`：16 CPU、8013561856 字节 Docker 内存。`docker pull redis:7.4.7` 退出 0，digest `sha256:976ab0f0939b78c06d802bcd3bea44c5142ea9a756a57b861e08819817f768c8`。镜像检查和资源检查在创建实验服务之前完成。
- **PASS**：`docker compose -f infra/compose.redis-lab.yaml up -d` 退出 0；独立项目 `pulsepass-phase30-redis-lab`、网络 `pulsepass-phase30-redis-lab-network`、卷 `pulsepass-phase30-redis-lab-data`，回环 6383。`redis-server --version` 实际 7.4.7；末次 `ps` healthy，inspect restart 0、OOM false。未删除任何已有容器或卷。
- **PASS**：`redis-cli CONFIG GET appendonly appendfsync save` 实测 yes、everysec、空 save。AOF 每秒刷盘仍可能丢最近写入；卷故障亦会丢失；无密码，仅供回环实验。
- **PASS**：Lua 返回 RESERVED、ALREADY_RESERVED、SOLD_OUT、ALREADY_RELEASED、RELEASED、NOT_FOUND、INVALID_STATE；调用端实际类型 String。先验证键类型、库存格式/范围、requestId 和状态，然后写入。原子执行不是错误回滚；首次写入后发生异常可能部分写入。

## 执行命令与结果

- **FAIL（已纠正）**：首次普通沙箱运行 Maven 退出 1，无法写入 Maven 本地缓存；授权访问后以 `JAVA_HOME=F:\Java` 执行实验及回归各退出 1，编译器不支持 release 21。没有伪装为测试通过。
- **PASS**：改用 `JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)` 并将其 bin 前置 PATH，在 backend 执行 `.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=RedisInventoryLabIT'`，最终退出 0；Tests run 1、Failures 0、Errors 0、Skipped 0；一个 JUnit 测试包含 A–J 每项三轮。
- **PASS**：设置 `TEST_DB_URL=jdbc:mysql://127.0.0.1:3308/pulsepass_test`、`BENCH_DB_URL=jdbc:mysql://127.0.0.1:3309/pulsepass_bench`，用户名和密码从本机忽略的 `.env` 中的 MYSQL_USER/MYSQL_PASSWORD 加载到相应环境变量，执行 `.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'`，退出 0。Flyway 报告 MySQL 8.4 高于其已测试版本的警告。

```text
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 13.19 s -- in com.pulsepass.ActivityTicketApiIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.157 s -- in com.pulsepass.CancellationIT
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 9.126 s -- in com.pulsepass.concurrency.MysqlConcurrencyLabIT
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.883 s -- in com.pulsepass.PulsePassApplicationTests
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.492 s -- in com.pulsepass.PurchaseIT
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.473 s -- in com.pulsepass.SchemaConstraintsIT
[INFO] Tests run: 30, Failures: 0, Errors: 0, Skipped: 0
```

## 结果和库存审计

- **PASS**：A–E 三轮分别覆盖单请求、售罄、重复 requestId、释放与重复释放。D/E 为同一 run 的先后步骤；余下场景每轮使用独立 runId。实际库存与哈希经 Redis GET/HGETALL 查询。所有合法状态下 `initial = available + RESERVED` 且库存范围正确。
- **PASS**：F 三轮各 1 RESERVED / 1 SOLD_OUT；G 三轮各 10 RESERVED / 90 SOLD_OUT，Redis 哈希各 10 个有效预留；H 每轮 1 RESERVED / 19 ALREADY_RESERVED；I 释放与重复预留竞争后旧 ID 返回 ALREADY_RELEASED，新 ID 才能重新预留。独立连接、固定最多 20 线程、起始门和 Future 限时；100 请求是分批竞争，不能声称同时到达。
- **PASS**：J 缺库存、非法字符串、负数、超初始值、库存键错误类型、无记录释放、非法 ID、错误状态均拒绝；断言相关库存或记录未被脚本改变。缺失/非法库存时公式无法计算，错误状态为故意注入并保留，手动移除注入后查询守恒；不将破坏状态时的公式描述为通过。
- **PASS**：下列最终运行原始查询摘要是测试自身输出；状态数包括 RELEASED，active 仅 RESERVED。返回计数与 Redis 实际查询分开验证。

```text
REDIS redis_version:7.4.7
LAB A/1 run=c97a9fd1-687e-4169-bb65-432ac29f8271 initial=10 available=9 active=1 states=1 conserved=true
LAB B/1 run=d2eef190-ff0d-4a85-97a2-d1ff80a02f93 initial=0 available=0 active=0 states=0 conserved=true
LAB C/1 run=28e61f99-6e27-4c04-8b21-1933b8d75b2d initial=10 available=9 active=1 states=1 conserved=true
LAB D/1 run=51d31dd7-565c-407f-9958-b1e98a311af9 initial=10 available=10 active=0 states=1 conserved=true
LAB E/1 run=51d31dd7-565c-407f-9958-b1e98a311af9 initial=10 available=10 active=0 states=1 conserved=true
LAB F/1 run=11747bb9-c38d-47a2-b178-b6fcda7c246a initial=1 available=0 active=1 states=1 conserved=true
RESULT F [RESERVED, SOLD_OUT]
LAB G/1 run=6a928913-36ec-4f83-a7d6-19fee27c4ca2 initial=10 available=0 active=10 states=10 conserved=true
RESULT G RESERVED=10 SOLD_OUT=90 type=java.lang.String
LAB H/1 run=f49799c8-8e25-4de7-a2c5-e07d6d0eb852 initial=10 available=9 active=1 states=1 conserved=true
LAB I/1 run=604d61b8-1508-4817-b50f-d678dc10748f initial=10 available=10 active=0 states=1 conserved=true
LAB I-new/1 run=604d61b8-1508-4817-b50f-d678dc10748f initial=10 available=9 active=1 states=2 conserved=true
LAB J/1 missing/invalid stock, missing reservation, invalid request/state rejected; corrupt state retained
LAB J/1 run=a9a73ff5-734a-4a65-8958-37e96d985b65 initial=10 available=10 active=0 states=0 conserved=true
LAB A/2 run=e82700b1-988f-40f3-bffc-90863b6c9744 initial=10 available=9 active=1 states=1 conserved=true
LAB B/2 run=8e931bba-9745-4bdd-85ed-6a62a9956c08 initial=0 available=0 active=0 states=0 conserved=true
LAB C/2 run=8cd5732a-2c28-4b74-a419-6ae120cf426b initial=10 available=9 active=1 states=1 conserved=true
LAB D/2 run=52bc66a1-0e2d-4945-bfe0-070a48eb28d7 initial=10 available=10 active=0 states=1 conserved=true
LAB E/2 run=52bc66a1-0e2d-4945-bfe0-070a48eb28d7 initial=10 available=10 active=0 states=1 conserved=true
LAB F/2 run=d5f42701-be42-4bea-81d3-950ef2a8d2aa initial=1 available=0 active=1 states=1 conserved=true
RESULT F [SOLD_OUT, RESERVED]
LAB G/2 run=0947ffaf-7711-48d7-b1dc-415420a7cfb3 initial=10 available=0 active=10 states=10 conserved=true
RESULT G RESERVED=10 SOLD_OUT=90 type=java.lang.String
LAB H/2 run=30238e93-f6b6-4102-a829-4c4f4767df92 initial=10 available=9 active=1 states=1 conserved=true
LAB I/2 run=0689f767-32c5-4cdd-abe5-bcac7028c6e6 initial=10 available=10 active=0 states=1 conserved=true
LAB I-new/2 run=0689f767-32c5-4cdd-abe5-bcac7028c6e6 initial=10 available=9 active=1 states=2 conserved=true
LAB J/2 missing/invalid stock, missing reservation, invalid request/state rejected; corrupt state retained
LAB J/2 run=eee013a7-924d-44cd-9593-ef6a14e3ea9f initial=10 available=10 active=0 states=0 conserved=true
LAB A/3 run=ce16a44e-2482-4e1a-bc4a-79a2b684d7fd initial=10 available=9 active=1 states=1 conserved=true
LAB B/3 run=9fbc2f6e-0237-466b-ba4c-ce3d575ff3da initial=0 available=0 active=0 states=0 conserved=true
LAB C/3 run=57f91ac5-4c8a-4e7b-a60b-5de9135e004e initial=10 available=9 active=1 states=1 conserved=true
LAB D/3 run=f9149158-6ac0-4195-80a8-e68655f87c4c initial=10 available=10 active=0 states=1 conserved=true
LAB E/3 run=f9149158-6ac0-4195-80a8-e68655f87c4c initial=10 available=10 active=0 states=1 conserved=true
LAB F/3 run=3317d380-a30a-473c-af93-98ec1325aa15 initial=1 available=0 active=1 states=1 conserved=true
RESULT F [SOLD_OUT, RESERVED]
LAB G/3 run=490b179f-b872-4cc7-9770-219cb77f0d54 initial=10 available=0 active=10 states=10 conserved=true
RESULT G RESERVED=10 SOLD_OUT=90 type=java.lang.String
LAB H/3 run=33dab0b7-1e9e-4da8-bc0b-135d7e6907d7 initial=10 available=9 active=1 states=1 conserved=true
LAB I/3 run=45e6f31f-3a12-4336-b6fc-3904b7929ca2 initial=10 available=10 active=0 states=1 conserved=true
LAB I-new/3 run=45e6f31f-3a12-4336-b6fc-3904b7929ca2 initial=10 available=9 active=1 states=2 conserved=true
LAB J/3 missing/invalid stock, missing reservation, invalid request/state rejected; corrupt state retained
LAB J/3 run=9fd4a446-577c-4e9d-9734-dca1f2f64a9d initial=10 available=10 active=0 states=0 conserved=true
```

## 清理、安全与未完成项目

- **PASS**：每轮只 DEL 两个完整 runId 键，并通过 EXISTS 验证；`docker compose -f infra/compose.redis-lab.yaml exec -T redis redis-cli DBSIZE` 退出 0，返回 0，仅反映此独立实例的 DB 0。没有 FLUSH 或模糊删除；独立容器、网络和 AOF 卷仍保留运行。异常中止可能留下键。
- **PASS**：`git diff --check` 退出 0，仅换行提示；`git diff --stat` 只覆盖已跟踪文件，新增文件另由 `git ls-files --others --exclude-standard` 检查。未提交、推送、合并或打标签。
- **PASS**：对新增脚本、测试、Compose 和实验文档以 `rg -n -i '(password\s*[:=]\s*[^$\s]+|-----BEGIN [A-Z ]*PRIVATE KEY-----|AKIA[0-9A-Z]{16})'` 扫描无命中（rg 退出 1 表示无匹配）；该有限模式不能证明没有所有秘密。
- **NOT RUN**：Redis 重启、断电、AOF 损坏、OOM/脚本中途错误注入、Cluster、TTL 过期、生产部署、MySQL/Redis 联合故障、性能压测和公平 HTTP 对照。没有模拟 Redis 故障恢复；仅分析边界。
- **N/A**：本轮无 MySQL 订单确认、分布式补偿或 MQ，不涉及正式链路性能提升结论。
- **风险**：Redis 预留成功后进程崩溃或订单创建失败会滞留；订单提交与响应丢失可能造成未知结果；数据丢失、记录过期或被篡改可能破坏去重或守恒。需后续可信持久状态、MySQL 协调、对账和幂等补偿。初始库存由可信调用者传入，脚本不验证其来源；未经改造不可用于正式业务。

## 最终审验结论

**PASS WITH LIMITATIONS**：独立 Redis 实验与现有 30 项回归通过；结论限于本机正常运行下的小规模正确性，故障恢复及跨系统一致性尚未验证或解决。
