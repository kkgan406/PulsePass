# PulsePass 购票运行指标口径

适用：M4.1—M4.2，PP-08、PP-10、PP-12。管理员监控页已接入 GET /api/admin/diagnostics 的真实运行计数、健康与连接池读数，以及 GET /api/admin/order-statistics 的持久化订单／库存快照。采集器采用 README 允许的等效方案，不依赖 Micrometer／Actuator；既有 Actuator 访问限制保持不变。

## 统计边界

只采集通过身份、USER 角色和 CSRF 校验，且实际匹配购票控制器的 POST 请求。计时从 MVC 参数解析前开始，在请求完成回调结束；因此参数解析拒绝也计入。未认证、越权、安全校验失败、路由未匹配、订单查询及取消不计入购票请求。

| 字段 | 单位／含义 |
| --- | --- |
| startedAt | UTC 时间；本应用上下文的采集器初始化时间 |
| observedAt | UTC 时间；读取本快照的时间 |
| requests | 次；进入上述购票处理边界的累计请求数 |
| newOrders | 次；本采集器观察到的成功完成新购票请求，201；不含重放 |
| replays | 次；200 且 Idempotency-Replayed=true 的历史成功重放 |
| businessRejections | 次；参数、库存、限购、状态、幂等冲突等 4xx，排除处理中 |
| rejectionReasons | 固定类别累计次数，见下表；未出现的类别为零 |
| inProgressResponses | 次；409 REQUEST_IN_PROGRESS，单列统计 |
| systemFailures | 次；5xx、未处理异常或未识别的异常完成结果 |
| inFlight | 次；进入处理但尚未完成，等于 requests 减 latencyCount |
| latencyCount | 次；已完成请求的计时样本数，包含处理中及失败 |
| totalLatencyMillis | 毫秒；所有完成样本耗时之和，使用单调时钟差值 |
| maxLatencyMillis | 毫秒；完成样本的最大耗时；零样本时零值不代表实际测得零延迟 |
| successRate | 0—1 比例或 null；包含新成交及重放的完成成功率 |

成功率分子为 newOrders + replays，分母为 newOrders + replays + businessRejections + systemFailures。排除处理中与在途请求，分母为零时为 null，不显示为 0% 或 100%。均值可由 totalLatencyMillis / latencyCount 计算，无样本时无法计算。当前没有在服务内生成 P95；客户端端到端 P50／P95／P99 留待 M5 实测，不能从最大值或均值推算。

## 有界原因分类

| 类别 | 来源 |
| --- | --- |
| OUT_OF_STOCK | 库存售罄 |
| LIMIT_REACHED | 已持有该票种有效订单 |
| EVENT_NOT_ON_SALE | 活动状态或售票窗口不满足 |
| TICKET_TYPE_NOT_FOUND | 票种不存在 |
| IDEMPOTENCY_CONFLICT | 同 Key 更换参数 |
| INVALID_REQUEST | 非法 JSON／参数、非法购票参数或幂等 Key |
| OTHER | 未列出的业务拒绝；不以任意输入扩展标签 |

业务码来自服务端异常处理器的请求属性，不从客户端提交的标签读取。不以用户 ID、订单 ID、Key、异常消息或请求 ID 建立动态指标类别。

## 时间窗口、恢复与限制

所有运行计数从采集器初始化累计，应用上下文重建或进程重启会清零；不提供任意历史窗口。计时排除前置认证和 CSRF 处理，也不包括客户端网络往返，不能作为压测端到端延迟。内存仅保留累计计数、总耗时、最大值与七类原因，不保留无限增长的请求样本。

MySQL 仍是库存、订单和幂等结果的唯一权威来源。运行指标不是交易审计账本：提交后异常退出可能漏记，完成回调也不能证明客户端收到并保存响应。重启后原 Key 重放增加 replays，不重新增加 newOrders；持久化聚合继续读取原有订单的当前状态与取消历史，不随进程清零。其全量筛选汇总与票种分页共用只读 RR 快照，无匹配才是真实零值，依赖失败不回退为零或部分汇总。健康状态单独报告 UP／DOWN／UNKNOWN；连接池采集失败返回 available=false、计数为 null 和明确原因，不借用购票零计数冒充正常。连接池运行快照不随购票累计窗口统计，其读数是采集时刻的连接数。

## 监控页呈现

监控页把服务端 successRate 转为两位小数百分比，零分母显示无法计算；均值为 totalLatencyMillis / latencyCount，零样本显示尚无样本。平均新订单／秒是 newOrders 除以 observedAt 与 startedAt 之间的正时长，不是压测吞吐；时长无效时不显示伪造零值。所有服务端时间按北京时间显示并保留原 UTC datetime，刷新不改变原始窗口。某一接口失败时清除该部分旧读数，其他成功部分继续显示自己的采集时间；P95 始终明确为待实测。

## 关联日志

购票处理开始时生成应用请求 ID，并返回 X-Request-Id；错误处理复用同一服务端 ID，使正文 requestId、响应头及日志一致。每次重试有不同请求 ID，历史购票正文不变；请求 ID 不作为指标标签。

完成日志仅使用固定键值字段 event=purchase_completed、requestId、outcome、httpStatus。不记录密码、Cookie、CSRF、请求体或幂等 Key。当前日志范围为已进入购票处理的请求，认证拦截及 Agent 执行日志不在本步验收范围。

验证命令与真实执行结果见 [运行说明](running.md)、[测试报告](test-report.md)和[实施日志](development-log.md)。
