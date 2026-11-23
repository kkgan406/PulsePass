# Phase 1.2 审验记录

## 1. 基本信息

2026-11-23，Windows 11、PowerShell，Java Temurin 21.0.13.1、Maven Wrapper 3.9.16、Spring Boot 3.5.7、Docker MySQL 8.4.7。分支 `feat/phase-1-activity-api`，HEAD `a01d988`；起点工作区干净，Phase 1.1 已提交。范围为活动与票种 API、库存创建事务及数据库验证，不包含购票、认证或并发抢票。

## 2. 实际变更

- `backend/pom.xml`：增加 Boot 管理的 Validation；`application.yml`：默认绑定 127.0.0.1，禁止小数转整数。
- `activity/ActivityController.java`、`ActivityService.java`、`ActivityRepository.java`、`ActivityDto.java`：活动路由、规则、参数绑定查询与 DTO。
- `ticket/TicketTypeController.java`、`TicketTypeService.java`、`TicketTypeRepository.java`、`InventoryRepository.java`、`TicketDto.java`：票种路由、事务、查询、库存插入和 DTO。
- `common/ApiException.java`、`ApiErrors.java`：明确业务错误与安全错误响应。
- `ActivityTicketApiIT.java`：独立测试库上的 HTTP 层、真实数据库和回滚测试；`PulsePassApplicationTests.java`：无数据库上下文使用 JdbcTemplate 测试替身。
- `docs/07-activity-ticket-api.md`：请求、响应、状态与限制；`README.md`：进度、本地安全与测试；本审验文档。未修改 V1/V2，无超范围业务功能。

Schema 对照：库存列为 `total`、`available`（INT），价格 `DECIMAL(10,2)`，时间 `DATETIME(3)`；没有依赖数据库默认值。Java ID 接收范围限定为正的 signed long，不能覆盖 `BIGINT UNSIGNED` 上半区。活动状态 `DRAFT`、`ON_SALE` 可新增票种，`CLOSED` 返回 409；该阶段没有状态修改接口。

## 3. API 验收矩阵

真实 HTTP 在 127.0.0.1:18082、测试数据库执行；活动请求为 `{"name":"Phase12HttpProbe","startsAt":"2030-02-01T08:00:00.123+08:00","saleStartsAt":"2030-01-01T08:00:00+08:00","saleEndsAt":"2030-01-31T08:00:00+08:00","status":"DRAFT"}`；票种请求为 `{"name":"HttpProbeTicket","price":199.5,"initialStock":10,"status":"ON_SALE"}`。

| 方法 | URL 与请求 | 预期 | 实际 | 结果 / 证据 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/activities`，活动 JSON | 201、活动 | 201，id 113、UTC 时间 | PASS，HTTP 实测、`activityCreateGetAndUtcStorage` |
| GET | `/api/v1/activities/113` | 200、活动 | 200，id 113 | PASS，HTTP 实测、同上 |
| GET | `/api/v1/activities?page=0&pageSize=20` | 200、升序列表 | 200，含 id 113 | PASS，HTTP 实测、`paginationAndBounds` |
| POST | `/api/v1/activities/113/ticket-types`，票种 JSON | 201、票种和库存 | 201，id 107，total=available=10 | PASS，HTTP 实测、`ticketCreateReadListAndDuplicate` |
| GET | `/api/v1/activities/113/ticket-types` | 200、票种列表 | 200，含 id 107 | PASS，HTTP 实测、同上 |
| GET | `/api/v1/ticket-types/107` | 200、票种和库存 | 200，total=available=10 | PASS，HTTP 实测、同上 |

HTTP 返回活动时间 `2030-02-01T00:00:00.123Z`；直接 MySQL 查询 `starts_at` 为 `2030-02-01 00:00:00.123`，验证 +08:00 转 UTC 的序列化与存储。

## 4. 事务验证

成功创建后数据库查询确认库存 total 和 available 均为 10。`inventoryFailureRollsBackActualTicketInsert` 在无外层测试事务时，使用测试替身在实际库存插入点先确认新票种已经存在，再对真实 MySQL 执行 `INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,2)`，触发数据库 CHECK；接口返回 500，服务事务回滚。随后实际查询：失败票种 0、孤立票种 0，原票种 1 且原库存 total=available=10；finally 只删除该测试创建的数据。替身只注入真实约束失败，并非模拟数据库回滚。

## 5. 输入与异常验证

`activityValidation` 验证空白名称、结束不晚于开始、非法状态、超毫秒精度均为 400；`paginationAndBounds` 验证 0/101 页大小和负页码为 400。`ticketValidationAndActivityState` 验证负价、超金额、三位小数、负库存、超过 INT 最大值、小数库存、空白名称返回 400；不存在活动为 404，关闭活动为 409。重复票种名称由数据库唯一索引触发并返回 409，不存在票种/活动查询返回 404。真实 CHECK 失败返回通用 500，无 SQL、密码或堆栈；JSON 格式错误按 400 处理。GET 列表按 ID 排序；pageSize 限制 1–100。

## 6. 构建和测试

实际从 `backend` 执行，先设置 `JAVA_HOME` 为 `.local/jdk21` 内 JDK，PATH 加其 bin；设置 `TEST_DB_URL=jdbc:mysql://127.0.0.1:3308/pulsepass_test`、`TEST_DB_USERNAME=pulsepass`，`TEST_DB_PASSWORD` 从被忽略的 `.env` 读取。命令：

```powershell
.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' compile test '-Dtest=PulsePassApplicationTests,ActivityTicketApiIT,SchemaConstraintsIT'
```

最终执行退出 0：Tests run **14**, Failures **0**, Errors **0**, Skipped **0**；其中 API 集成 6 项、Schema 回归 7 项、上下文 1 项。同一组合此前也通过一次；最终版本包含小数库存校验。单独执行 `.\mvnw.cmd -B -ntp -gs 'F:\apache-maven-3.9.16-bin\apache-maven-3.9.16\conf\settings.xml' test` 退出 0：Tests run 1、Failures 0、Errors 0、Skipped 0。首次编译失败：对 `Long` 错用 `intValueExact()`；修复为 `Math.toIntExact()` 后重新编译并通过。

真实 HTTP 使用同一 Wrapper 的 `spring-boot:run`，`DB_URL` 指向测试库、`SERVER_PORT=18082`；Spring 启动并验证 V1/V2。通过 PowerShell `Invoke-WebRequest` 发送第 3 节六个请求，均得到所列响应。完成后 Ctrl+C 停止服务（进程退出 1 为人工中断）。测试日志出现 Flyway 版本支持警告、Mockito 动态 agent 和测试替身注解弃用警告，不影响本次结果。

## 7. 数据库状态

开发库 `pulsepass` 迁移前 `SHOW TABLES` 为空、账户有该库权限；通过 Spring Boot 自动迁移，日志显示 V1/V2 成功，最终 `SELECT version,success FROM flyway_schema_history ORDER BY installed_rank` 返回 `(1,1),(2,1)`。开发库 activities、ticket_types、inventories 最终均 0 行。测试使用隔离 `pulsepass_test`、端口 3308；集成测试验证连接库名及 MySQL 版本，常规数据事务回滚，失败注入和 HTTP 实测仅清除明确标识的自身记录。最终相关三表均 0 行。未删除、重建历史卷或执行 clean。

## 8. Git 审验

起点执行 `git status`、`git log -5 --oneline`、`git branch -avv`、`git remote -v`、`git diff --check`；工作区干净，remote 无输出。最终以 `git status --short --branch`、`git diff --stat`、`git diff --check` 和 `git ls-files --others --exclude-standard` 检查已跟踪与未跟踪文件；`.env` 被忽略。新增文件及常见凭证模式需与未跟踪清单一起检查，未发现真实密码；模式扫描不构成完整凭证审计。未提交或推送。

## 9. 未验证事项和风险

- 高：无运营认证和权限，创建接口仅限本机；默认绑定可被部署配置更改，部署时不得公开，未来需实现认证和授权。
- 高：订单事务、取消回补、并发抢票、死锁和未知提交结果均未实现或验证；本轮不提供幂等保证。
- 中：活动状态读取与未来状态变更的并发协调未验证，不代表完整锁协议；DB 唯一外键只能保证票种至多一个库存，其他写入路径仍可能遗漏库存。
- 中：现有 Flyway 提示 MySQL 8.4 高于其已测试支持版本；应评估升级并重新验证。Java long ID 与数据库 unsigned 范围不同，已在 API 文档说明。
- NOT RUN：实际并发压力、跨机器访问、认证和生产部署。默认本地绑定来自应用配置，实际 HTTP 使用本机地址。

## 10. 最终结论

**PASS WITH LIMITATIONS**：开发库迁移、六条真实 HTTP 请求、UTC 存取、真实数据库失败回滚及 14 项自动化测试通过；身份认证、业务并发和订单交易仍属未实现或未验证范围，详见风险。
