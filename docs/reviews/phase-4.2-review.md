# Phase 4.2 独立审验

## 结论：PASS WITH LIMITATIONS

2026-11-24，Asia/Shanghai。本地 Spring Security Session 认证、角色授权及真实 HTTP 闭环有实测证据；旧业务与幂等实验回归通过。HTTPS、生产安全和限流等未完成，禁止公网或生产部署；此结果不表示完整身份平台。Phase 4.1 的 PASS WITH LIMITATIONS 保留其原有范围。

## 环境及 Git

起始分支 `feat/phase-4-authentication-authorization`，HEAD `0c6a28b feat: integrate MySQL purchase request idempotency`，工作区干净，remote 无输出；已执行 `git status`, `git log -5 --oneline`, `git branch -avv`, `git remote -v`, `git diff --check`。结束仍为该分支及 HEAD，变更未暂存、提交或推送。Windows 11、Temurin 21.0.13.1+2、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Spring Security 6.5.6、MySQL 8.4.7、Docker client 29.9.2。依赖解析命令退出 0，见 `backend/target/phase42-dependencies.log`。

测试库为 `127.0.0.1:3308/pulsepass_test`，历史 Phase 4 隔离实验仍使用 `127.0.0.1:3309/pulsepass_bench`，V5 只迁移测试库；没有修改其数据卷或历史性能数据。真实 HTTP 绑定本机随机端口。测试账号的密码为运行时随机生成，仅通过 PasswordEncoder 编码写入隔离库，未写入日志；三个专用用户和其交易数据保留用于审计。测试 ThreadLocal 身份仅在 test 源集，旧业务测试有意不启用过滤器；真实认证测试不用它。

## A01–A22

| ID | 结果 | 实测证据与范围 |
|---|---|---|
| A01 | PASS | 真实 HTTP 正确密码登录 204，建立 Session。 |
| A02 | PASS | 错误密码和不存在账号均 401、同错误正文；获取 CSRF 已创建匿名 Session，失败登录不建立认证 Session 且不能查询订单。 |
| A03 | PASS | 匿名购票 401，带伪造身份头仍拒绝，MockMvc 完整过滤器。 |
| A04 | PASS | 匿名查询订单 401，真实 HTTP 和 MockMvc。 |
| A05 | PASS | 匿名取消 401，MockMvc 完整过滤器。 |
| A06 | PASS | 伪造 X-User-Id 无法替换 Session 身份，正文不匹配 409，库存和订单未变化。 |
| A07 | PASS | USER 创建活动 403；ADMIN 创建同类活动 201。 |
| A08 | PASS | USER 创建票种 403 且票种数不变；ADMIN 创建 201。 |
| A09 | PASS | ADMIN 创建活动 201。 |
| A10 | PASS | 用户查询本人订单 200。 |
| A11 | PASS | 其他 USER 及 ADMIN 查询他人订单均 403。 |
| A12 | PASS | 他人取消 403；库存及有效订单数未变化。 |
| A13 | PASS | 认证用户同键重放相同正文及原订单、一次扣减；登出重登后仍能重放。 |
| A14 | PASS | 两个真实认证用户使用同一键得到各自订单及请求记录。 |
| A15 | PASS | Session 身份与正文 userId 不符返回 409。 |
| A16 | PASS | 有 CSRF 的退出 204；原 Cookie 查询及后续购票均 401。 |
| A17 | PASS | 测试显式使 Tomcat Session 过期，旧 Session 查询 401；未等待完整 30 分钟。 |
| A18 | PASS | 已认证缺失或无效 CSRF 为 403；匿名缺少 CSRF 的登录为 401。 |
| A19 | PASS | 隔离 MySQL 从 V4 应用 V5；独立查询 Phase 4.1 老用户及订单/请求仍在且未自动获凭据。 |
| A20 | PASS | 原 51 项本轮通过；旧业务 MockMvc 测试关闭安全过滤器并使用 test fixture，不能算认证覆盖。 |
| A21 | PASS | 真实子进程崩溃后启动新 JVM，旧内存 Session 返回 401；未覆盖优雅重启/分布式 Session。 |
| A22 | PASS | 数据库停用使旧 Session 401 且无法重新登录；ADMIN 降为 USER 使旧 Session 401，重登后管理请求 403。 |

## HTTP、安全配置和证据

最终日志 `backend/target/phase42-final.log`：真实 Tomcat `127.0.0.1:17318`，登录 204、错误登录 401；登录前后 Session ID 不同，Cookie 含 HttpOnly 和 SameSite=Strict；默认 `/login` 路径匿名返回 401。Session Cookie Secure 在本机 HTTP 默认为 false；实际 HTTPS/Secure NOT RUN。用户 9001324 和 9001325 使用相同幂等键各创建一单；他人查询/取消 403，用户不能创建活动或票种，管理员创建活动和票种均 201。注销后旧 Session 401；禁用/降权使旧 Session 401。账号密码不写入测试日志。

真实进程重启测试端口 25344：子进程 PID 29008 被终止、退出 1；新 PID 6264 启动，旧 Cookie 查询订单返回 401。完整过滤器 MockMvc 测试另记录真实凭据登录 204、匿名无 CSRF 401、USER 管理 403、退出 204。认证成功后没有通过伪造 HTTP 头或客户端 userId 改变身份；密钥输入工具使用控制台隐藏密码，但其交互模式本轮 NOT RUN。

完整路由白名单、权限矩阵、CSRF、Cookie、Session 固定防护和初始化流程见 [设计文档](../23-authentication-authorization.md)。`SecurityContext` 默认线程局部，不自动跨异步线程传播。当前无登录限流/锁定、MFA、找回密码、生产 HTTPS 或分布式 Session。

## MySQL 独立审计

`docker exec pulsepass-phase11-test-mysql-1` 在容器内运行只读 MySQL CLI，命令退出 0，日志 `backend/target/phase42-audit.log`：V5 success=1；用户 9001324 为 USER/disabled/version 2、9001325 为 USER/enabled/version 1、原 ADMIN 9001326 降为 USER/version 2；三者密码字段均为 `{bcrypt}` 前缀、长度 68，日志没有输出哈希或密码。ticket 1323 total=3、available=1、CONFIRMED=2；订单 1316、1317 分属两个用户，两个 SUCCEEDED 请求记录关联的订单用户各自一致，全表成功请求订单缺失或用户不匹配数为 0。独立查询旧用户 9001027：users 1、凭据 0、订单 2、请求 2。约束和 fixture 审计不证明数据库管理员不能篡改数据。

## 命令、回归与边界

在 backend 通过 `.local/jdk21/jdk-21.0.13.1+2` 设置 JAVA_HOME，从忽略的 `.env` 设置测试数据库凭据，执行：

```powershell
.\mvnw.cmd -B -ntp -gs F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml test '-Dtest=AuthenticationHttpIT,AuthenticationMockMvcIT,PurchaseIdempotencyHttpIT,AnonymousOrderAccessIT,PurchaseRecoveryLabIT,PurchaseIdempotencyLabIT,PulsePassApplicationTests,SchemaConstraintsIT,ActivityTicketApiIT,PurchaseIT,CancellationIT,MysqlConcurrencyLabIT'
```

最后代码变更后退出 0，Tests run 56、Failures 0、Errors 0、Skipped 0：新增真实 HTTP 4、MockMvc 1，原 Phase 4.1 51；日志 `backend/target/phase42-final.log`。原先独立认证运行 5 项通过，日志 `phase42-auth-second.log`。V5 首次迁移及匿名/schema 8 项通过，日志 `phase42-initial.log`。Redis/Shadow 测试本轮 NOT RUN；Phase 4.0/4.0-R 九项本轮实际重跑通过。

安全阻断：没有登录限流、账户恢复、密码轮换管理、MFA、生产 TLS/安全 Cookie 实测、分布式会话、集中审计、外部安全评审或真正的多实例部署。auth_version 由操作方在凭据变更时递增；已进入控制器的请求不会被事后撤销。V5 的实际生产数据迁移和故障回滚未演练。不得公开部署。

实际文件变更：修改 `README.md`、`backend/pom.xml`、`backend/src/main/java/com/pulsepass/security/IdentityConfiguration.java`、`backend/src/main/resources/application.yml`、`backend/src/test/java/com/pulsepass/ActivityTicketApiIT.java`、`CancellationIT.java`、`PurchaseIT.java`、`PurchaseIdempotencyHttpIT.java`、`SchemaConstraintsIT.java`、`docs/08-purchase-api.md`、`docs/09-order-cancellation.md`、`docs/22-purchase-idempotency-integration.md`；新增 `backend/src/main/java/com/pulsepass/security/AccountFreshnessFilter.java`、`AccountPrincipal.java`、`CsrfController.java`、`JdbcAccountDetails.java`、`LocalAccountProvisioner.java`、`SecurityConfiguration.java`，迁移 `backend/src/main/resources/db/migration/V5__add_authentication_and_roles.sql`，测试 `backend/src/test/java/com/pulsepass/AuthenticationHttpIT.java`、`AuthenticationMockMvcIT.java`，以及 `docs/23-authentication-authorization.md` 和本审验。`git diff --stat` 不包含未跟踪文件。

审计使用的只读 SQL；只显示哈希前缀和长度：

```sql
SELECT version,success FROM flyway_schema_history WHERE version=5;
SELECT user_id,role,enabled,auth_version,LEFT(password_hash,8),CHAR_LENGTH(password_hash)
 FROM user_credentials WHERE user_id IN (9001324,9001325,9001326) ORDER BY user_id;
SELECT ticket_type_id,total,available,
 (SELECT COUNT(*) FROM orders o WHERE o.ticket_type_id=i.ticket_type_id AND o.status=0x434F4E4649524D4544)
 FROM inventories i WHERE ticket_type_id=1323;
SELECT id,user_id,status,price_snapshot FROM orders WHERE activity_id=1161 ORDER BY id;
SELECT r.user_id,r.request_status,r.order_id,o.user_id FROM purchase_requests r
 LEFT JOIN orders o ON o.id=r.order_id WHERE r.user_id IN (9001324,9001325) ORDER BY r.user_id;
SELECT COUNT(*) FROM purchase_requests r LEFT JOIN orders o ON o.id=r.order_id
 WHERE r.request_status=0x535543434545444544 AND (o.id IS NULL OR o.user_id<>r.user_id);
SELECT COUNT(*) FROM users WHERE id=9001027;
SELECT COUNT(*) FROM user_credentials WHERE user_id=9001027;
SELECT COUNT(*) FROM orders WHERE user_id=9001027;
SELECT COUNT(*) FROM purchase_requests WHERE user_id=9001027;
```
