# 实验成果与证据范围

以下为不同历史阶段的独立实验，环境、数据和协议不同，不能合并为同一性能曲线。路径下 `backend/target` 和 `benchmarks/results` 为本机 Git 忽略证据，可能随环境清理而消失；本轮仅确认所列路径存在，历史报告是持久审验来源。

| 阶段与对象 | 当时环境、实际结果及来源 | 日志可用性及不能推导的结论 |
| --- | --- | --- |
| 2.1 MySQL 并发 | Windows、Java 21、隔离 MySQL 8.4.7：旧值覆盖 A1 五轮均 2 单争 1 库存；条件更新 B1 五轮均 1 成功、1 售罄。[审验](reviews/phase-2.1-review.md) | 报告逐轮明细可得；不是生产业务吞吐或所有隔离级别证明。 |
| 2.2 k6 | 本机隔离 perf 库，10/50/100 VU 单轮分别 114.86/163.82/192.88 请求每秒；1000 请求档数据库审计通过。[审验](reviews/phase-2.2-review.md) | `benchmarks/results/load10`、`load50`、`load100` 本机存在；短时闭环单轮，不是生产容量或 SLA。 |
| 2.3 瓶颈诊断 | 本机隔离 perf 库，10/50/100 VU 的三轮 RPS 中位数 195.35/204.32/205.04，P95 中位数 63.43/290.95/594.88 ms。[审验](reviews/phase-2.3-review.md) | `benchmarks/results/phase23` 存在；不能把连接获取和行锁累计时间直接相加，也不证明单一因果。 |
| 2.4 Hikari 池 | 同机三档池大小、18 正式轮：50 VU 下池 5/10/20 的 RPS 中位数 176.68/158.89/178.22。[审验](reviews/phase-2.4-review.md) | `benchmarks/results/phase24` 存在；每组仅三轮且波动，不能宣称生产收益。 |
| 3 Redis Shadow | 隔离 Redis 7.4.7 / MySQL；3.3-R 与 3.3 原 FAIL 保留，3.3-S 36 项有限回归。[审验](reviews/phase-3.3-s-review.md) | `backend/target/phase33s-regression.log` 存在；不证明完整自动恢复或正式接入。 |
| 4.1 幂等 | 隔离 MySQL / MockMvc；成功重放 201、不同参数 409、未知结果 503；受控故障验证。[审验](reviews/phase-4.1-review.md) | `backend/target/phase41-final-complete.log` 存在；不等于真实生产网络故障全覆盖。 |
| 4.3 Outbox | 隔离 MySQL + RabbitMQ 3.13.7；受控 confirm 丢失实验出现两条消息、一个副作用。[审验](reviews/phase-4.3-review.md) | `backend/target/phase43-final.log` 存在；test scope 单节点，不代表生产消息高可用。 |
| 4.4 观测 | 本地真实 HTTP 购票/重放/售罄指标；外部 Prometheus Server 抓取 NOT RUN。[审验](reviews/phase-4.4-review.md) | `backend/target/phase44-final.log` 存在；进程 counter 不是订单账本。 |
| 5.0 只读工具 | 本地隔离最终组合 144 项，五工具；Prometheus 抓取仍 NOT RUN。[审验](reviews/phase-5.0-R3-review.md) | 历史报告及对应 target 日志可查；不代表公网 Agent 或自动处置。 |
| 5.1.1-S 真实文本 | 一次授权 DeepSeek 请求，HTTP 200、36/55/91 tokens。[审验](reviews/phase-5.1.1-S-review.md) | `backend/target/phase511s-real-smoke.log` 存在；仅一次合成问题。 |
| 5.1.2-S3 真实单轮 | 两次授权真实请求，1 次工具；SQL 证据 CONFIRMED=1、CANCELLED=0。[审验](reviews/phase-5.1.2-S3-review.md) | `backend/target/phase512s3-real.log` 存在；不证明一般多轮表现。 |
| 5.1.3-RS 真实批量 | 两次真实模型请求、两次工具；A/B 两合成窗口对账通过。[审验](reviews/phase-5.1.3-RS-review.md) | `backend/target/phase513rs-real.log` 存在；真实连续两次决策仍未验证。 |
| 5.1.4 Grounding | 本地 Stub + 真实工具，受控数值对照及验证器测试。[审验](reviews/phase-5.1.4-review.md) | `backend/target/phase514-regression.log` 存在；不等于任意自然语言事实验证。 |
| 5.2 本地评估 | 24 任务目标 24/24；24 次预演任务成功 4/24、精度 16/16、召回 16/30。[审验](reviews/phase-5.2-R-review.md) | [原始本地结果](evaluation/raw-dry-run.jsonl) 在仓库；真实 Benchmark INCOMPLETE，不是模型准确率。 |
| 5.3.2/5.3.3 浏览器 | 隔离购票、取消、再购票与本地 Agent/SQL 对照。[购票审验](reviews/phase-5.3.2-review.md) · [管理端审验](reviews/phase-5.3.3-review.md) | `backend/target/phase533-app.log` 存在；Stub Token 不是外部模型用量。 |

以上日志存在性是本机本轮检查，未重新运行历史付费实验，也不证明日志内容与未来工作区始终一致。
