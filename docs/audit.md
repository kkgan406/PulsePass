# PulsePass 交付审验报告

日期：2026-12-12，Asia/Shanghai。依据根 README、[PRD](prd.md)、[Roadmap](roadmap.md) 和 [TDD 规则](tdd.md)。本报告由同一 AI 辅助执行过程整理，使用独立证据脚本复算；不表示第三方审计或用户已完成人工验收。

当前状态：M6.1—M6.3 完成，P0 基本验收 PASS。最终后端全量671项、前端156项、真实Chromium8项均通过，零失败／错误／跳过（浏览器零意外／重试）。在线模型等未执行项单独列出，未被此结论覆盖。

## 版本与实现范围

M1 初始目录没有 Git 仓库，起始 commit 为 NOT AVAILABLE，原始原因保留于实施日志。M6 开始的 HEAD 为 c8698354c24881e5d7edf476f8a408b318da1ae1。交付收口再次核对 HEAD，仍为 c8698354c24881e5d7edf476f8a408b318da1ae1；M5／M6 文件尚未提交，最终状态是该 HEAD 加当前工作区。没有自动提交用户改动，不能只检出该 commit 就声称得到本次完整交付。最终工作区状态和文件哈希另存于 .local/evidence/m6.2/final-state.json。

P0 实现包含认证／持久化会话／CSRF、活动票种与状态管理、库存订单与取消、持久化幂等及恢复、管理员真实指标和聚合、五类只读工具、真实模型协议适配器、明确 MOCK、多轮预算与可信证据，以及对应操作界面。MySQL 是交易权威来源，活动行锁是热点串行入口。没有引入 P1/P2 扩展。

运行方式为 Java 可执行 JAR、Vite 同源开发代理及 Docker MySQL。README 推荐 Compose，但允许合理调整；当前没有提供或验证整套 Compose／生产部署。架构、API、数据模型、操作入口分别见 [架构](architecture.md)、[接口](api.md)、[运行说明](running.md)。

## 环境与实际命令

| 项目 | 本次环境 |
| --- | --- |
| 操作系统 | Windows 11 amd64 |
| Java／后端 | Temurin 21.0.13.1+2，Spring Boot 3.5.7 |
| 构建／版本 | Maven 3.9.16，Git 2.45.2.windows.1 |
| 前端工具 | Node 24.21.0，npm 11.19.0；依赖由 package-lock.json 固定 |
| 数据库 | MySQL 8.4.7，Testcontainers 或本次专有临时容器 |
| Docker | Engine 29.9.2，16 逻辑处理器，内存视图 8013565952 字节；同机 Docker Desktop |
| 审验驱动 | Python 3.12.4，仅标准库，不是业务服务依赖 |
| 模型 | MOCK；真实 DeepSeek 适配器经过本地 HTTP 供应商夹具，在线供应商 NOT RUN |

M6 在 .local/evidence/m6.1/c2990f74-1cee-4737-b996-d861fb59680b/source 新建源码副本执行，复用主机工具链及依赖缓存。以下命令在项目根运行，副本路径可替换为自己的复现目录；JAVA_HOME 指向自己的 Java 21、Docker 指向自己的当前引擎，不需要本机私有服务。

| 检查 | 实际入口与范围 |
| --- | --- |
| M6.1 | python scripts/verify-clean-startup.py，附加本机 --maven-repository 缓存覆盖；新源码／空库／可执行 JAR／显式初始化／代理／重启／所属资源清理 |
| 后端全量 | mvn -B -ntp -f <副本>/backend/pom.xml verify；实际附加 maven.repo.local 与 agent.acceptance.evidence，未使用 test 筛选 |
| 前端全量 | 副本 frontend 下 npm run test -- --reporter=json --outputFile=<证据目录>/frontend-results.json，另 npm run lint、npm run format:check |
| 类型／构建 | M6.1 副本内 npm ci --prefer-offline --no-audit --fund=false 后 npm run build，包含类型检查 |
| 浏览器 | mvn -B -ntp -f <副本>/backend/pom.xml -Pbrowser-e2e -Dtest=ApplicationSmokeTest -Dbrowser.run-id=m62-final verify；实际附加本机 Maven 缓存并设置 PLAYWRIGHT_BROWSERS_PATH 指向已安装缓存；8项真实Chromium及编排1项PASS，额外冒烟1项单列 |
| M5 性能 | scripts/run-purchase-load.ps1 -Mode FORMAL -Vus 10、50、100，逐档执行；原始命令与缓存覆盖见实施日志 |
| 独立证据检查 | python .local/evidence/m6.2/verify-evidence.py，产品源文件哈希、原始 JAR、前端 JSON、Agent 事实及引用已实际复算 |

原始环境输出位于 .local/evidence/m6.2/environment.log，Docker 环境输出位于 .local/evidence/m5.2/docker-environment.log。第一次前端命令因错误日志路径未启动，记录为 NOT RUN；修正绝对路径后实际运行156项全部通过，原始说明 frontend-command-not-run.txt 保留，不冒充测试失败或业务红灯。

## 需求与验收映射

此表结合历史专项验收和本次最终回归。2026-12-12 19:08:08 +08:00，全量后端671项／72类PASS；19:10:16，浏览器Maven验收PASS，8项Chromium、1项Java编排、额外1项启动冒烟分别记录，后两者不重复累计进671。前端156项／13结果文件及lint／格式PASS，类型检查与构建在M6.1完成且产品源码未变。具体边界断言与历史 Red／Green 命令见 [实施日志](development-log.md) 和 [测试报告](test-report.md)。

| 需求／用例 | 独立规则与集成验证 | 操作链路或补充证据 | 当前结果 |
| --- | --- | --- | --- |
| PP-01；S01 | AuthenticationHttpTest、CsrfHttpTest、SessionPersistenceHttpTest、SessionRestartTest | 浏览器登录／退出／刷新；M6.1 未认证401 | PASS；M6全量及相关操作链路复核 |
| PP-01／09；S02 | RoleAuthorizationHttpTest、ReadOnlyToolHttpTest、AgentAcceptanceHttpTest | A05_AUTHORIZATION，403且模型零调用 | PASS；本轮 Agent 已复现 |
| PP-05；S03 | OrderQueryHttpTest、OrderCancellationHttpTest | 完整票务浏览器另一用户隔离 | PASS；M6全量及相关操作链路复核 |
| PP-02／03；F01 | EventDraftHttpTest、EventPublicationHttpTest、TicketConfigurationHttpTest | 游客活动、草稿不可见、发布冻结 | PASS；M6全量及相关操作链路复核 |
| PP-04；F02 | PurchaseInputTest、PurchaseHttpTest、PurchaseConsistencyTest | 真实购票、服务端金额和库存核验 | PASS；M6全量及相关操作链路复核 |
| PP-02／04；F03 | EventScheduleTest、EventStatusTest、EventPublicationHttpTest、PurchaseHttpTest | 售罄／草稿／关闭／窗口与锁后时间 | PASS；M6全量及相关操作链路复核 |
| PP-05；F04 | OrderRulesTest、OrderCancellationHttpTest、OrderCancellationConsistencyTest | 重复取消、新 Key 重购及历史保留 | PASS；M6全量及相关操作链路复核 |
| PP-06；C01 | PurchaseCompetitionTest | 200用户抢50张，三轮50成交／150拒绝，库存0 | PASS；M3独立三轮及M6单轮回归 |
| PP-06；C02 | PurchaseCompetitionTest | 同用户20不同Key，三轮1成交／19限购，库存49 | PASS；M3独立三轮及M6单轮回归 |
| PP-07；C03 | PurchaseCompetitionTest | 同用户20相同Key，三轮同一订单、库存49及重试收敛 | PASS；M3独立三轮及M6单轮回归 |
| PP-05／06；C04 | CancellationCompetitionTest | 20并发取消，每轮仅归还一次库存 | PASS；M3独立三轮及M6单轮回归 |
| PP-05／06；C05 | CancellationCompetitionTest | 取消与重购竞争，唯一有效持有、旧操作不影响新订单 | PASS；M3独立三轮及M6单轮回归 |
| PP-06；C06 | IdempotencyRecoveryTest、PurchaseConsistencyTest | 库存变更后注入失败、无部分提交、原Key重试 | PASS；M6全量及相关操作链路复核 |
| PP-07；I01 | IdempotencyBindingTest、IdempotencyRecoveryTest | 成功及业务失败后同Key参数冲突409 | PASS；M6全量及相关操作链路复核 |
| PP-07；I02 | IdempotencyRecoveryTest | 真实取消后旧Key返回历史购票结果，不新增订单 | PASS；M6全量及相关操作链路复核 |
| PP-07；I03 | IdempotencyRecoveryTest | 丢弃首次完整响应后原Key重试；并非随机网络故障 | PASS；M6全量及相关操作链路复核 |
| PP-07；I04 | PurchaseProcessRestartTest、PurchaseRestartTest | 独立JVM强制退出及上下文重启后持久化重放 | PASS；M6全量及相关操作链路复核 |
| PP-08 | PurchaseMetricsTest／HttpTest、RuntimeDiagnosticsTest／IntegrationTest、DiagnosticsHttpTest、OrderStatisticsHttpTest／IntegrationTest | 管理员监控、RR一致性快照、不可用非零值、计数与重启口径 | PASS；M6全量及相关操作链路复核 |
| PP-09；A01—A07 | AgentAcceptanceHttpTest 21场景及编排／预算／工具／适配器／证据单元与集成 | 本轮21份安全响应、业务行不变、事实与当前证据独立复算 | PASS；MOCK及本地协议，在线 NOT RUN |
| PP-10 | 前端156单元／组件，13个结果文件 | 真实Chromium8项、真实后端／MySQL，编排末尾检查库存与唯一有效订单 | PASS；前端及最终浏览器分别通过 |
| PP-11 | DatabaseMigrationTest、DemoAccountSeederTest、DemoEventSeedTest、SeedStartupTest | M6.1七条迁移、203账号、1活动、2票种；重复保留与打包重启 | PASS；M6.1启动与M6.2集成回归 |
| PP-12 | 三档实际负载、脚本复算、日志与产物哈希 | [性能报告](performance.md)、[并发报告](concurrency-report.md)、[Agent报告](agent-acceptance.md) | PASS；M5专项与M6交付门禁 |

M3的三轮来自六个不同MySQL容器，不把M6单轮回归描述为新增三轮。C05实际三轮观察到取消先完成，允许的另一合法竞争顺序未被强制触发。每层测试分别承担自己的证明范围，不把单元／组件替身当成真实事务或浏览器链路。

## 证据与产物索引

| 位置（相对仓库根） | 内容 |
| --- | --- |
| .local/evidence/m6.1/c2990f74-1cee-4737-b996-d861fb59680b/ | 十项检查、源码清单、构建／启动／初始化／重启／清理日志、原始冒烟XML、verified-app.jar |
| .local/evidence/m6.2/ | 全量后端日志与backend-reports原始72份XML、前端JSON／静态检查、环境、独立复算脚本及最终results.json；browser／browser-reports保存浏览器JSON／截图及编排XML，process-restart保存独立JVM恢复证据 |
| .local/evidence/m6.2/agent-cases/ | A01—A07共21个场景的模型边界、输入、安全响应、业务不变结果 |
| .local/evidence/m5.2/ | 三档日志、原始run副本、XML、SHA-256、独立复算、summary.csv、results.json |
| .local/evidence/purchase-load/<UUID>/ | 每档原始参数、样本、JVM／池／容器资源与稳定账本 |

原始启动JAR SHA-256 为 214531001476bbcfa29efb07eac39ff4db7b6debd032eb69f637cb30be89aa77，已保存为 verified-app.jar；后续重新 Maven 打包的时间戳可改变JAR哈希，不能用新产物冒充原始产物。当前216个后端／前端产品文件与已验证源码清单哈希一致，文档随后补充不包含在这一相等结论内。证据和构建缓存由 .gitignore 排除，源码交付不携带大文件或合成凭据；本机证据交接需另行按此索引保留。

## 未执行项与解释边界

| 项目 | 状态与原因 |
| --- | --- |
| 真实供应商在线LLM | NOT RUN；未使用真实密钥／额度；本地协议夹具不证明在线模型推理质量，README允许离线基本验收 |
| 新机器／生产／Compose／TLS部署 | NOT RUN；本次仅新源码副本、重新构建、私有空库与开发代理；Secure Cookie配置测试不等于TLS部署 |
| 独立压测机、长期容量、置信区间 | NOT RUN；应用与负载共用JVM，数据库位于同机Docker；每档一次，不能外推生产容量 |
| SQL锁等待／I/O专项剖析 | NOT RUN；观测到池排队及P95增长，不将全部耗时归因于单一资源 |
| 实际Docker停机、硬杀压测归档恢复 | NOT RUN；单元故障替身只证明边界处理，不等同真实依赖中断 |
| 第三方审查／候选人人工核验／录屏 | NOT RUN；本次为AI辅助执行和脚本复核，录屏不是强制交付 |

Flyway在MySQL8.4上提示高于其测试支持范围8.1；本次迁移及校验实际通过，保留原始警告，不声称版本兼容性已穷尽。活动串行锁和池max=10导致热点排队：10／50／100 VUs新订单速率21.17／24.11／25.60每秒，P95为1.42／3.14／5.12秒。无统一RPS验收门槛，不为提速降低一致性。

AI辅助范围包含需求整理、设计、代码／测试／脚本和文档。可解释性仍需由候选人通过人工阅读、复现关键测试和解释事务／幂等／Agent边界完成；没有代替用户声称已做人工核验。本次自动核对包括真实MySQL断言、真实浏览器操作、与实现分离的原始统计／JSON指针／哈希复算；这些证据不能证明所有未知场景没有缺陷。


## 用户追加脚本后的范围说明

本报告M6的文件哈希和全量回归对应当时快照。之后用户追加本地初始化、启停、DeepSeek配置及压测可视化需求，新增scripts工程包装及指南，未修改产品业务／负载实现。该追加的实际命令、12项TDD、两次SMOKE、真实新看板浏览器、账号与持久库启停检查见 [实施日志](development-log.md) L1—L4和 [本地指南](local-quickstart.md)，证据.local/evidence/local-scripts；不把新增文件冒充已经包含在原M6哈希中。在线供应商、原671／156／8完整回归及FORMAL三档本轮NOT RUN，保留原历史结论范围。
