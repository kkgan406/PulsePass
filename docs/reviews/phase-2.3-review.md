# Phase 2.3 独立审验

## 基本信息、隔离和配置

- **PASS**：2026-11-23，分支 `perf/phase-2-bottleneck-analysis`，HEAD `449ed74`，起始工作区干净；Phase 2.2 已提交，无远程。起始检查 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check` 均完成。
- **PASS**：Windows 11、Ryzen 7 5800H、16 逻辑处理器、约 15.4 GiB RAM；Docker Linux、Java 21.0.13.1、Spring Boot 3.5.7、MySQL 8.4.7、k6 1.3.0。perf 容器 CPU、内存未单独限制；Docker Desktop 可见 7.463 GiB。JVM heap 指标最大约 2,004,877,310 B，Hikari max 10，MySQL max_connections 151、RR、锁等待超时 50 秒；Tomcat 实际线程上限 **NOT RUN**。
- **PASS**：新增 `infra/compose.perf-diagnostics.yaml`、`benchmarks/scripts/PerfMysqlSampler.java`、`benchmarks/scripts/PerfExplain.java`、`benchmarks/scripts/observe.py`、`benchmarks/scripts/diagnostic-account.py`、`docs/12-performance-bottleneck-analysis.md`、本审验文档。未改业务算法、正式约束或迁移。
- **PASS**：仅隔离 `pulsepass_perf` 和各轮 UUID 数据，启动日志与数据工具校验库名及版本；不使用开发库、集成测试库、并发实验库进行负载。业务账户未提权。独立诊断账户只在 perf 实例授予 Performance Schema SELECT、PROCESS 及 perf 库 SELECT，不修改全局配置。`python benchmarks/scripts/diagnostic-account.py create` 和 `drop` 在结束后另行验证，均退出 0；验证账户已删除。
- **PASS**：在 perf Compose 附加配置中仅通过 127.0.0.1:8081 暴露 Actuator metrics；启用时命令 `docker compose --env-file .env -f infra/compose.perf.yaml -f infra/compose.perf-diagnostics.yaml up -d --wait`，退出 0。该应用无 healthcheck，后续预热确认真实 HTTP 可用。

## 命令和观察证据

- **PASS**：`docker run --rm grafana/k6:1.3.0 version` 退出 0；版本 `k6 v1.3.0+dirty`。`docker inspect` 显示 app/MySQL 初始无单独 CPU/内存限制、restart 0、OOM false。
- **PASS**：通过 `PERF_DB_URL=jdbc:mysql://127.0.0.1:3310/pulsepass_perf`、`PERF_DB_USERNAME`、`PERF_DB_PASSWORD`、`MYSQL_CONNECTOR_JAR`、`JAVA_HOME` 配置工具；密码从忽略的 `.env` 读取。每轮命令 `python benchmarks/scripts/observe.py <name> <vus> <iterations>`：预热 `warmup 10 100`，正式依次 `v10r1`…`v10r3` 为 `10 100`、`v50r1`…`v50r3` 为 `50 20`、`v100r1`…`v100r3` 为 `100 10`，命令和 k6、数据库审计退出均为 0。内部运行固定 k6 1.3.0 容器，使用 Phase 2.2 `purchase.js`，实时采样并保留原始数据。
- **PASS**：监测轮次执行后，运行脚本增加了发现 MySQL 采样错误即停止的保护；该保护分支 **NOT RUN**。三轮未启动采样器对照实际命令为 `foreach($n in 1..3){ ./benchmarks/scripts/run.ps1 -Mode load -Vus 50 -Iterations 20 -Stock 1200 -Name "p23-control-$n"; if($LASTEXITCODE -ne 0){exit $LASTEXITCODE} }`，分别退出 0，k6 和审计均退出 0。
- **PASS**：应用账户缺少 Performance Schema digest SELECT，实际返回 SELECT denied；测试命令因 PowerShell 管道屏蔽 Java 退出码，外层退出 0，不能写成权限测试成功。只读诊断账户可读取锁、事务和 digest；普通 SELECT 及观察查询未改变库配置。
- **PASS**：只读诊断账户对 `EXPLAIN UPDATE` 返回 UPDATE command denied，第一次 EXPLAIN 进程退出 1；不扩权，改用已具更新权限的 perf 应用账户执行普通 EXPLAIN（不执行 UPDATE），退出 0。仅在该实例、该 SQL 样本上观察到 PRIMARY、`uq_order_active` 和 `uq_inventory_ticket`；详见分析文档。INSERT EXPLAIN **NOT RUN**。

## 重复负载与一致性

日期 2026-11-23；表中时间均为 UTC，东八区加 8 小时。开始与结束为启动到退出 k6 容器的宿主时间，含容器启动及退出；RPS 分母为 k6 summary 的实际场景持续时间（请求数 / rate），故不等于两个宿主时间相减。每轮 1,000 个请求、不同用户、初始库存 1,200，使用固定 VU `per-vu-iterations` 闭环模型：一个请求完成后该 VU 才发下一个；不保证固定到达率，RPS 不代表最大容量。所有请求成功，售罄、重复、其他 4xx、5xx、网络错误、超时及未知均为 0，checks 和 thresholds 通过。各场景的迭代数分别为 100、20、10，以保持相同请求总数。

| 轮次 / run_id | UTC 开始 → 结束 | VU × 迭代 | 请求/秒 | 秒数 | 平均 / P50 / P95 / P99 / 最大 ms |
|---|---|---:|---:|---:|---|
| v10r1 / `1e5bde3f-93c8-48dd-87a8-71c82d514048` | 10:37:55 → 10:38:01 | 10 × 100 | 191.38 | 5.225 | 51.60 / 50.27 / 63.43 / 90.40 / 108.85 |
| v10r2 / `8549d79e-9451-43fb-b130-97f8865b1c3d` | 10:38:09 → 10:38:18 | 10 × 100 | 195.35 | 5.119 | 50.54 / 47.81 / 71.65 / 93.52 / 118.44 |
| v10r3 / `b5f8292a-8afa-499c-ae06-0d7e14cb5639` | 10:38:25 → 10:38:35 | 10 × 100 | 207.09 | 4.829 | 47.67 / 45.82 / 60.85 / 108.32 / 118.20 |
| v50r1 / `f99c98b5-4c75-4ad9-a5fa-df48dfee85ef` | 10:38:41 → 10:38:47 | 50 × 20 | 204.32 | 4.894 | 238.47 / 237.46 / 283.87 / 311.21 / 316.80 |
| v50r2 / `49730051-13ad-4130-8334-523c3a5cbc31` | 10:38:55 → 10:39:05 | 50 × 20 | 188.26 | 5.312 | 258.95 / 254.96 / 322.84 / 343.69 / 359.07 |
| v50r3 / `0151f03a-1076-4ea7-9f23-65d7a11ed10e` | 10:39:12 → 10:39:18 | 50 × 20 | 207.85 | 4.811 | 234.27 / 231.77 / 290.95 / 323.52 / 326.01 |
| v100r1 / `d34ca21a-73a2-4925-a4fd-5ff9465b0fdf` | 10:39:26 → 10:39:35 | 100 × 10 | 205.04 | 4.877 | 454.33 / 471.84 / 594.88 / 600.69 / 602.33 |
| v100r2 / `be20f179-351f-4d3c-9cc8-6350a639cd57` | 10:39:42 → 10:39:49 | 100 × 10 | 214.14 | 4.670 | 432.34 / 442.01 / 519.87 / 532.22 / 606.06 |
| v100r3 / `a684b451-305d-44d9-94e8-feb3a467bba1` | 10:39:57 → 10:40:05 | 100 × 10 | 187.53 | 5.332 | 500.42 / 509.04 / 629.96 / 680.58 / 688.82 |

每档 RPS 中位数分别为 **195.35 / 204.32 / 205.04**，P95 中位数分别为 **63.43 / 290.95 / 594.88 ms**。各档仅三轮且顺序执行，不能将其当作稳定最大吞吐。每轮审计：

| 轮次 | 初始 / 剩余 / 确认 | 取消 / 重复用户组 / 未知 | HTTP 成功 | 守恒/范围 |
|---|---:|---:|---:|---|
| v10r1 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v10r2 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v10r3 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v50r1 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v50r2 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v50r3 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v100r1 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v100r2 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |
| v100r3 | 1200 / 200 / 1000 | 0 / 0 / 0 | 1000 | PASS / PASS |

预热使用独立 run `a1807deb-cb05-4892-b691-72cc962aa941`，10 VU × 100，1,000 成功，库存 1,200→200、订单 1,000，审计通过。预热后观察到连接池可用且空闲连接为 10；未证明 JVM 达到长期稳态。Phase 2.2 的 114.86/163.82/192.88 RPS 和 P95 104.47/382.11/561.87 ms 来自不同预热及轮次数，不应当作受控前后优化对比。

## Hikari 与 MySQL 观测

| 轮次 | Hikari 活跃峰值/上限 | 等待峰值 | 获取次数 / 均值 ms | 行锁等待次数增量 / 累计 ms | 等待快照数 / SQL 采样数 | 活跃事务/等待事务峰值 |
|---|---:|---:|---:|---:|---:|---:|
| v10r1 | 10/10 | 0 | 1000 / 0.01 | 999 / 41737 | 10 / 16 | 10 / 8 |
| v10r2 | 10/10 | 0 | 1000 / 0.01 | 999 / 41033 | 10 / 21 | 10 / 8 |
| v10r3 | 10/10 | 0 | 1000 / 0.01 | 999 / 38963 | 10 / 21 | 10 / 9 |
| v50r1 | 10/10 | 40 | 1000 / 187.93 | 999 / 40936 | 9 / 15 | 10 / 9 |
| v50r2 | 10/10 | 40 | 1000 / 204.61 | 999 / 44447 | 10 / 22 | 10 / 9 |
| v50r3 | 10/10 | 40 | 1000 / 185.31 | 999 / 40232 | 9 / 16 | 10 / 9 |
| v100r1 | 10/10 | 90 | 1000 / 403.10 | 999 / 40904 | 9 / 21 | 10 / 9 |
| v100r2 | 10/10 | 90 | 1000 / 379.41 | 998 / 38210 | 9 / 16 | 10 / 9 |
| v100r3 | 10/10 | 90 | 1000 / 445.39 | 999 / 44633 | 10 / 18 | 10 / 9 |

`hikaricp.connections.active/idle/pending/max` 是瞬时 gauge；`hikaricp.connections.acquire` 的 COUNT、TOTAL_TIME 为 timer 累计值，获取均值按同轮最后减首个采样的总时间/次数计算；`hikaricp.connections.timeout` 为累计 counter，各轮增量为 0。Hikari max 实测为 10；50/100 VU 期间等待线程采样峰值 40/90，意味着连接获取排队确实存在。Timer 的 MAX 是滚动窗口值，不可当成每轮独立最大值。MySQL 表内行锁等待次数及时间是该隔离实例 `Innodb_row_lock_waits` / `Innodb_row_lock_time` 前后差，时间单位 ms、跨并发等待累加，不是墙钟时长；此窗口稍宽于负载，非每请求归因。

MySQL `performance_schema.data_lock_waits` 动态快照与 `data_locks` JOIN 实际观察到 `pulsepass_perf.inventories` 的 `uq_inventory_ticket`，请求和阻塞锁均为 `X,REC_NOT_GAP`。例如 v100r1 共 9 次快照捕获等待，活跃事务/LOCK WAIT 事务采样峰值 10/9。一个等待事务可对应多条阻塞关系，不能将等待关系条数当事务数；未捕获的间隙不能视为没有等待。`Innodb_deadlocks` 未在本机 `SHOW GLOBAL STATUS` 返回，不能用不存在的计数证明零死锁；HTTP 无 5xx，应用日志未看到 SQL 错误，未观察到死锁或锁超时。

SQL Digest 是 Performance Schema 正规化后的语句累计统计，取每轮采样前后的差，非专门的行锁计时；不清空全局统计。库存 UPDATE 的三档首轮均执行 1,000 次，语句累计时间分别约 **42.051 / 41.249 / 41.212 秒**；这些跨并发语句相加的时间包含等待和执行，不能当墙钟耗时，也不是 COMMIT 耗时。相应 v100r1 COMMIT digest 为 1,000 次、累计约 3.710 秒，INSERT 为 1,000 次、约 0.297 秒。`LOCK_TIME` 未被当作 InnoDB 行锁等待时间。

## JVM 与资源

| 轮次 | HTTP 指标采样数 | 堆使用采样峰值 MiB | GC 次数 / 暂停总 ms | app / MySQL / k6 CPU 采样峰值 % | Docker 各类有效样本数 |
|---|---:|---:|---:|---|---|
| v10r1 | 14 | 46.6 | 6 / 15.0 | 67.40 / 69.84 / 25.33 | 2/1/1 |
| v10r2 | 18 | 57.3 | 5 / 12.0 | 40.49 / 70.94 / 24.43 | 2/2/1 |
| v10r3 | 19 | 56.3 | 4 / 10.0 | 12.14 / 73.09 / 22.06 | 2/2/1 |
| v50r1 | 13 | 58.7 | 5 / 13.0 | 40.76 / 73.28 / 25.40 | 2/1/1 |
| v50r2 | 20 | 70.4 | 4 / 10.0 | 36.95 / 69.75 / 25.75 | 2/2/1 |
| v50r3 | 14 | 73.0 | 3 / 8.0 | 13.11 / 71.42 / 25.07 | 2/1/1 |
| v100r1 | 19 | 68.1 | 4 / 17.0 | 27.19 / 63.17 / 26.79 | 2/2/1 |
| v100r2 | 15 | 82.7 | 3 / 9.0 | 3.99 / 71.29 / 25.57 | 2/1/1 |
| v100r3 | 17 | 91.7 | 3 / 17.0 | 40.58 / 71.87 / 26.68 | 2/1/1 |

HTTP 指标每组目标间隔 0.5 秒加采集耗时；MySQL 每次查询后等待 0.5 秒；Docker stats 三容器顺序采样，每次命令本身约 2 秒，因此样本稀疏且不等间隔。表内 CPU 仅为落在容器运行窗口内的采样峰值，不能代表瞬时峰值或整场平均；Docker 百分比以单核 100% 为口径。每行 GC 是两个可用采样的计数和累计暂停差，非单次最长暂停；heap 是采样峰值。所有轮次连接获取超时增量为 0；没有观察到应用/MySQL 容器 OOM 或重启。k6 CPU 样本不足以排除负载发生器瓶颈，但未提供它已饱和的证据。

## 采样对照

同样 50 VU × 20、1,000 用户、库存 1,200，三轮不启动本轮轮询采样器；Actuator 暴露仍开启。全部成功并审计通过：

| 对照轮 / run_id | RPS | P95 ms |
|---|---:|---:|
| control-1 / `c501179a-34f6-4cff-a57e-07fff8398204` | 209.65 | 275.52 |
| control-2 / `5aa05eb5-3aac-4adf-a654-279c5d79eabe` | 210.96 | 282.28 |
| control-3 / `2ff3a406-c04a-40ab-ab3e-be0cc344284d` | 219.18 | 259.74 |

无采样 RPS 中位数 **210.96**、P95 中位数 **275.52 ms**；有采样对应 **204.32**、**290.95 ms**。顺序执行、各三轮且 Docker/JIT 背景可能变化，因此这是观测关联，不能把差异精确归因于采样开销。采样本身会发 HTTP/SQL 和 Docker 查询，正式轮次结果只能解释为带采样条件。

## 回归、Git 和局限

- **PASS**：在 `backend` 设置本地隔离 TEST_DB 与 BENCH_DB 环境变量后，执行 `./mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'`，退出 0；Tests run 30、Failures 0、Errors 0、Skipped 0（1/7/6/7/7/2）。
- **PASS**：每轮数据库审计确认 1,200 = 200 + 1,000，一人一单、库存范围均成立。预热和所有正式、对照运行数据与脱敏审计保留，未执行清理或删除卷；原始记录存放于 Git 忽略的 `benchmarks/results/phase23/`。执行 `python benchmarks/scripts/diagnostic-account.py drop`，退出 0，删除本轮独立只读账户及临时凭据；执行 `docker compose --env-file .env -f infra/compose.perf.yaml up -d --wait` 退出 0 恢复原配置。随后 Actuator 根目录仅列出 health/info，health 为 UP，访问未暴露的 metrics 得到 HTTP 500；该状态由现有异常处理返回，不将其表述为 404。
- **NOT RUN**：清理本轮数据、200 VU、长稳、逐请求事务阶段计时、Tomcat 实际线程上限、精确负载发生器饱和度及生产性能。MySQL deadlock 状态计数未返回，不能据此断言零死锁；EXPLAIN INSERT 未运行。
- **N/A**：本轮闭环模型无 dropped_iterations 的到达率解释；未执行性能优化或变更池容量。
- **风险**：短轮次、单机、顺序执行、稀疏 Docker 采样和监控开销限制因果判断；SQL Digest 及状态计数为实例级窗口，不能按请求直接归因。`git status --short --branch` 和 `git ls-files --others --exclude-standard` 显示七个新增文件、无已跟踪文件修改；`git diff --check` 退出 0，`git diff --stat` 对未跟踪文件为空，已另检视这些文件。`git check-ignore` 确认原始记录被忽略；敏感模式扫描仅命中脚本随机生成密码的代码，未发现明文凭据，扫描不能证明不存在所有秘密。未 commit、push、merge 或 tag。

## 最终审验结论

**PASS WITH LIMITATIONS**：完成独立预热、三个档位各三轮、同负载无采样对照、实时池与锁观测、SQL 计划及完整回归；观测支持热点竞争与连接排队并存，但不足以量化因果或推断生产能力。
