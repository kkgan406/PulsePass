# 本地演示提纲

仅在隔离测试库、固定回环地址和本地模型模拟器下使用。启动与清理见 [README](../../README.md)；账号和活动 ID 从 Git 忽略的本地 fixture 清单安全读取，不在演示中展示密码。

1. USER 登录，浏览活动和票种，展示库存；购买、查看订单、取消、再购买，说明新业务意图使用新 Key。刷新确认 Session 恢复。
2. USER 访问管理端应被拒绝；切换 ADMIN，展示健康、JVM 购票累计、Hikari 瞬时值和各自来源范围。
3. 选择 UTC `[2040-01-01T16:00,17:00)`，核对 CONFIRMED=1 / CANCELLED=0；说明这是当前订单状态，不是取消事件发生时间。
4. Agent 提问并展示 E01、经过校验的数值和调用/Token；用包含 `incorrect` 的合成问题让 Stub 声明错误数值，观察拒绝数量和 grounding 状态。
5. 登出、停止本轮进程、清理 fixture；说明 Stub 不是 DeepSeek 推理，真实 Benchmark 和生产外传仍未准入。
