# Phase 1.1 审验记录

## 1. 基本信息

2026-11-23，Windows 11、PowerShell；Temurin Java 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker Engine 29.9.2、Compose 5.6.1、真实 MySQL 8.4.7。分支 `feat/phase-1-db-schema`，HEAD `d3caac9`；起点干净，Phase 1.0 已提交。审验范围为 Flyway、五表 DDL、真实数据库约束与隔离持久化；不包含业务接口及并发交易。

## 2. 文件变更

- 修改 `backend/pom.xml`：增加 Boot 管理版本的 Flyway core、MySQL 支持；`PulsePassApplicationTests.java`：无数据库上下文测试排除 Flyway 自动配置；`README.md`：范围、迁移与测试说明；`.gitignore`：允许跟踪迁移 SQL，其他 SQL 导出仍忽略。
- 新增 `V1__create_core_tables.sql`：五表、索引与约束；`V2__strict_status_collation.sql`：状态列改为 NO PAD 排序规则；`SchemaConstraintsIT.java`：隔离库迁移、约束和结构测试；`infra/compose.test.yaml`：独立测试容器和卷；本审验文档。
- 无业务 Controller、Service 或其他超范围实现。

## 3. DDL 验证

V1 的五表均使用 InnoDB、utf8mb4、`utf8mb4_0900_as_cs`，主键为自增 `BIGINT UNSIGNED`，相应外键同类型；时间使用 `DATETIME(3)`，金额 `DECIMAL(10,2)`。删除及主键更新使用 RESTRICT。库存 `total >= 0` 且 `0 <= available <= total`；整型最大值由 MySQL INT 类型决定。票种唯一库存外键只能保证至多一行，至少一行仍须业务事务保证。

`ticket_types(activity_id,id)` 为组合唯一键，`orders(activity_id,ticket_type_id)` 引用该键；订单还引用用户及活动。订单生成列 `active_order_marker` 对 CONFIRMED 为 1，对 CANCELLED 为 NULL，与 Phase 0.2 的 `active_activity_id` 方案对同一用户和活动的唯一性等价；`uq_order_active(user_id,activity_id,active_order_marker)` 允许多个 NULL。`available` 沿用已审查设计名称，对应需求示例的 `available_stock`。`CONFIRMED` 不代表付款。

状态 CHECK 使用 V2 的 `utf8mb4_0900_as_cs`（区分大小写、NO PAD），避免 `utf8mb4_bin` 的尾空格比较放宽状态。名称同样大小写、重音敏感且 NO PAD；时间约定由应用以 UTC 写入，DATETIME 本身无时区。测试查询 information_schema 确认五张 InnoDB 表、生成列、两列组合外键、唯一索引三列和八条 CHECK；主键、其他索引和 RESTRICT 定义在 V1，相关行为由实际操作验证。Flyway 历史实际应用并校验 V1、V2。

## 4. 测试矩阵

各行前置条件均为隔离 MySQL 8.4.7、已迁移 `pulsepass_test`；每个方法创建自身事务内用户、活动和票种，结束回滚。证据均为 `SchemaConstraintsIT` 方法及最终两次 7/0/0/0 结果。

| 场景 | 方法 / SQL | 预期及实际 | 结果 |
| --- | --- | --- | --- |
| Flyway 历史、表、生成列、组合外键、唯一索引、CHECK | `migrationAndSchemaMetadata`，查询 information_schema | V1/V2 成功，五表、两列外键、三列唯一索引、八项 CHECK | PASS |
| 库存 0、1、条件更新 | `inventoryBoundsAndConditionalDecrement`；`UPDATE ... available=available-1 ... available>0` | 1→0 影响 1 行；再更新 0 行；读取为 0；0 库存可插入 | PASS |
| 库存负数、超上限、缺失票种、重复库存 | `inventoryRejectsBadValuesAndDuplicate` | 数据库分别返回 3819、1452、1062；同时冲突的 CHECK 不假设执行顺序 | PASS |
| 第一笔有效订单、重复、取消重购及多笔历史 | `confirmedUniquenessAndCancellationHistory` | 合法写入；重复返回 1062 和 `uq_order_active`；取消后重购和两个取消记录成功 | PASS |
| 不同用户或活动 | 同上 | 不同活动及不同用户的 CONFIRMED 成功 | PASS |
| 非法状态、大小写、尾空格、写入生成列 | `invalidStatusAndGeneratedColumnRejected` | CHECK 3819；显式写生成列 3105 | PASS |
| 正确及错误活动票种、缺失用户或票种 | `orderForeignKeysAndRestrictDeletes` | 正确插入成功；错误外键 1452，并匹配相应约束名 | PASS |
| 删除引用中的用户、活动、票种 | 同上 | 1451，删除被拒绝 | PASS |
| 活动时间、活动/票种状态、票价及订单价格 | `priceStatusAndSaleWindowChecks` | 不合法值被相应 CHECK 以 3819 拒绝 | PASS |
| 测试卷容器重建 | 独立测试库插入标记行、`up -d --force-recreate`、重新查询 | 前后均 1；删除标记后五表均 0 | PASS |
| 并发竞争与购票事务 | 未执行 | 不在本阶段 | NOT RUN |

## 5. 执行命令和结果

以下为实际命令；`<密码来自 .env>` 是脱敏说明，不是字面参数。所有 Maven 命令在 `backend` 执行，Java 21 已设置：

```powershell
$env:JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:TEST_DB_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'
$env:TEST_DB_USERNAME='pulsepass'
$env:TEST_DB_PASSWORD=(Get-Content ..\.env | Where-Object { $_ -like 'MYSQL_PASSWORD=*' }).Split('=',2)[1]
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' compile test
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' '-Dtest=SchemaConstraintsIT' test
```

`compile test` 退出 0，默认上下文测试 Tests run 1、Failures 0、Errors 0、Skipped 0；最终版本的 `SchemaConstraintsIT` 在 V2 迁移后及再次运行均退出 0，各 Tests run 7、Failures 0、Errors 0、Skipped 0。首次组合执行 V1 迁移成功但测试 8 项中 1 项失败，原因和修复见第 11 节。另设置 `DB_URL=$env:TEST_DB_URL`、`DB_USERNAME=$env:TEST_DB_USERNAME`、`DB_PASSWORD=$env:TEST_DB_PASSWORD`，执行同一 Wrapper 命令的 `'-Dtest=SchemaConstraintsIT,DatabaseConnectionIT' test`，V2 前退出 0，Tests run 8、Failures 0、Errors 0、Skipped 0；Spring Boot 日志显示 Flyway 自动验证、V1 已是最新。

从项目根目录执行：`docker compose --env-file .env -f infra/compose.test.yaml config --quiet`、`docker compose --env-file .env -f infra/compose.test.yaml up -d`、`docker compose --env-file .env -f infra/compose.test.yaml ps` 均退出 0；容器 healthy，3308 映射。容器内应用账户以 `MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u "$MYSQL_USER" pulsepass_test` 执行 `SELECT VERSION(), DATABASE(); SHOW TABLES; SHOW GRANTS;`，退出 0，迁移前表为空、账户仅有测试库权限。

持久化：用上述 mysql 命令执行 `INSERT INTO users(id,created_at) VALUES (9000001,UTC_TIMESTAMP(3)); SELECT COUNT(*) FROM users WHERE id=9000001;`，随后 `docker compose --env-file .env -f infra/compose.test.yaml up -d --force-recreate`，退出 0；再次以 mysql 执行 `SELECT COUNT(*) FROM users WHERE id=9000001; DELETE FROM users WHERE id=9000001;`，退出 0，重建前后计数均为 1。重建仅针对测试容器，卷未删除。

## 6. 正向测试

活动、票种、两名用户、订单及零/正库存真实写入，读取生成列和库存。不同活动及不同用户的有效订单，以及取消历史和重购均成功。测试数据在各自事务内回滚。

## 7. 反向测试

测试检查 MySQL `SQLException` 的供应商错误码，并在可确定时检查约束名；不是捕获任意异常即通过。CHECK 为 3819，重复键为 1062，引用不存在为 1452，受引用删除为 1451，写生成列为 3105。

## 8. 数据隔离与清理

开发库 `pulsepass` 初查 `SHOW TABLES` 无表；未对其应用迁移或清理。专用容器 `pulsepass-phase11-test-mysql-1`，库 `pulsepass_test`，端口 3308，卷 `pulsepass-phase11-test_mysql_test_data`；创建前同名容器及卷均不存在。测试仅接受本机 `pulsepass_test` URL，并验证实际库名及版本；使用每方法独立事务回滚 DML，不假设 DDL 可回滚。V1、V2 及 Flyway 历史保留在测试卷供复用；持久化标记已删除，复核时五业务表均 0 行。原有开发卷和历史卷未重建或删除。

## 9. 未验证内容

NOT RUN：并发竞争、死锁、购票事务回滚、取消和库存回补的业务实现、Redis/MySQL 一致性、大规模压力测试、生产环境迁移、应用 UTC 时区处理。条件更新的单线程测试不构成并发安全证明。

## 10. Git 检查

起点 `git status` 干净，`git log -5 --oneline` 显示 Phase 1.0 提交；`git branch -avv` 为本地功能分支，`git remote -v` 无输出。最终执行 `git status --short --branch`、`git diff --stat`、`git diff --check`、`git ls-files --others --exclude-standard`；后者单独列出未跟踪文件，普通 diff 不包含它们。`.env` 被忽略；模板和新增文件检查未发现真实密码。未 commit、push、tag、merge。

## 11. 风险和遗留问题

- 高：事务、并发、死锁及业务规则未实现或实测；库存与订单数量一致性不能由本次约束单独保证。
- 中：Boot 管理的 Flyway 在 MySQL 8.4.7 上警告官方支持测试仅至 8.1；本次迁移与约束已实测，但升级前需评估兼容版本并复验。
- 中：开发库尚未迁移；首次启动将自动迁移目标库，须确认连接对象和已有数据。MySQL DDL 不保证事务回滚，迁移失败需按实际结构处理，不能盲目 clean。
- 中：每票种至少一行库存、UTC 写入及 Java 有符号 long 与 BIGINT UNSIGNED 上半区的映射仍需业务层约束。
- 首次负总量测试同时违反 `ck_inventory_total` 和 `ck_inventory_available`，实际先返回后者；断言改为检查明确的 3819 错误码，不假定两约束的执行顺序，修正后重跑通过。
- V1 既已应用，发现 `utf8mb4_bin` 的 PAD SPACE 可能接受状态尾空格后新增 V2（不改写已应用 V1）；V2 迁移、非法尾空格测试及重复执行均通过。
- 仓库原有 `*.sql` 忽略规则隐藏迁移脚本；为迁移目录增加例外并重新检查未跟踪文件。
- Maven 首次重复测试的自动权限审查超时，按提示重试后执行成功。

## 12. 最终结论

**PASS WITH LIMITATIONS**：隔离 MySQL 实际应用并校验 V1/V2，最终数据库集成测试两次各 7 项全部通过，测试数据回滚及隔离卷跨重建持久化已验证。Flyway 版本警告、开发库未迁移、业务与并发行为未实现等限制见上；不能将单线程约束测试视为并发正确性证明。
