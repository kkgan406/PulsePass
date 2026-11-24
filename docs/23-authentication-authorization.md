# Phase 4.2：本地认证、授权与身份边界

## 范围和设计

Phase 4.1 的购票幂等、事务和所有权检查使用 `TrustedIdentity`，但只在测试中有身份，默认拒绝。此阶段采用 Spring Security 6.5.6 的 `UserDetailsService`、`PasswordEncoder`、标准表单认证和服务端 HTTP Session；不自制密码算法或 token。适用于本机单实例受控演示，不是生产身份系统。默认只监听 127.0.0.1；禁止公网暴露，直至 HTTPS、密钥管理、认证防滥用、部署和安全审查完成。

V5 新建 `user_credentials`，user_id 外键关联原 users，username 唯一，密码只存 Spring `{bcrypt}` 哈希，角色 USER 或 ADMIN，带 enabled 和 auth_version。V1–V4 不改；旧用户不自动获得账号、密码或角色，必须由受控本机操作员单独建立凭据。数据库 CHECK 拒绝非指定格式的密码字段；SQL 权限和正确的 PasswordEncoder 仍是前提。

## 本地账户初始化

没有 HTTP 注册或提升权限接口；管理员只能通过受控本地操作建立。先在隔离库审查/创建已有 users 行并取得 ID，不能改变已有订单所有权。设置本机 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 环境变量；工具只允许 localhost/127.0.0.1 的 MySQL 地址。在 backend 构建并产生运行时 classpath 后，从交互式 PowerShell 执行：

```powershell
.\mvnw.cmd -DskipTests package
.\mvnw.cmd dependency:build-classpath '-Dmdep.outputFile=target/classpath.txt'
$cp = "target/classes;$(Get-Content -Raw target/classpath.txt)"
java -cp $cp com.pulsepass.security.LocalAccountProvisioner <existing-user-id> <username> USER
```

角色可由受控操作员改为 `ADMIN`，用户名只允许字母数字、点、下划线及短横线；工具提示输入并确认至少 12 字符的密码，使用控制台隐藏输入，不提供默认密码，不接受命令行密码。DB 凭据通过环境提供，不写入仓库。此工具要求本机操作系统及数据库访问权限；交互式工具本轮未自动执行，认证测试通过测试 fixture 使用同一标准 PasswordEncoder 插入随机凭据。账户回收、找回密码和安全管理员生命周期尚未实现。密码哈希或其他认证凭据变更的操作必须同时递增 auth_version；角色变化和禁用也应递增版本。

## 登录、Session、CSRF 和 Cookie

1. `GET /api/v1/auth/csrf` 返回 JSON `token` 与 `headerName`；令牌保存在服务端 Session。
2. `POST /api/v1/auth/login` 使用 `application/x-www-form-urlencoded` 的 username/password，并以返回的 headerName 携带 CSRF token；成功 204，错误账号或密码统一 401 和 `Invalid credentials`。这是标准表单处理而非 JSON 登录。
3. 登录时 Spring Security 更换现有 Session ID，认证信息保存在本机内存；重新获取 CSRF token 后发起写请求。空闲超时 30 分钟；未配置持久或分布式 Session，进程崩溃/重启后原 Session 失效（受控崩溃重启已验证）。
4. `POST /api/v1/auth/logout` 需 CSRF，成功 204、失效 Session 并删除 Cookie；退出后的原 Session 不可访问受保护资源。未登录时携带合法 CSRF 的退出由 Spring logout 处理。

CSRF 未全局关闭。匿名缺少/无效 CSRF 的写请求返回 401，已认证缺少/无效 token 返回 403；认证前也不能无 token 登录。Cookie 设置 HttpOnly、SameSite=Strict，Secure 默认 false 仅为本机 HTTP 测试，HTTPS 部署必须设置 `SESSION_COOKIE_SECURE=true`、配置 TLS 并重新验证；当前未实测 HTTPS/Secure。无登录限流、账户锁定、MFA 或安全事件中心；无论 Cookie 设置如何均不得公网部署。

## 完整路由权限矩阵

| 路径 | 未认证 | USER | ADMIN |
|---|---|---|---|
| GET `/api/v1/auth/csrf` | 允许 | 允许 | 允许 |
| POST `/api/v1/auth/login` | 可尝试，需 CSRF | 可尝试 | 可尝试 |
| POST `/api/v1/auth/logout` | 需 CSRF，按 Spring logout | 允许，需 CSRF | 允许，需 CSRF |
| GET `/api/v1/activities`、`/api/v1/activities/{id}` | 允许 | 允许 | 允许 |
| GET `/api/v1/activities/{id}/ticket-types`、`/api/v1/ticket-types/{id}` | 允许 | 允许 | 允许 |
| POST `/api/v1/activities`、`/api/v1/activities/{id}/ticket-types` | 401 | 403 | 允许，需 CSRF |
| POST `/api/v1/purchases` | 401 | 允许，需 CSRF、键和匹配身份 | 同 USER，不可冒充他人 |
| GET `/api/v1/orders/{id}` | 401 | 仅本人，其他 403 | 同 USER，不可读取他人 |
| POST `/api/v1/orders/{id}/cancel` | 401 | 仅本人，需 CSRF，其他 403 | 同 USER，不可取消他人 |
| GET `/actuator/health` | 允许 | 允许 | 允许 |
| 其余路径（含 `/actuator/info`） | 401 | 403 | 403 |

没有现成票种更新或独立库存管理 HTTP 路由，不为将来路由预先放行。`TrustedIdentity` 从认证 principal 取 userId，不读取 X-User-Id 或正文；正文 userId 不匹配时购票 409、取消 403。请求指纹和订单继续绑定该服务端身份，原幂等锁顺序及事务未改变。一个 Session 只代表一个账户；管理员无隐式跨用户订单特权。

`AccountFreshnessFilter` 在每次带认证 Session 的请求查询凭据表，检查 enabled、role 和 auth_version；缺失、停用、角色/版本改变时失效旧 Session 并返回 401，数据库不可用时返回 503。它不能撤销已经通过检查、正在执行的请求；密码变更必须在同一数据库事务中递增 auth_version。`SecurityContextHolder` 默认线程局部，仅同步请求内使用；不自动传播到异步任务或线程池，未来异步任务须设计明确的身份委派和授权。

## 测试与部署限制

真实嵌入式 HTTP 端口、实际 Session Cookie、真实密码验证、CSRF、角色、所有权、注销和两进程崩溃重启均在本地 MySQL 测试；MockMvc 安全过滤器单独验证。原业务/幂等测试为了保留原 fixture 而明确关闭过滤器，它们只证明业务回归，不证明认证；真实 HTTP 测试单独覆盖认证后购票及重放。结果与 SQL 审计见 [独立审验](reviews/phase-4.2-review.md)。

本地限制包括无速率限制、MFA、忘记密码、Session 集群、管理员审批、密钥轮换和集中审计；旧用户凭据迁移、生产 HTTPS、认证攻击面、密码策略及容量均未经过生产验证。Flyway 对 MySQL 8.4 输出兼容性警告。下一阶段应先消除这些与实际部署有关的阻断，并重新审查 CSRF、角色修改并发及会话失效策略。
