# Phase 2.2：同步购票 k6 本地基线

## 目的、架构与环境

2026-11-23，在单机闭环短测中观察真实 HTTP → Spring Boot → JDBC → MySQL 事务及数据库一致性；不是生产容量或性能承诺。Git 分支 `perf/phase-2-k6-baseline`，HEAD `bc05fa7`，本轮源码为未提交变更。Windows 11 家庭版 10.0.26200，AMD Ryzen 7 5800H，16 逻辑处理器，约 15.4 GiB 物理内存；Docker Desktop Linux 容器、Java 21.0.13.1、Spring Boot 3.5.7、MySQL 8.4.7、k6 1.3.0。官方 k6 镜像 digest `sha256:3ddc8b1a33a2c3d8edc6e99b6a762ae36cba08788463458f5e6a7703e14eb77d`；Java 镜像 digest `sha256:d77e090ae1f6970c047b443c6f0a6c1358b0426d44432bb5a7753408cd43de0d`。镜像标签可变化，复现实验应核对 digest。

独立 Compose 项目 `pulsepass-phase22-perf`，网络中 k6 访问 `http://app:8080`；应用容器访问 `jdbc:mysql://mysql:3306/pulsepass_perf`，容器端口仅映射到本机回环 8081 和 3310。Flyway 在该空库应用 V1/V2；日志确认连接目标为 `pulsepass_perf`。宿主数据工具仅接受本机 `pulsepass_perf` URL，并校验数据库名及 MySQL 版本。开发、测试、并发实验库及历史卷不参与负载。

## 数据与执行

每轮创建 UUID 活动名、ON_SALE 活动和票种、库存与真实用户，销售窗口覆盖测试。`PerfData` 使用生成键，不假定 ID 连续；将用户 ID 列表和 run 归属写入 Git 忽略的 `benchmarks/results/<name>`。除重复场景使用同一用户外，按 `(VU, iteration)` 映射独立用户。充足库存按最大请求数加 20% 配置；测试无取消或补货。每轮均先准备、再运行、再审计，结果和数据保留以复核。`cleanup` 子命令要求审计文件且按清单中的本轮活动、票种和用户删除；不可将他人清单用于清理。

`benchmarks/scripts/run.ps1` 编译 `PerfData.java`，调用固定版本官方 k6 容器、保存 JSON 摘要、校验请求分类总数并运行审计。运行前设置 `PERF_DB_URL`、`PERF_DB_USERNAME`、`PERF_DB_PASSWORD`、`MYSQL_CONNECTOR_JAR`，另需 Java 21。具体命令及结果见[审验文档](reviews/phase-2.2-review.md)。固定 VU 数、每 VU 固定迭代次数，最大时长 3 分钟；每个请求超时 30 秒。先 Smoke，再逐级 10/50/100；未执行 200 VU。

201 必须含匹配的用户、票种、活动、有效订单 ID、CONFIRMED、时间及价格字段。409 只有 `error` 精确为 `Sold out` 或 `Active order already exists` 才分别计售罄或重复；其他 4xx、5xx、网络错误、超时和意外响应各自分类。逐请求 checks 检查预期业务结果及 JSON；整场 thresholds 要求异常率 0、checks 100%。重复购买和少库存场景的预期拒绝不计入其他场景的成功率。k6 成功退出不能代替数据库审计。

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

## 局限与下一步

本次每档仅一轮、最长约 6.1 秒；共用主机的 Docker 调度、JIT、连接池和本地磁盘会影响结果。未采集负载期间 CPU、内存或连接池时序；测试结束后空闲快照仅为应用 0.21% CPU / 399.2 MiB、MySQL 0.69% / 473 MiB，不表示峰值。应用默认 Hikari 连接池设置未改；没有证明它或库存行锁是瓶颈。建议下一阶段在重复试验和预热后，结合连接池等待、MySQL 锁等待、CPU 与延迟时间序列定位瓶颈；先保持正确性。未执行长稳、200 VU、到达率模型或生产部署。
