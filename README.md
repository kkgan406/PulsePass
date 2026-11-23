# PulsePass

面向活动票务交易与智能运营的实践项目。先保证业务正确，再优化并发，最后接入 Agent。

## 当前范围

Phase 1.0 建立 Java 21、Spring Boot 3.5、JDBC、Actuator、Maven Wrapper 和 MySQL 8.4 Compose 工程底座。尚无业务表、购票、认证、并发优化或 Agent；数据库约束和事务协议仍是设计，尚待验证。审验结果见 [Phase 1.0 审验](docs/reviews/phase-1.0-review.md)。

[业务模型](docs/01-business-model.md) · [数据库设计](docs/04-database-design.md) · [订单约束](docs/05-order-constraints.md) · [事务边界](docs/06-transaction-boundary.md)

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
.\mvnw.cmd '-Dtest=DatabaseConnectionIT' test
.\mvnw.cmd spring-boot:run
```

另开终端访问 `http://localhost:8080/actuator/health`。默认 JDBC URL 为 `jdbc:mysql://127.0.0.1:3307/pulsepass`；自定义端口时设置 `DB_URL`，应用端口冲突时设置 `SERVER_PORT`。停止应用用 Ctrl+C；从项目根目录停止数据库：

```powershell
docker compose --env-file .env -f infra/compose.yaml stop
```

停止不删除数据卷。容器初始化只在空数据卷进行；不要在需要保留数据时删除卷。

## 目录

- `backend/`：单体 Spring Boot 工程与测试。
- `infra/compose.yaml`：本地 MySQL 服务和命名卷。
- `docs/`：业务与数据库设计及阶段审验。
- `.env.example`：本地 Compose 配置模板，不含真实密码。
