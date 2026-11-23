# Phase 1.0 审验记录

## 1. 审验基本信息

- 日期：2026-11-23（Asia/Shanghai）；Windows 11、PowerShell。
- 系统默认 Java/Javac 17.0.11；本次构建使用项目忽略目录内 Temurin JDK 21.0.13.1+2。系统 Maven 3.9.16 默认使用 Java 17；Wrapper 3.9.16 验证时使用 Java 21。
- Docker Engine 29.9.2、Compose v5.6.1；MySQL 8.4.7。
- 分支 `feat/phase-1-bootstrap`，HEAD `d8f65b4`；起点工作区干净，Phase 0.2 文件已在 HEAD。无远程仓库输出。
- 范围：单体应用底座、隔离本地 MySQL、连接与健康验证；不实施业务表或交易。

## 2. 文件变更清单

新增 `.env.example`（占位配置）、`infra/compose.yaml`（MySQL 和卷）、`backend/pom.xml`（依赖与构建）、`backend/mvnw`、`backend/mvnw.cmd`、`backend/.mvn/wrapper/maven-wrapper.properties`（Wrapper）、`backend/src/main/java/com/pulsepass/PulsePassApplication.java`（入口）、`backend/src/main/resources/application.yml`（连接和服务配置）、`backend/src/test/java/com/pulsepass/PulsePassApplicationTests.java`（独立上下文测试）、`backend/src/test/java/com/pulsepass/DatabaseConnectionIT.java`（真实 SQL 测试）、本审验文档。修改 `README.md`（范围和启动）、`.gitignore`（忽略本地 JDK）。未发现范围外修改。忽略的 `.env` 和 `.local/` 是本机运行资料，不作为提交内容。

## 3. 需求验收矩阵

| 需求 | 验证方法与实际命令 | 结果 | 证据 |
| --- | --- | --- | --- |
| 起点 Git 和设计审查 | `git status; git log -5 --oneline; git branch -avv; git remote -v`，阅读 README 和 04–06、Phase 0.2 审验 | PASS | 起点干净、分支和 HEAD 见第 1 节 |
| Java 21、Maven Wrapper | 本地 JDK 的 `java -version; javac -version; .\mvnw.cmd -version` | PASS | 21.0.13.1；Wrapper Maven 3.9.16 |
| Docker 配置和启动 | `docker compose --env-file .env.example -f infra/compose.yaml config --quiet`；以 `.env` 执行 `up -d`、`ps` | PASS | 配置退出 0；新容器 healthy，映射 127.0.0.1:3307 |
| 持久卷和账户 | Compose 配置；`docker exec` 应用账户执行 `SHOW GRANTS` | PASS | 命名卷 `pulsepass-phase1_mysql_data`；仅数据库级授权 |
| 上下文和编译 | Wrapper `compile test` | PASS | 1 项测试通过，第 6 节 |
| 真实数据库 SQL | Wrapper `-Dtest=DatabaseConnectionIT test` | PASS | 1 项测试通过，JdbcTemplate 断言 SELECT 1 |
| 应用与 HTTP 健康 | Wrapper `spring-boot:run`，`curl.exe -i http://127.0.0.1:18080/actuator/health` | PASS | HTTP 200、`{"status":"UP"}`，启动日志与连接池日志 |
| 业务表和交易 | 检查本轮源码及范围 | N/A | 本轮明确不实现；实际数据库约束及并发验证仍为后续任务 |
| Git 和敏感信息 | `git diff --check`、`git status --short`、`git ls-files --others --exclude-standard`、`git check-ignore .env .local/jdk21.zip`；人工检查模板及配置 | PASS | 见第 9 节；模式检查不能证明没有所有秘密 |

## 4. 环境验证

Docker Engine 运行；独立 Compose 项目 `pulsepass-phase1` 的容器运行且健康检查返回 `healthy`。镜像固定 `mysql:8.4.7`，命名卷挂载 `/var/lib/mysql`。`SHOW GRANTS` 返回 `USAGE ON *.*` 和 `ALL PRIVILEGES ON pulsepass.*`，应用用户非 root。系统已有停止的 `pulsepass-mysql-1` 和 `pulsepass_pulsepass_mysql_data`，未修改或删除。新卷持久化配置已检查，跨重建数据保留未实际测试。3307 绑定成功；8080 启动时发现占用，使用 18080。初次端口枚举未捕获 8080，最终以实际绑定结果为准。

## 5. 应用验证

Java 21 编译成功；默认测试不连接数据库，集成测试显式执行并通过。实际容器内应用账户连接、JDBC 查询、独立应用启动与 Actuator HTTP 检查分别完成；HTTP 健康检查触发连接池创建。应用检查后已停止，MySQL 容器保留运行。没有创建业务表。

## 6. 执行证据

| 命令（从项目根目录，除非注明） | 退出码 | 实际结果 |
| --- | --- | --- |
| `java -version; javac -version; mvn -version` | 0 | 系统 Java 17.0.11；Maven 3.9.16 使用 Java 17 |
| 设置本地 `JAVA_HOME` 后 `java -version; javac -version; .\mvnw.cmd -version`（backend） | 0 | Temurin 21.0.13.1；Wrapper Maven 3.9.16 |
| `docker info`（沙箱外） | 0 | Server 29.9.2，Docker Desktop Linux Engine |
| `docker compose --env-file .env.example -f infra/compose.yaml config --quiet` | 0 | 配置有效 |
| `docker compose --env-file .env -f infra/compose.yaml up -d` | 0 | 新网络、卷及容器创建并启动 |
| `docker compose --env-file .env -f infra/compose.yaml ps`、`docker inspect --format '{{.State.Health.Status}}' pulsepass-phase1-mysql-1` | 0 | Up、healthy，127.0.0.1:3307→3306 |
| `docker exec pulsepass-phase1-mysql-1 sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h 127.0.0.1 -u "$MYSQL_USER" pulsepass -e "SELECT VERSION(), CURRENT_USER(), DATABASE(), 1; SHOW GRANTS;"'` | 0 | 8.4.7、pulsepass@%、pulsepass、1，权限见第 4 节 |
| `mvnw.cmd -B -ntp -gs <本机 Maven settings.xml> compile test`（backend，Java 21） | 0 | `release 21`；Tests run: 1, Failures: 0, Errors: 0, Skipped: 0；BUILD SUCCESS |
| 同上改为 `-Dtest=DatabaseConnectionIT test`，设置 DB_USERNAME/DB_PASSWORD | 0 | Hikari 连接成功；Tests run: 1, Failures: 0, Errors: 0, Skipped: 0；BUILD SUCCESS |
| 同上改为 `spring-boot:run`，`SERVER_PORT=18080` | 启动成功；检查后 Ctrl+C，进程退出 1 | Tomcat started on port 18080，随后 Started PulsePassApplication |
| `curl.exe -sS -i http://127.0.0.1:18080/actuator/health` | 0 | HTTP 200；`{"status":"UP"}` |

Maven 使用本机既有镜像 settings 加速首次依赖下载；配置不属于项目。密码只在忽略的本地 `.env` 中，未保存原始敏感日志。

## 7. 故障与修复

- 沙箱内 Docker API 拒绝访问；按权限流程在沙箱外重试，`docker info` 和后续连接验证成功。
- 初次下载 JDK 因 Windows 证书吊销服务离线失败（curl 35）；使用 `--ssl-no-revoke` 重试成功，仍检查证书链。系统配置未修改；本次下载未独立验证发布方校验和。
- 初次 Wrapper 生成时 PowerShell 将未引用的 `-Dmaven=3.9.16` 拆分，出现 `Unknown lifecycle phase .9.16`；引用参数重新生成，Wrapper 版本和构建通过。
- 首次 Wrapper 从 Central 下载速度慢而手动中断；使用本机已有 Maven 镜像 settings 重试，编译和测试通过。
- 默认 8080 已被占用，首次 `spring-boot:run` 退出 1；设置 `SERVER_PORT=18080` 后重启成功并实测 HTTP 200。未终止其他服务。
- 测试中 Mockito 动态加载 agent 发出未来 JDK 行为变更警告，当前测试通过；未来升级时应按 Mockito 文档配置 agent。

## 8. 未完成事项

NOT RUN：业务 DDL、数据库约束与锁协议、并发、性能及事务测试；跨容器重建的持久化验证；下载 JDK 的发布方校验和验证。以上均不计为 PASS。默认系统 Java 仍为 17，后续终端须显式切换到 JDK 21。

## 9. Git 审验

起点干净；最终状态为 `.gitignore`、`README.md` 修改，`.env.example`、`backend/`、`infra/` 和本审验文档未跟踪。`git diff --stat` 只统计已跟踪文件；未跟踪文件单独通过 `git ls-files --others --exclude-standard` 列出并检查。`git diff --check` 退出 0；忽略规则检查确认 `.env`、`.local/jdk21.zip` 被忽略，`.env.example` 可跟踪。人工检查新增配置无真实密码；这不是完整凭证审计。未发现意外变更；无 commit、push、tag 或破坏性清理。

## 10. 最终结论

**PASS WITH LIMITATIONS**：工程、真实 MySQL 账户连接、JDBC SQL、应用启动与 HTTP 健康检查均已通过；默认系统 Java 仍为 17，持久化跨重建、业务约束和并发行为尚未验证，JDK 下载未独立核对校验和。下一阶段应先落实 DDL 及约束测试，再实现事务和并发验证。
