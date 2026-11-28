# PulsePass 用户购票端

前端位于 `frontend/`，使用 Vue 3、TypeScript、Vite、Vue Router 和 Pinia；HTTP 请求使用浏览器 `fetch`。默认开发服务器只监听 `127.0.0.1:5173`，`/api` 代理到 `http://127.0.0.1:8080`。若本地端口冲突，可设置 `PULSEPASS_PROXY_TARGET=http://127.0.0.1:18080` 后启动；代理目标只接受回环 HTTP 地址。

```powershell
cd frontend
npm ci
npm run typecheck
npm run test
npm run build
npm run dev
```

后端须预先启动，并连接适当的隔离数据库。服务端需要已有的合法账号、活动、票种及库存；本轮浏览器实验仅在 `127.0.0.1:3308/pulsepass_test` 临时创建了合成账号和活动，实验结束后已删除。应用不会自动创建测试数据，也不包含登录凭据。部署者应通过已有受控数据库管理方式准备测试账号及数据。

本轮合成账号的准备方式是在隔离库插入 `users`、`user_credentials`（角色为 `USER`，密码使用 Spring 支持的 `{bcrypt}` 哈希），并创建 `ON_SALE` 活动、票种和库存；浏览器实验结束后按 `purchase_requests → orders → inventories → ticket_types → activities → user_credentials → users` 的外键顺序仅删除本轮记录。`CurrentUserOrdersIT` 展示了使用项目 `PasswordEncoder` 和隔离数据库创建、验证及清理测试用户的方式。请勿将测试密码或哈希提交到仓库。

Session 保存在后端及 HttpOnly Cookie 中；页面刷新通过 `/api/v1/auth/me` 恢复身份。所有状态修改请求先获取 `/api/v1/auth/csrf` 返回的 token 和 headerName。401 和 403 分别处理；前端状态不作为授权依据。

每个购票意图在内存中生成 UUID。网络错误或 5xx 后保留该用户、票种和 Key，仅允许使用相同参数重试；确定性失败或成功后清除意图，新意图生成新 Key。提交期间禁用重复点击。当前不跨刷新持久化待确认意图：关闭或刷新后请先查询订单并核实结果，再决定是否发起新意图。订单取消只在当前状态为 CONFIRMED 且已成功读取到尚未开始的活动时展示；此预判使用浏览器时钟，最终取消权限和截止时间由后端决定。

完整 API 契约、浏览器实验、环境与局限见 [Phase 5.3.2 审验](reviews/phase-5.3.2-review.md)。本轮不包含支付、注册、Agent 管理界面或真实外部模型调用。
