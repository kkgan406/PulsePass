# PulsePass

PulsePass 是一个本地活动票务与智能运营项目：用户通过 Vue 预订、查询和取消订单；管理员查看只读运营观察，并在受控环境下使用带证据校验的 Agent。正式交易路径是 Spring Boot 与 MySQL，同步事务负责库存和订单一致性。

## 功能与架构

- 活动与票种查询、Session 登录、CSRF、个人订单和取消返还库存。
- 条件更新扣减库存、有效订单唯一约束和 `Idempotency-Key`；结果未知时保留原 Key 重试。
- 五个固定只读工具、有限多轮及批量调用、按本次证据校验结构化 finding 的 Agent。
- Vue 购票端及 ADMIN 运营概览；摘要与已验证事实分开展示。

```mermaid
flowchart LR
  U[Vue 购票端] --> API[Spring Boot API]
  API --> DB[(MySQL 同步事务)]
  A[Vue 管理端] --> API
  API --> AG[Agent Runtime]
  AG --> T[固定只读工具]
  T --> DB
  AG --> S[LOCAL_DEMO 本地模型 Stub]
```

Redis Lua / Shadow 与 RabbitMQ Outbox 是隔离研究，**未接入正式交易**。历史上完成过分别授权的 DeepSeek 文本推理、单轮工具调用和批量双证据实验；当前管理员 API 默认关闭，外部业务数据传输没有批准。

## 环境与本地演示

本轮验证环境：Windows、PowerShell 7、Java 21、Maven Wrapper 3.9.16、Spring Boot 3.5.7、MySQL 8.4.7、Node 24、npm 11、Docker Engine 29.9.2 / Compose 5.6.1。前端依赖由 `frontend/package-lock.json` 固定。需要现成的隔离 `pulsepass_test`（127.0.0.1:3308）、已迁移的 schema、独立只读数据库身份、Python `bcrypt` 及已有本地 `.env`、`.local/phase5-readonly.json`。这不是从全新机器全自动创建账号的一键部署；请先按 [只读工具文档](docs/26-readonly-agent-tools.md) 和 [购票端文档](docs/32-frontend-ticketing-application.md) 配置隔离环境。不要使用正式数据库或真实模型密钥；若当前 shell 已有 `PULSEPASS_LLM_API_KEY`，启动脚本会拒绝运行。

在项目根目录的 PowerShell 中：

```powershell
# 根据本机环境设置 Java 21；检查已安装命令及隔离容器
.\scripts\check-environment.ps1
cd frontend
npm ci --offline --no-audit --no-fund
cd ..
# 窗口 [2040-01-01 16:00,17:00) 必须为空；只创建本轮合成数据
.\scripts\demo-fixture.ps1 create
# 如本机 Maven 需要 settings，传入实际路径；示例为本轮使用的路径
.\scripts\start-local-demo.ps1 -MavenSettings 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml'
```

上面的离线安装要求 npm 缓存已有锁文件依赖；缓存不全时需按本机网络策略安装。脚本仅连接固定的 `127.0.0.1:3308/pulsepass_test`，启动本机 18080 后端、5173 前端、18081 Stub，并在忽略目录保存进程清单。合成账号及随机密码位于被 Git 忽略的 `.local/phase534-demo.json`；只在本机安全读取，限制本地文件访问，不要提交或截图。浏览器打开 `http://127.0.0.1:5173/`，按 [演示脚本](docs/portfolio/demo-script.md) 操作。Stub 固定查询一个合成 UTC 窗口；问题包含 `incorrect` 可演示拒绝错误数值。它不代表真实模型能力。

```powershell
.\scripts\stop-local-demo.ps1
.\scripts\demo-fixture.ps1 delete
```

停止脚本只处理清单中创建且进程身份匹配的进程；不删除 Docker 容器或卷。fixture 清理依赖本地清单和所有权检查；中断后若清单缺失，不要盲目清理，请先在隔离库核对归属。端口占用、数据库不健康、窗口已有数据、缺少依赖或凭据时先解决原因；启动日志位于 `.local/phase534-*.log`。应用就绪检查为端口监听检查，不保证外部依赖始终健康。

## 验证与取舍

本轮完整隔离后端回归为 **207 tests、0 failures/errors/skipped**；前端类型检查、17 项测试和构建通过。详细命令、浏览器流程和数据清理见 [最终审验](docs/reviews/phase-5.3.4-final-review.md)。历史 Phase 2.2 的单轮本地 k6 测试在 10/50/100 VU 下记录 114.86/163.82/192.88 请求每秒，仅为当时短时闭环基线，不是生产容量或 SLA；其环境与其他实验不可直接合并。来源及原始日志可用性见 [实验结果](docs/35-experimental-results-and-evidence.md)。

剩余限制包括：真实 A/B/C Benchmark 未完成；真实连续条件决策及真实结构化最终输出未验证；Token 是软预算；90 秒并非严格端到端 SLA；授权复核后仍有撤权竞态；购票未知结果意图不跨刷新持久化。Prometheus Server 外部抓取尚未验证。没有支付、自动运维、长期记忆或公网生产部署。

## 文档

- [最终架构与交付](docs/34-final-architecture-and-delivery.md)
- [实验成果和证据](docs/35-experimental-results-and-evidence.md)
- [购票端](docs/32-frontend-ticketing-application.md) · [智能运营端](docs/33-intelligent-operations-dashboard.md)
- [简历项目描述](docs/portfolio/resume-project.md) · [面试指南](docs/portfolio/interview-guide.md) · [演示脚本](docs/portfolio/demo-script.md)
- [最终独立审验](docs/reviews/phase-5.3.4-final-review.md)

本轮真实浏览器页面已验证，但截图未能持久化；仓库不引用不存在的截图。
