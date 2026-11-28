# 最终架构与交付边界

正式业务路径为 Vue → Spring Security / Spring Boot → MySQL：订单创建、库存条件扣减和幂等请求记录在受控事务中协调，取消修改状态并返还库存。Session、CSRF 和服务端用户所有权检查保持为授权依据。应用不包含支付。

管理员页面调用受保护的只读工具 API；Agent 页面经 Admin API 进入 `AgentOrchestrator`，使用固定工具注册表、参数验证、有限模型及工具次数、串行执行和服务端授权复核。工具观测经过安全投影，并按当前 run 的 Evidence ID 校验有限字段与比较运算。摘要和假设不因个别 finding 通过而变为已验证。浏览器等待超时不等同后端停止；Token 用量可能缺失，预算为软预算而非严格计费上限。

LOCAL_DEMO 使用独立本地 HTTP Stub 和隔离测试数据库。管理员 API 默认关闭，`EXTERNAL_APPROVED` 本轮拒绝；本机模型进程必须受控。此前经单独授权的 DeepSeek 文本 smoke、单轮 Function Calling、双工具批量闭环是历史单样本实验，不是当前外部业务数据传输许可。

Redis Lua 与 Shadow 一致性/恢复、RabbitMQ Outbox、k6 和 MySQL 并发实验保留在隔离研究路径；没有接入正式交易。保留 [Phase 3.3-R 原 FAIL](reviews/phase-3.3-r-review.md) 和 [Phase 5.2-R2 INCOMPLETE](reviews/phase-5.2-R2-review.md)。完整真实 A/B/C Benchmark、真实连续条件依赖、多轮结构化输出兼容性和生产外传授权尚未完成；Prometheus Server 实际采集尚未验证。没有生产高可用、全面提示注入审计、任意事实验证或严格 90 秒端到端 SLA 的证据。

部署和隔离演示步骤见 [README](../README.md)，实验结果与证据范围见 [结果审计](35-experimental-results-and-evidence.md)，最终执行记录见 [最终审验](reviews/phase-5.3.4-final-review.md)。
