# Phase 2.1 独立审验

## 基本信息与变更

2026-11-23，Windows、Java 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、MySQL 8.4.7、REPEATABLE READ。起点分支 `experiment/phase-2-mysql-concurrency`，HEAD `3edfd02`，工作区干净，Phase 1.4 已提交；无远程。新增 `infra/compose.bench.yaml`、`backend/src/test/java/com/pulsepass/concurrency/MysqlConcurrencyLabIT.java`、`docs/10-mysql-concurrency-lab.md` 和本审验文档。生产业务代码、正式 Flyway 迁移与数据库约束未改。

## 隔离、SQL 和线程证据

独立服务/卷、127.0.0.1:3309、`pulsepass_bench`；实验代码只在测试源码，实际库名和版本校验。表有库存非负 CHECK 和 `(run_id,user_id)` 唯一键。A 为 `SELECT available`、Java 旧值减一、`UPDATE lab_inventory SET available=? WHERE run_id=?`；B 为 `UPDATE lab_inventory SET available=available-1 WHERE run_id=? AND available>0`；C 为 `SELECT available FROM lab_inventory WHERE run_id=? FOR UPDATE`，接着更新。更新与 INSERT 同事务。

每轮 UUID，真实独立 JDBC 事务；A1 两读完成后释放写入门，其他场景开始门在取锁前。锁持有者与等待者独立连接，等待者实际返回 1205/40001，回滚后持有者提交，等待者随后成功取锁。无 Java synchronized；有协调和 Future 超时。异常分为售罄、1062 重复、1213 死锁、1205 锁超时、其他 SQL、协调超时；均不自动重试。矩阵未观察到死锁及非重复数据库异常；死锁回滚路径有实现但未实测。

## 实测逐轮结果

所有订单均为 CONFIRMED；提交事务数包括售罄后无写入提交，重复键事务回滚。业务拒绝数为售罄加重复。数据库异常列不含作为业务重复冲突分类的 1062；每次该冲突均为 1062 / SQLSTATE 23000。`lost` 表示订单已提交导致 `available + orders > initial`，本实验无取消或补货。库存非负 CHECK 和 `(run_id,user_id)` 唯一键始终启用；它们不能单独保证库存守恒。

| 场景/轮 | run_id | 初始 | 线程/请求 | 提交事务 | 成功 | 售罄 | 重复 | 数据库异常 | 库存 | 订单 | 超售 | 丢失更新 | 守恒 | 一人一单 |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|---|
| A1/1 | `1a195986-479c-436f-ac2b-46e9f9c20bf0` | 1 | 2/2 | 2 | 2 | 0 | 0 | 0 | 0 | 2 | 1 | true | false | true |
| A1/2 | `9afbd6a7-1336-4574-bd37-7c8e4bf53a36` | 1 | 2/2 | 2 | 2 | 0 | 0 | 0 | 0 | 2 | 1 | true | false | true |
| A1/3 | `04bccfd6-0144-49f3-bc9c-7dbade578801` | 1 | 2/2 | 2 | 2 | 0 | 0 | 0 | 0 | 2 | 1 | true | false | true |
| A1/4 | `ebb5097e-f33a-4b5a-818c-6d91c2f14e7a` | 1 | 2/2 | 2 | 2 | 0 | 0 | 0 | 0 | 2 | 1 | true | false | true |
| A1/5 | `3fa64404-e028-4dbe-a95c-136128f7bbcf` | 1 | 2/2 | 2 | 2 | 0 | 0 | 0 | 0 | 2 | 1 | true | false | true |
| B1/1 | `9cdd0894-a00e-4c21-be06-c24284b7c9db` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| B1/2 | `1bf2cc4f-3b08-42aa-b3f2-c86252927081` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| B1/3 | `a6dd5840-ae0b-4895-b80b-ce3488d6c89c` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| B1/4 | `3be97ef4-a9af-4c56-aa9b-e13cb7a666b9` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| B1/5 | `ef7cbc18-0ae9-4216-8a47-dc388f71eef5` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| C1/1 | `c80b211a-3b30-4cb4-a4e8-10c572c1893d` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| C1/2 | `640220b8-437d-4b5d-96f2-aad02a374807` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| C1/3 | `989bdbf1-f718-4943-8ec1-722c54f2a325` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| C1/4 | `d312112e-bf90-4ef6-9745-81b349d689ee` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| C1/5 | `bc889f55-72b0-4073-bb40-720c60ab6f70` | 1 | 2/2 | 2 | 1 | 1 | 0 | 0 | 0 | 1 | 0 | false | true | true |
| B2/1 | `a05359b9-d5f3-407d-a73d-729f193c2f50` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| B2/2 | `e80d95af-fb33-44d5-8d8c-476217f2ae0d` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| B2/3 | `81f6d325-ec92-4d76-bdfa-f29ed3e3b48a` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| B2/4 | `884370fa-a385-4145-9274-a56fc44b4655` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| B2/5 | `d9e2206f-dc7b-440c-b2b5-517d42061a30` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| C2/1 | `d0d7386f-1d0a-43a1-b2dc-482d8b8792ed` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| C2/2 | `69590918-9902-4a93-8cc2-e3ee7cbbf7be` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| C2/3 | `9629f8f7-ad4e-4ca6-96af-3bdad23b0822` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| C2/4 | `d6001e45-4523-4f51-9f44-5d60ddb4df1b` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| C2/5 | `62fb0272-9652-40d7-87bb-225a2d27a70c` | 10 | 20/20 | 20 | 10 | 10 | 0 | 0 | 0 | 10 | 0 | false | true | true |
| A2/1 | `c8d8ecd9-8ed1-41de-8b19-58ecb3eed61e` | 10 | 20/20 | 20 | 20 | 0 | 0 | 0 | 9 | 20 | 10 | true | false | true |
| A2/2 | `d010d790-9e25-43f3-9dd8-0e392f91f4a7` | 10 | 20/20 | 20 | 20 | 0 | 0 | 0 | 9 | 20 | 10 | true | false | true |
| A2/3 | `d7ecf1bd-e7dc-46b7-a00f-f8398868b602` | 10 | 20/20 | 20 | 20 | 0 | 0 | 0 | 9 | 20 | 10 | true | false | true |
| A2/4 | `bd35e614-e689-46f8-ac9b-e7770deaf24f` | 10 | 20/20 | 20 | 20 | 0 | 0 | 0 | 9 | 20 | 10 | true | false | true |
| A2/5 | `2e09ab0d-5c99-4a25-9b05-cfc0d64ffcb0` | 10 | 20/20 | 20 | 20 | 0 | 0 | 0 | 9 | 20 | 10 | true | false | true |
| B3/1 | `6e2a1754-8fe4-4d9c-bf75-30caeb4c2c77` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| B3/2 | `653e9ff1-e5cd-4861-a809-05a79e1256f6` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| B3/3 | `8b46210e-26e8-4d43-99a0-fb428fed2600` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| B3/4 | `d4ae95d8-bb6a-4874-ac06-e97eec07470a` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| B3/5 | `85be0e6b-b3db-4e0a-828b-e65796a961c1` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| C3/1 | `84c66cc7-4aaa-4683-b1f8-61fd39700b6a` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| C3/2 | `8f742421-e8f2-4bec-9ca1-cd856d29756e` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| C3/3 | `98152e4b-b0a6-4580-a148-d0bcdd02c742` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| C3/4 | `c0255e74-bebf-40fa-8c07-b9842673d198` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |
| C3/5 | `abf0074e-ee88-4688-bc4b-5489cff11fc1` | 10 | 20/20 | 1 | 1 | 0 | 19 | 0 | 9 | 1 | 0 | false | true | true |

## 结果与一人一单

A1 五轮均超售 1 且守恒失败；A2 五轮均超售 10，库存 9、订单 20。B/C 两种规模均无超售、守恒成立；B3/C3 均一人一单，19 个重复键 1062/23000 触发回滚，最终库存 9、有效订单 1。超售及守恒分别计算；本次所有库存非负、一人一单均成立，但 A 仍不安全。

## 命令与回归

从仓库根目录：`docker compose --env-file .env -f infra/compose.bench.yaml up -d --wait`，退出 0。现有测试库已运行。后续在 `backend` 执行（密码从忽略的本地 .env 读取，未写入仓库）：

```powershell
$env:JAVA_HOME=(Get-ChildItem '..\.local\jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$env:TEST_DB_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'
$env:TEST_DB_USERNAME='pulsepass'
$env:TEST_DB_PASSWORD=(Get-Content ..\.env | Where-Object { $_ -like 'MYSQL_PASSWORD=*' }).Split('=',2)[1]
$env:BENCH_DB_URL='jdbc:mysql://127.0.0.1:3309/pulsepass_bench'
$env:BENCH_DB_USERNAME=$env:TEST_DB_USERNAME
$env:BENCH_DB_PASSWORD=$env:TEST_DB_PASSWORD
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

退出 0：30 项，失败 0、错误 0、跳过 0。分别为上下文 1、Schema 7、活动票种 6、购票 7、取消 7、实验 2。回归中的 3819/HY000 是预期的约束失败注入。第一次在受限沙箱运行相同 Maven 命令无法连接 MySQL，出现通信错误；运行未完成而中断，退出 1，不计为通过。随后允许本机数据库访问后完整重跑通过。启动后 MySQL healthy。

## 清理、Git 与敏感信息

每个完成轮次均按自身 run_id 删除订单和库存，并独立查询确认两表该 run 残留均为 0；锁验证行也删除。实验专用容器和卷保留，未删除历史卷、开发库、测试库或执行 Flyway clean。随后通过独立 Docker exec 只读查询整个实验库：lab_inventory 0 行、lab_order 0 行，退出 0。Git 起点 `status`、`log -5`、`branch -avv`、`remote -v`、`diff --check` 已检查，最终 `git status --short --branch` 和 `git ls-files --others --exclude-standard` 显示上述四个新增文件，`git diff --check` 通过；已跟踪文件无变更，因此 `git diff --stat` 为空。`.env` 被忽略；未将密码写入新增文件，模式扫描不能证明不存在所有秘密。未 commit、push、merge、tag。

## NOT RUN 与风险

真实死锁、未知提交结果、连接断开、性能和大规模压测 NOT RUN；没有自动故障重试。实验使用单库存行及少量线程，不代表正式系统的所有事务路径及生产性能。实验卷保留供复核；需清理时仅处理明确识别的实验资源。

## 最终审验结论

**PASS WITH LIMITATIONS**：受控 A 超售、B/C 正确性、锁等待、同用户唯一性与指定回归均有实测；上述未测场景和生产性能不能据此推断。
