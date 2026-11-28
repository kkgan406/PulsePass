# PulsePass 智能运营管理端

管理员登录后可通过“运营管理”进入 `/admin/dashboard` 和 `/admin/agent`。路由每次进入时通过 `/api/v1/auth/me` 复核 Session；普通用户会进入权限不足页面。浏览器路由只是辅助，实际授权仍由后端 Session、CSRF、实时账号检查和只读工具执行器负责。

运营概览调用 `/api/v1/admin/agent/tools/execute` 的 `get_system_health`、`get_purchase_metrics`、`get_database_pool_metrics`，手工输入 UTC 时间区间后调用 `get_order_statistics` 和 `get_operational_diagnostics`。每个面板独立接收状态、source、scope、observedAt、限制和数值；不可用数据不补零。购票指标为当前进程累计，连接池是非原子瞬时采样，健康为独立只读连接探测；订单统计是 UTC `[from,to)` 创建窗口中订单的当前状态，不是取消事件发生时间。

智能诊断每次只提交 `{"question":"..."}` 到 `/api/admin/agent/query`，不提交历史、角色、工具、密钥或预算。生成摘要、服务端 VERIFIED finding、未验证假设、人工检查建议、证据和运行元数据分区展示；证据字段仅取固定白名单。模型文本通过 Vue 文本插值显示，不执行 HTML。每次运行独立；请求超时设置为 120 秒，不代表后端任务已取消。`LOCAL_DEMO` 用量来自受控本地模拟器，不是外部模型用量。

管理员数据只保留在当前内存。登出开始、身份变化或鉴权失败时清除；请求通过 generation/epoch 检查，迟到响应不能恢复清除的数据。普通 403 不无条件销毁 Session。未观测到的数据和 null Token 显示为不可用。

启动前端与隔离后端参见 [购票端说明](32-frontend-ticketing-application.md)。可在明确受控的本地演示中单独运行 `node frontend/tools/local-agent-stub.mjs`；其只监听 `127.0.0.1:18081`，不访问数据库或外网，也不自动启动。该模拟器使用固定合成窗口 `2040-01-01T16:00:00Z`–`17:00:00Z`，问题包含 `incorrect` 时故意返回错误数值，仅用于验证真实 Grounding Validator。需单独配置后端现有 LOCAL_DEMO 和隔离只读账户；绝不加载真实模型密钥或放宽外部传输限制。

实际端到端证据和限制见 [独立审验](reviews/phase-5.3.3-review.md)。这不是实时告警系统，不提供自动处置、历史监控曲线或生产外部模型授权。
