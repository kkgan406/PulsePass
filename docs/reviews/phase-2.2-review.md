# Phase 2.2 独立审验

## 基本信息与隔离

- **PASS**：2026-11-23，分支 `perf/phase-2-k6-baseline`、HEAD `bc05fa7`；起始工作区干净，Phase 2.1 已提交。无远程配置。
- **PASS**：Windows 11 家庭版 10.0.26200；Ryzen 7 5800H，16 逻辑处理器，约 15.4 GiB RAM。Java 21.0.13.1、Spring Boot 3.5.7、MySQL 8.4.7、k6 v1.3.0（官方 Docker 镜像 digest `sha256:3ddc8b1a33a2c3d8edc6e99b6a762ae36cba08788463458f5e6a7703e14eb77d`）。
- **PASS**：新增 `infra/compose.perf.yaml`、`benchmarks/k6/purchase.js`、`benchmarks/scripts/PerfData.java`、`benchmarks/scripts/run.ps1`、`docs/11-k6-baseline.md`、本审验文档；修改 `.gitignore` 与 README。正式购票和取消算法及 V1/V2 未修改。
- **PASS**：独立项目、网络、卷和 `pulsepass_perf`；宿主 URL 本机 3310，应用在隔离网络连接 `mysql:3306/pulsepass_perf`。Flyway 日志确认目标及 V1/V2；数据工具检查目标数据库名和版本。未操作开发库、测试库或其他卷；未 flyway clean。
- **PASS**：每轮专用 UUID 活动和票种、真实用户、生成键及销售窗口；数据准备命令输出 `verified=1`。充足库存分别 240/200、1200/1000、1200/1000；用户映射以每 VU 迭代序号分配，不把 VU 当成用户。原始结果与清单位于 Git 忽略的 `benchmarks/results/`。

## 实际命令与退出码

- **PASS**：`docker pull grafana/k6:1.3.0`，退出 0；`docker run --rm grafana/k6:1.3.0 version`，退出 0，输出 `k6 v1.3.0+dirty (commit/5870e99ae8-dirty, go1.25.1, linux/amd64)`。`docker pull eclipse-temurin:21-jre` 退出 0。
- **PASS**：在 `backend` 执行 `./mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml -DskipTests package`，退出 0。首次沙箱执行因 Maven 缓存写入拒绝退出 1，允许访问缓存后重跑成功。
- **PASS**：根目录 `docker compose --env-file .env -f infra/compose.perf.yaml up -d --wait`，退出 0；应用日志显示启动完成及 perf 库迁移。Compose 的 app 无 healthcheck，`--wait` 对其只表示运行；后续 Smoke 验证 HTTP 可用。
- **PASS**：手工 Smoke 实际 k6 命令为 `docker run --rm --network pulsepass-phase22-perf_default -v "${PWD}/benchmarks/k6:/scripts:ro" -v "${PWD}/benchmarks/results/smoke:/results" -e DATA_FILE=/results/data.json -e BASE_URL=http://app:8080 -e VUS=2 -e ITERATIONS=1 -e MODE=smoke grafana/k6:1.3.0 run /scripts/purchase.js`，退出 0，审计退出 0。
- **PASS**：运行脚本分别执行以下命令，各自 k6 和审计退出码均为 0。脚本内 Docker 命令与上述 Smoke 相同，仅按参数设置环境和结果目录：

```powershell
./benchmarks/scripts/run.ps1 -Mode load -Vus 10 -Iterations 20 -Stock 240 -Name load10
./benchmarks/scripts/run.ps1 -Mode load -Vus 50 -Iterations 20 -Stock 1200 -Name load50
./benchmarks/scripts/run.ps1 -Mode load -Vus 100 -Iterations 10 -Stock 1200 -Name load100
./benchmarks/scripts/run.ps1 -Mode contention -Vus 100 -Iterations 1 -Stock 10 -Name contention
./benchmarks/scripts/run.ps1 -Mode duplicate -Vus 20 -Iterations 1 -Stock 30 -Name duplicate
./benchmarks/scripts/run.ps1 -Mode smoke -Vus 1 -Iterations 2 -Stock 3 -Name smoke-script
```

环境变量：`PERF_DB_URL=jdbc:mysql://127.0.0.1:3310/pulsepass_perf`、`PERF_DB_USERNAME`、`PERF_DB_PASSWORD`、`MYSQL_CONNECTOR_JAR`（本机 Connector/J 9.4.0 路径）。密码从被忽略的 `.env` 读取。脚本最后一次 Smoke 验证新增的计数总和保护。

- **PASS**：HTTP/业务分类、checks 和 thresholds，以及每轮数据库核对如下。

## 实测指标

闭环 `per-vu-iterations`：每个 VU 请求完成后再开始下一次；测量秒数为 k6 `http_reqs.count / http_reqs.rate`，包括整场场景执行，不是配置的固定时长。HTTP 吞吐为全部请求数除以该时间，成功吞吐只计有效 201。延迟为 k6 `http_req_duration`，单位毫秒，不含连接建立时间；无预热，单轮短测，Smoke 有冷启动效应。VU 不是 RPS。

| 轮次 | VU × 每 VU 迭代 | 请求 | 测量秒数 | HTTP 请求/s | 成功购票/s | 平均 / P50 / P95 / P99 / 最大 (ms) |
|---|---:|---:|---:|---:|---:|---|
| smoke | 2 × 1 | 2 | 0.824 | 2.43 | 2.43 | 820.51 / 820.51 / 820.54 / 820.55 / 820.55 |
| load10 | 10 × 20 | 200 | 1.741 | 114.86 | 114.86 | 83.70 / 80.74 / 104.47 / 157.03 / 172.23 |
| load50 | 50 × 20 | 1000 | 6.104 | 163.82 | 163.82 | 298.17 / 300.96 / 382.11 / 392.14 / 395.36 |
| load100 | 100 × 10 | 1000 | 5.185 | 192.88 | 192.88 | 488.20 / 509.43 / 561.87 / 565.85 / 584.37 |
| contention | 100 × 1 | 100 | 0.247 | 404.84 | 40.48 | 157.25 / 139.27 / 217.05 / 230.49 / 231.57 |
| duplicate | 20 × 1 | 20 | 0.069 | 288.11 | 14.41 | 42.47 / 44.72 / 65.76 / 66.15 / 66.24 |
| smoke-script | 1 × 2 | 2 | 0.024 | 83.15 | 83.15 | 10.71 / 10.71 / 12.43 / 12.58 / 12.62 |

独立成功和售罄延迟：

- contention purchase_success_duration：平均 101.63 ms，P50 101.84 ms，P95 102.58 ms，P99 102.71 ms，最大 102.75 ms。
- contention purchase_sold_out_duration：平均 163.43 ms，P50 198.14 ms，P95 217.35 ms，P99 230.60 ms，最大 231.57 ms。
- duplicate purchase_success_duration：平均 11.88 ms，P50 11.88 ms，P95 11.88 ms，P99 11.88 ms，最大 11.88 ms。

各轮 `http_req_failed=0`，checks 通过率 100%，iterations 均等于请求数；场景允许的 409 被 HTTP 预期状态回调视为非失败，因此该指标不等于业务成功率。所有轮次其他业务拒绝、5xx、网络错误、超时和意外响应均为 0；每轮所有业务分类数之和等于请求数。`dropped_iterations` 对 per-vu-iterations 不适用；没有到达率目标。P95/P99 只是观察值，不是 SLA。

## 数据库审计

每轮在 k6 结束后查询本轮活动：初始库存 = 剩余 + CONFIRMED，`0 <= available <= total`，取消数和重复有效订单组为 0；HTTP 成功数等于确认订单数。超时、网络错误、5xx 或意外响应按未知提交保守处理，若非零则审计不通过并保留数据等待归因。本次未知均为 0。

| 轮次 / run_id | 初始 / total / 剩余 | 确认 / 取消 | 成功 / 售罄 / 重复 | 重复组 | 未知提交 | 守恒/越界 |
|---|---:|---:|---:|---:|---:|---|
| smoke / `1aefeec4-851e-4f62-8ae4-44ab885126de` | 3 / 3 / 1 | 2 / 0 | 2 / 0 / 0 | 0 | 0 | PASS / PASS |
| load10 / `a9a7cfe5-008e-46fb-af27-abfe66efd521` | 240 / 240 / 40 | 200 / 0 | 200 / 0 / 0 | 0 | 0 | PASS / PASS |
| load50 / `c0f6c328-6c2a-4d10-b309-9575396a3a64` | 1200 / 1200 / 200 | 1000 / 0 | 1000 / 0 / 0 | 0 | 0 | PASS / PASS |
| load100 / `e4f942a7-11ce-4027-a284-ec6b61dfc944` | 1200 / 1200 / 200 | 1000 / 0 | 1000 / 0 / 0 | 0 | 0 | PASS / PASS |
| contention / `c601de2f-5f3c-4caf-a48b-25a14ad03072` | 10 / 10 / 0 | 10 / 0 | 10 / 90 / 0 | 0 | 0 | PASS / PASS |
| duplicate / `a6d7e99a-d4fc-4d85-93fb-1d40611762ef` | 30 / 30 / 29 | 1 / 0 | 1 / 0 / 19 | 0 | 0 | PASS / PASS |
| smoke-script / `7f50e164-93da-4e13-9aef-bc6d94b69177` | 3 / 3 / 1 | 2 / 0 | 2 / 0 / 0 | 0 | 0 | PASS / PASS |

## 回归、清理和安全

- **PASS**：在 `backend` 设置 `TEST_DB_URL=jdbc:mysql://127.0.0.1:3308/pulsepass_test`、`BENCH_DB_URL=jdbc:mysql://127.0.0.1:3309/pulsepass_bench` 及账户后执行 `./mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'`，退出 0：Tests run 30、Failures 0、Errors 0、Skipped 0；各类为 1/7/6/7/7/2。完整 Phase 2.1 实验也运行。
- **PASS**：全部性能数据和数据库行保留以供复核，未执行清理或删除卷；每轮审计已先完成。清理代码按 manifest 定位并要求审计文件，但本次清理命令 **NOT RUN**，不能声称实际删除验证。
- **PASS**：原始摘要、清单及日志受 `.gitignore` 排除；配置使用环境变量，不包含真实密码。敏感信息模式扫描只匹配到 Compose 环境变量引用，无明文凭据；扫描无法证明没有任何秘密。
- **PASS**：开始执行 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`；最终 `git status --short --branch` 显示两个已修改文件及六个新增文件；`git diff --check` 退出 0（仅有换行格式提示），`git diff --stat` 不包含未跟踪文件，已另用 `git ls-files --others --exclude-standard` 检查。`git check-ignore` 确认原始摘要与清单被忽略。未 commit、push、merge、tag。
- **NOT RUN**：200 VU、长时间稳定性、到达率模型、故障注入、生产部署、负载期间资源时序和清理命令。测试后空闲快照不能当负载峰值。
- **N/A**：本闭环模型无 `dropped_iterations` 或目标到达率。
- **风险**：短测每档只有一次，无预热；本地资源竞争、数据库连接池和行锁的实际贡献尚未量化，不可外推到生产。未知提交的归因路径未注入验证。Flyway 提示 MySQL 8.4 版本支持警告。

## 最终结论

**PASS WITH LIMITATIONS**：Smoke、三个充足库存档、竞争及重复场景均已运行且数据库审计通过；短时本地结果和上述未测项限制结论范围。
