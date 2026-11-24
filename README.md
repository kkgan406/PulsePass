# PulsePass

面向活动票务交易与智能运营的实践项目。先保证业务正确，再优化并发，最后接入 Agent。

## 当前范围

Phase 1.4 实现活动与票种管理、同步购票、订单查询及取消返还库存；Phase 4.1 增加受控购票请求幂等和 Flyway 迁移。详见 [活动票种 API](docs/07-activity-ticket-api.md)、[购票 API](docs/08-purchase-api.md)、[订单取消](docs/09-order-cancellation.md) 和 [Phase 1.4 审验](docs/reviews/phase-1.4-review.md)。Phase 4.2 增加本地 Session 认证与角色授权；支付、MQ 和 Agent 尚未接入。

**本地认证演示不等于生产身份平台。** 订单接口要求登录并检查所有权，活动和票种创建要求 ADMIN；购票必须提供 `Idempotency-Key`。服务默认绑定 `127.0.0.1`，不要公开到外网；安全限制、初始化及 CSRF 契约详见 [Phase 4.2 认证与授权](docs/23-authentication-authorization.md)。

管理员可读取本机诊断摘要和受保护的 Micrometer/Prometheus 格式指标；进程计数不等同数据库权威订单数，未部署 Prometheus 服务。详见 [Phase 4.4 观测与诊断](docs/25-observability-and-diagnostics.md)。

[业务模型](docs/01-business-model.md) · [数据库设计](docs/04-database-design.md) · [订单约束](docs/05-order-constraints.md) · [事务边界](docs/06-transaction-boundary.md)

本机 Phase 2.2 短时 k6 测试中，10/50/100 VU 的 HTTP 请求吞吐分别约为 114.86/163.82/192.88 次/秒，全部为成功购票且数据库审计通过；结果仅供本机基线参考，详见 [性能基线](docs/11-k6-baseline.md)。

正式演示链路仍为 MySQL 同步购票。Redis Lua 预扣是隔离实验，Redis Shadow 是隔离的同步与恢复研究原型；部分代际隔离和进程恢复已在受控测试中验证，完整自动恢复尚未实现。没有实测证明 Redis Shadow 提升购票吞吐；MQ 和 Agent 尚未接入。详见 [Phase 3 架构决策](docs/19-shadow-architecture-decision.md)。

## 本地启动（PowerShell）

需要 Java 21 和运行中的 Docker Desktop。首次复制环境模板，并在 `.env` 中设置不同的本地密码；已有数据卷的初始化账户不会随 `.env` 修改而自动更新。

```powershell
Copy-Item .env.example .env
notepad .env
docker compose --env-file .env -f infra/compose.yaml up -d
docker compose --env-file .env -f infra/compose.yaml ps
```

等待 MySQL healthy 后，在同一终端设置应用账户和密码（不要提交 `.env`）：

```powershell
$env:DB_USERNAME = 'pulsepass' # 与 .env 的 MYSQL_USER 一致
$env:DB_PASSWORD = Read-Host 'MySQL 应用账户密码'
Set-Location backend
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

另开终端访问 `http://localhost:8080/actuator/health`。默认 JDBC URL 为 `jdbc:mysql://127.0.0.1:3307/pulsepass`；自定义端口时设置 `DB_URL`，应用端口冲突时设置 `SERVER_PORT`。停止应用用 Ctrl+C；从项目根目录停止数据库：

```powershell
docker compose --env-file .env -f infra/compose.yaml stop
```

停止不删除数据卷。容器初始化只在空数据卷进行；不要在需要保留数据时删除卷。

应用启动时 Flyway 自动验证并迁移配置的数据库；已有非 Flyway 管理的业务表时，先检查并解决冲突，切勿直接 baseline 或 clean。V1 使用 `utf8mb4_0900_as_cs`，状态列区分大小写；`DATETIME(3)` 由应用按 UTC 写入。

## 数据库集成测试

先确认 3308 空闲，创建独立测试容器与卷。其默认测试库为 `pulsepass_test`，不使用开发库：

```powershell
docker compose --env-file .env -f infra/compose.test.yaml up -d
docker compose --env-file .env -f infra/compose.test.yaml ps
$env:TEST_DB_URL = 'jdbc:mysql://127.0.0.1:3308/pulsepass_test'
$env:TEST_DB_USERNAME = 'pulsepass' # 与 .env 的 MYSQL_USER 一致
$env:TEST_DB_PASSWORD = Read-Host '测试数据库账户密码'
Set-Location backend
.\mvnw.cmd '-Dtest=SchemaConstraintsIT' test
.\mvnw.cmd '-Dtest=ActivityTicketApiIT' test
.\mvnw.cmd '-Dtest=PurchaseIT' test
.\mvnw.cmd '-Dtest=CancellationIT' test
```

测试显式检查本地测试库名称与 MySQL 版本，执行 Flyway 迁移和校验；测试使用独立 fixture 和事务；Phase 4.1 审计测试有意保留专属样本，其他测试执行各自清理或回滚。数据库 DDL 不依赖事务回滚。停止测试容器可在项目根目录执行 `docker compose --env-file .env -f infra/compose.test.yaml stop`；卷保留。每个票种至多一条库存由唯一约束保证，但至少一条仍需后续业务事务保证。

## 目录

- `backend/`：单体 Spring Boot 工程与测试。
- `infra/compose.yaml`、`infra/compose.test.yaml`：隔离的开发和测试 MySQL 服务与命名卷。
- `docs/`：业务与数据库设计及阶段审验。
- `.env.example`：本地 Compose 配置模板，不含真实密码。
