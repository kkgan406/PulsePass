# 当前工程运行说明

适用阶段：M1—M6 已完成，P0 基本验收通过；最终结果与未验证边界见 [审验报告](audit.md)。已提供认证、票务与管理页面、运行监控、受控 Agent 工作台、并发／恢复验收和三档真实压测；各阶段证据见 Roadmap、测试报告及性能报告。根 README.md 保留原始需求正文。

## 环境

- Java 21：JAVA_HOME 指向自己的 JDK 21，PATH 优先使用其 bin；不要依赖系统默认 Java。
- Maven 3.9.x、Node 22.12 及以上（本次验证 Node 24）、npm。
- MySQL 8.4；集成测试使用 Testcontainers 自动创建独立 mysql:8.4.7 临时容器，须有可访问的 Docker Engine。
- 测试 Docker API 使用 1.44，适用于 Docker Engine 25 及以上；Docker 29 已验证。Docker 上下文未被 Java 客户端自动识别时，将当前上下文的引擎地址设置为 DOCKER_HOST，不要随意改为其他服务地址。

测试容器不复用已有业务库，关闭测试进程后由 Testcontainers 清理。测试会删除自己临时库中的用户夹具，不得改成连接真实业务库执行。

## 后端

在项目根目录运行 mvn -f backend/pom.xml verify，执行格式检查、编译、真实 MySQL 迁移测试、HTTP 启动冒烟和打包；运行特定测试时增加 -Dtest=测试类名。没有找到测试应失败，不能作为通过证据。依赖缓存位置默认由本机 Maven 决定，需要覆盖时使用自己的 maven.repo.local 参数，不将其绝对路径提交到工程。

单独运行后端前，配置 DB_URL、DB_USERNAME、DB_PASSWORD 为自己的隔离开发数据库连接，运行 mvn -f backend/pom.xml spring-boot:run。数据库须已创建且为空或属于本项目，Flyway 启动时执行增量迁移；不自动删除数据。默认 HTTP 端口 8080，可通过 PORT 覆盖。HTTPS 部署设置 SESSION_COOKIE_SECURE=true；本地 HTTP 开发默认不启用 Secure，保持 HttpOnly 与 SameSite=Lax。

格式修正运行 mvn -f backend/pom.xml spotless:apply。构建产物位于 backend/target，测试报告位于 backend/target/surefire-reports，均不纳入源码。

## 显式生成测试账号

先将 DB_URL、DB_USERNAME、DB_PASSWORD 指向自己的隔离开发数据库，并通过进程环境变量 PULSEPASS_SEED_PASSWORD 设置合成账号密码。密码至少 12 个 Unicode 字符、UTF-8 编码不超过 72 字节，不得全为空白。该限制是 BCrypt 初始化方案的实施约定，不是新增注册功能。

完成后端打包后，在项目根目录执行 java -jar backend/target/pulsepass-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=seed --spring.main.web-application-type=none。密码不要作为命令行参数传入，也不要提交到配置文件或日志。该模式完成初始化后结束，不启动 HTTP 服务；正常启动不启用 seed 模式。

| 账号 | 角色 | 数量与规则 |
| --- | --- | --- |
| demo-admin | ADMIN | 一个管理员 |
| demo-user-1、demo-user-2 | USER | 两个基础用户 |
| load-user-00001 至 load-user-00200 | USER | 默认另生成 200 个独立压测用户 |

可通过 PULSEPASS_SEED_LOAD_USERS 调整压测用户数量，范围 0—10000，默认 200；基础三个账号总会被检查。所有本次新增账号使用配置的合成密码，各自生成独立盐值的 BCrypt 摘要，成本因子 10，不存储明文。

重复执行只补充缺失账号，不重设密码、角色、ID 或创建时间；调小数量不删除已有账号，调大只补充缺失部分。更换初始化密码只影响之后新建的账号，不会重设旧账号密码。已有保留账号的角色与预期冲突时失败并回滚本次新增账号，不自动提权或降权。

账号初始化批次在单一事务中执行，无删除或重置操作。请串行运行初始化命令；并发初始化可能触发唯一约束并回滚其中一次执行，可在结束后安全重试。USER 账号可调用购票接口，ADMIN 账号仅执行管理操作。

seed 模式还会在独立事务中初始化一个已发布演示活动和两个票种：普通票 19900 分／50 张、VIP 39900 分／10 张。活动时间相对数据库初始化时刻生成，售票已开始、一天后结束，活动两天后开始。持久化种子标记防止重复创建；活动及两个票种一起完成或回滚。

重复初始化不重新开放已关闭活动、不重置库存或调整原售票时间。活动已过期时应新建活动或使用新的隔离演示数据库，不自动改写历史。若账号初始化成功而活动初始化失败，重试会保留已完成账号并重新尝试活动初始化；普通启动不会执行上述业务数据初始化。

## 活动与票种接口使用

ADMIN 登录并获取新的 CSRF token 后，可按 [接口契约](api.md) 创建草稿、配置票种、发布及关闭活动；浏览器或其他客户端可直接读取公开活动列表和详情。PATCH 只允许草稿，发布后价格、总库存、售票时间及草稿编辑入口冻结。

数据库结构由 V3 活动、V4 票种、V5 初始化标记、V6 幂等绑定及 V7 订单迁移补齐，时间使用 UTC DATETIME(6)，写入连接明确采用 UTC。活动／票种管理及购票页面已在 M2.5 接入真实接口。

## 后端认证与会话

详细字段及调用顺序见 [接口契约](api.md)。先获取 GET /api/auth/csrf，再携带 Cookie 和返回的 CSRF 请求头提交表单到 POST /api/auth/login；成功返回 id、username、role。登录后重新获取 CSRF token，再调用 POST /api/auth/logout。GET /api/auth/me 查询可信当前身份。

SESSION Cookie 对应的服务端状态由 MySQL 保存，空闲超时 30 分钟。登录会更换会话 ID；退出立即删除持久化会话，使旧 Cookie 失效。V2 迁移建立会话及属性表，关闭 Spring Session 自动建表，避免多套初始化机制并存。

本阶段支持独立运行 AuthenticationHttpTest、SessionPersistenceHttpTest、SessionRestartTest、CsrfHttpTest 和 RoleAuthorizationHttpTest。涉及多个测试类时，在 PowerShell 中将整个 -Dtest=类名列表参数放在引号中。角色测试的订单及 Agent 处理器仅存在于测试源码，不是可调用的产品功能。

## 前端

在 frontend 目录首次运行 npm ci 安装锁定依赖；开发使用 npm run dev，地址以 Vite 实际输出为准，默认只监听本机。

先启动后端，再启动前端；浏览器访问前端显示的地址。Vite 将 /api 同源代理到 http://127.0.0.1:8080，后端使用其他地址时通过前端进程环境变量 API_PROXY_TARGET 配置。该变量只用于开发服务器，不把数据库密码或种子密码放入 VITE_ 开头的变量。

| 命令 | 作用 |
| --- | --- |
| npm run test | 运行 Vitest，未发现测试即失败 |
| npm run build | 严格类型检查及生产构建 |
| npm run lint | ESLint 检查，警告也视为失败 |
| npm run format:check | Prettier 格式检查 |
| npm run format | 按统一规则格式化 |

登录页会确认当前会话、展示账号及身份，支持登录和退出；输入错误、权限或安全校验失败有明确反馈。网络异常时先显示结果未知，通过“重新检查”查询身份，不自动重发凭据。不会在浏览器存储中保存账号身份、密码或令牌。

## 真实浏览器端到端验证

前置条件：Java 21、Maven、Node、Docker Engine，frontend 已执行 npm ci；在 frontend 下执行 npx playwright install chromium 安装锁定测试版本对应的浏览器。

在根目录执行 mvn -f backend/pom.xml -Pbrowser-e2e verify，即运行后端完整测试及 LoginBrowserIT 编排的九项 Chromium 测试（五项登录、一项只读监控、一项完整票务链路、一项 Agent 工作台、一项管理员草稿时间及票种配置）。执行环境中需能访问 Docker；当前上下文无法自动识别时按前文设置 DOCKER_HOST。无需手动配置测试库或测试密码，也不需要先启动个人开发服务。

编排器通过 Testcontainers 新建空 MySQL，再启动真实后端、生成随机合成账号密码，并启动前端代理。浏览器使用 http://127.0.0.1:4173；请保持该端口空闲，测试不会复用或停止已有占用服务。后端使用随机端口。正常结束自动关闭本次前后端及测试数据库，其他数据库不受影响。

可选参数：将整个 -Dbrowser.run-id=本次标识 放在引号中，区分证据目录；标识只接受字母、数字、下划线及连字符。仅调试某个浏览器场景时可用整体引用的 -Dbrowser.grep=标题关键字。前端 npm run test:e2e 供编排器环境使用，不应手工指向个人数据库替代隔离测试。

默认执行日志、Playwright JSON 结果和安全截图位于 .local/evidence/m1.5/browser/current/；JUnit 集成报告位于 backend/target/failsafe-reports/。开发验证可用 run-id 分别保留 red、green。追踪、录像及自动失败截图默认关闭，文本证据脱敏测试密码；截图仅在已清空密码的登录后页面生成。只有 ticketing.spec.ts 计为票务浏览器闭环，不能将登录测试或这些结果当成真实模型验证。

## 停止与清理

前后端开发进程使用启动终端的中断操作停止；测试容器由测试框架自动清理，不对已有容器执行批量停止或删除。普通启动无清库动作。依赖和构建输出通过 .gitignore 排除，当前不提供数据库重置命令。

## 购票接口验证

M2.3 提供 POST /api/orders，须 USER 会话、登录后的 CSRF token 及 Idempotency-Key；请求仅含正整数 ticketTypeId。通过公开活动详情取得票种 ID。首次成交 201，原 Key 同票种重试 200，并由 Idempotency-Replayed 响应头区分。完整参数、错误码及历史响应语义见 [接口契约](api.md)。前端已在 M2.5 接入此链路。

定向后端检查可整体引用 -Dtest=PurchaseInputTest,IdempotencyBindingTest,PurchaseHttpTest,PurchaseConsistencyTest,PurchaseRestartTest。全部数据库变更位于 Testcontainers 临时库；测试专属故障通过 Spring Spy 在真实写入后抛异常，不提供正常运行时故障参数或接口。重启测试重建应用上下文并复用数据库及会话，不等同于独立进程崩溃测试。

## 本人订单及取消验证

M2.4 新增 GET /api/orders、GET /api/orders/{orderId}、POST /api/orders/{orderId}/cancel。使用 USER 会话；取消还需当前 CSRF，不需要 Idempotency-Key 或请求体。先购票获得 orderId，再查询、取消、重复取消；应保存同一首次取消时间并只归还一次库存。旧购票 Key 的成功重放仍是历史响应，查询入口显示实时状态。重新购票须使用新的购票意图 Key。

定向检查可整体引用 -Dtest=OrderRulesTest,OrderQueryHttpTest,OrderCancellationHttpTest,OrderCancellationConsistencyTest。取消时间推进、写入故障与并发仅在 Testcontainers 隔离库及测试 Spy 中实施，不提供正常运行故障入口。M2.5 已建立票务页面及浏览器验证。

## 页面操作与恢复

1. 游客在“发现活动”中分页查看活动，点击“查看详情”确认时间、票种、价格和观测库存。
2. 使用 USER 登录，选择可售票种购票；正在提交时不要重复操作。未确认结果使用“重试原购票”，页面会复用同一意图。确认成交后在“我的订单”查看实时状态，取消成功只归还一张库存。
3. 取消后需再次购买时，返回“浏览活动”，明确点击“发起新的购票”后选择票种。旧成交响应不能代表当前订单仍有效。
4. 管理员登录后使用“活动管理”创建草稿、配置票种，发布后表单冻结；关闭禁止新购票，但活动开始前仍可取消旧订单。管理员不能购票。

购票结果未知时保留本页重试或查询本人订单；刷新、退出或切换账号后不会自动重发，先确认订单再决定后续操作。管理员写入结果未知时先刷新管理列表核对资源，避免无依据重复创建。浏览器不保存身份、凭据或购票意图到 localStorage／sessionStorage。页面时间和管理表单均标注北京时间。

本轮 M2.5 在后端业务实现未变更的情况下，使用整体引用 -Dtest=ApplicationSmokeTest 的 Maven browser-e2e verify 验证后端启动及全部六项浏览器用例；这不是重新运行 227 项后端测试。需要完整回归时使用不带该筛选的标准 verify 命令。最新证据见 [测试报告](test-report.md)。

## M3.1 并发检查基础

当前新增设施全部位于 backend/src/test，无普通启动入口或业务接口。使用 Testcontainers 独立 MySQL、真实认证会话及 CSRF；各测试开始前仅清理自己的隔离库。场景工厂每次建立新活动和两个独立票种，使用数据库当前时间生成可售窗口；请求用户名及票种不得跨场景误用。

定向命令为 Maven verify，整体引用 -Dtest=ConcurrentBatchTest,LedgerProbeRulesTest,ConcurrentInfrastructureTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest，沿用前述 Java 21、Maven 与 Docker 配置。测试不会连接个人开发库，不要自行将 Testcontainers 替换成已有业务库。

ConcurrentBatch 先让所有工作线程就绪，再统一放行。整批使用单调时钟共享截止时间（预算须为正且不超过两分钟），失败或超时会取消剩余任务，最多等待两秒收尾；不能停止的任务使批次失败，不能继续按成功场景验收数据库。HTTP 登录和 CSRF 准备位于购票竞争前，竞争批次每个动作仅发送已准备好的业务请求。异常不会被当作普通售罄或限购统计。

LedgerProbe 在独立只读 REPEATABLE READ 事务中读取票种库存、确认／取消订单计数及重复有效持有组，校验库存上下界、库存加确认订单等于总量、每用户票种最多一笔确认订单。取消历史不计为有效占用；空账本、缺少预期票种都不能记为验收通过。该基础检查不代表 C01 的 200 用户或 C02—C04 的 20 请求场景已完成，完整执行顺序仍见 [Roadmap](roadmap.md)。

## C01—C03 购票并发检查

PurchaseCompetitionTest 使用真实认证 HTTP 及隔离 MySQL。C01 生成 200 个不同合成用户并逐个确认身份，待所有参与者取得登录后 CSRF 才统一提交；C02 为同用户 20 个不同 Key，C03 为同用户同 Key 20 请求。每项重新建立活动和两个票种，主票种库存 50，第二票种用于核对库存独立。

单独执行时整体引用 -Dtest=PurchaseCompetitionTest；只执行一个方法可使用完整的方法选择器。联合检查整体引用 -Dtest=PurchaseCompetitionTest,ConcurrentInfrastructureTest,ConcurrentBatchTest,LedgerProbeRulesTest，使用 Maven verify 及前述 Java 21、Docker 配置。准备账号、BCrypt 摘要、登录和 CSRF 的时间不属于纯购票批次延迟；本命令是正确性验收，不代替性能压测。

测试只在全部断言通过后输出场景计数，不输出密码、Cookie、CSRF 或 Key。C03 对处理中响应保留原 Key 重试，历史 JSON 按结构比较，不要求属性顺序或空白逐字节相同。各方法结束后关闭本次准备的 HTTP 客户端；数据库清理仍只在 Testcontainers 中进行，生产启动流程不变。完整三轮 C01—C05 的复现见下文 M3.5。

## C04—C05 取消并发检查

CancellationCompetitionTest 使用同样的隔离 MySQL、真实认证及 CSRF。C04 先购买一张，再对同一订单统一发起 20 次取消，要求相同持久化取消结果且只归还一张库存。C05 同时取消旧订单和使用新 Key 购票，在任何重试前检查持久化竞争结果，再以同一新 Key 确认或完成新成交。

单独检查整体引用 -Dtest=CancellationCompetitionTest；联合检查整体引用 -Dtest=CancellationCompetitionTest,OrderCancellationConsistencyTest,ConcurrentBatchTest,LedgerProbeRulesTest，使用 Maven verify 及前述 Java 21、Docker 配置。可通过完整方法选择器分别执行 c04TwentyCancellationsReturnOnePersistedResultAndRestoreExactlyOneTicket、c05CancellationRacingRepurchaseHasLegalCommittedStateAndSafeConvergence。

C05 允许取消先完成后直接成交，或新购票先被限购拒绝后用原新 Key 重试；不允许系统错误或账实不符作为合法结果。额外重放旧购票 Key、重复取消旧订单，必须保留原历史且不影响新有效订单。每个场景重新创建活动与两个独立票种，仅清理 Testcontainers 私有库；不修改业务锁序、事务预算、迁移或接口。完整三轮验收另在 M3.5 执行。

## C06 与 I01—I04 恢复检查

IdempotencyRecoveryTest 通过正常认证 HTTP 检查真实扣库存后的异常回滚、成功或业务失败后的参数绑定、真实取消后旧 Key 重放，以及丢弃已完成响应后的原 Key 恢复。单独执行可整体引用 -Dtest=IdempotencyRecoveryTest。测试 Spy 仅在测试容器和测试上下文使用，正常应用无故障请求头或故障入口。

PurchaseProcessRestartTest 通过同一隔离 MySQL 上的两个独立 Java 进程检查 I04。它从当前 Maven 编译主类及依赖 JAR 启动正式主类，排除项目 test-classes，无需预先存在的打包 JAR；需 Java 21、Maven 和可用 Docker。首个进程使用测试专属种子凭据，成交确认后强制结束；第二进程使用随机本地端口、不再初始化，复用原 Cookie 重放历史结果。不会连接个人开发库或终止已有服务。

单独检查整体引用 -Dtest=PurchaseProcessRestartTest。联合检查整体引用 -Dtest=IdempotencyRecoveryTest,PurchaseProcessRestartTest,PurchaseConsistencyTest,PurchaseRestartTest,LedgerProbeRulesTest，并执行 Maven verify。子进程配置和数据库凭据经环境传入，不打印凭据；启动有实际 HTTP 就绪轮询和期限，退出有清理边界。输出位于 backend/target/m3.4-process/，阶段归档仅复制脱敏日志与结果元数据。

I03 只模拟客户端丢弃已完成响应，I04 只在确认成交后终止测试拥有的进程；不能据此声称模拟提交期间断网。两者验证库存及订单只提交一次，完整三轮并发验收按下文 M3.5 执行。

## M3.5 统一三轮复现

按上述环境配置，在根目录独立执行三次 mvn -B -ntp -f backend/pom.xml verify，每次整体引用 -Dtest=PurchaseCompetitionTest,CancellationCompetitionTest，等待当前轮结束后再开始下一轮。每轮使用两个全新 MySQL 容器，每个方法重新准备私有活动、票种和账号。保持 Docker 可用，不要将测试数据库地址替换为个人开发库。

每轮保存完整输出到独立目录；成功后、下一轮前从 backend/target/surefire-reports 复制 PurchaseCompetitionTest 和 CancellationCompetitionTest 对应的 com.pulsepass.*.txt 及 TEST-com.pulsepass.*.xml 共四个报告，避免下一轮覆盖。确认每轮五项、零失败／错误／跳过及全部五个场景的持久化断言通过；失败时保留该轮证据，不将后续成功掩盖为首轮通过。

本次三轮日志与报告分别保存在 .local/evidence/m3.5/round-1、round-2、round-3，结构化核对结果为 .local/evidence/m3.5/results.json；每轮 5 PASS，共 15 次执行。六个 MySQL 容器 ID 均不同。详细实测结果及既有 C06／I01—I04 证据见 [并发验收报告](concurrency-report.md)。这是正确性验收，10／50／100 VUs 持续负载与延迟分位数仍待 M5。

## M4.1 购票指标验证

应用启动后自动采集进入实际购票控制器的已授权请求，无须配置新变量。成功和重放响应增加 X-Request-Id；错误正文与响应头复用同一应用 ID。完成日志以 event=purchase_completed 标识，包含 requestId、outcome、httpStatus，可按返回的请求 ID 定位。日志不含密码、Cookie、CSRF、请求体或 Key。

M4.1 完成时指标只供内部查询；M4.2 首个小步现已通过下述管理员诊断入口提供健康、连接池和购票快照。累计窗口、毫秒单位、成功率分母、拒绝原因和重启清零边界见 [指标口径](metrics.md)。P95 尚未采集或实测，不能把平均值及最大值当成 P95。

定向检查执行 Maven verify，整体引用 -Dtest=PurchaseMetricsTest,PurchaseMetricsHttpTest,PurchaseRestartTest；真实 HTTP 和上下文重建使用 Testcontainers 私有 MySQL。不要通过删除个人数据来重置指标；应用上下文重建自动清空运行计数，数据库订单和历史 Key 保留。

M4.1 最终受影响回归执行 Maven verify，整体引用 -Dtest=PurchaseMetricsTest,PurchaseMetricsHttpTest,PurchaseHttpTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,PurchaseRestartTest,PurchaseCompetitionTest,CancellationCompetitionTest,IdempotencyRecoveryTest,LedgerProbeRulesTest。2026-12-12 03:20:31 +08:00 完成 59 项 PASS，0 失败／错误／跳过。证据位于 .local/evidence/m4.1/verify-green.log、reports/ 及 results.json；它不是全量后端或浏览器回归。

## M4.2 运行诊断验证

通过既有登录流程建立 ADMIN 会话后，用同一 Cookie 访问 GET /api/admin/diagnostics；只读 GET 不需要 CSRF。返回真实服务存活状态、数据库连接校验、Hikari 连接池读数和购票累计指标，具体字段见 [接口契约](api.md)。未登录返回 401，USER 返回 403 且不执行探测；没有新建匿名健康或详细 Actuator 入口。

数据库访问失败时 health.database=DOWN，不返回底层连接地址或异常；池不支持、未启动、已关闭或读取失败时 available=false、读数为 null 并有明确原因。各部分的观测时间独立，不保证同一瞬间；200 快照也可以包含 DOWN。由于会话存储在 MySQL 中，数据库故障还可能使认证先失败，不能保证管理员 HTTP 入口始终能返回退化快照。

诊断探测有独立的默认 1500 毫秒等待预算及有界执行器，不通过缩短共享交易连接池超时来实现。共享 Hikari 获取／校验超时保留原有框架默认 30000／5000 毫秒；本步不新增连接池环境变量。采集器最多一个执行线程及一个排队任务，超时取消，队列满时明确为访问链路 DOWN。驱动忽略中断时，底层任务可能继续运行直到驱动返回，但不会持续增加线程；该等待预算不是 HTTP 总耗时承诺。既有事务锁序与幂等规则保持不变。

定向命令为 Maven verify，整体引用 -Dtest=RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,DiagnosticsHttpTest。真实 MySQL 测试会额外建立并关闭自己持有的私有小连接池，验证耗尽、等待及关闭，不关闭应用以外的服务或个人数据库。HTTP 退化快照测试只替换采集边界以验证 null 序列化，不冒称真实数据库停机。订单聚合与监控页验证见后文。

最终完整后端命令为 mvn -B -ntp -f backend/pom.xml verify，不带 -Dtest 或浏览器 profile，使用自己的 Java 21、Maven 缓存及 Docker。2026-12-12 08:03:23 +08:00 本轮 40 组、288 项 PASS，0 失败／错误／跳过，包含独立 JVM 恢复；不是前端或浏览器回归。最终证据在 .local/evidence/m4.2/full-verify.log、reports/、process/、results.json。首轮 285 项中的一次 C01 失败及配置方案撤回记录见 [测试报告](test-report.md)和[实施日志](development-log.md)，不把它改记为通过。

## M4.2 持久化聚合统计验证

使用 ADMIN 会话访问 GET /api/admin/order-statistics，无须 CSRF。可附加 eventId、ticketTypeId、page、size；省略筛选表示所有现存票种，两个 ID 同时存在时取交集。参数各最多一次，分页从 0 开始、每页 1—100，默认 20；不要传空字符串、用户 ID、动态地址或未定义参数。完整字段与错误码见 [API 第 9 节](api.md)。

页面数据尚未接入前，可直接通过管理员会话读取 API：items 为当前页票种，totalElements 为全部匹配票种数，totals 为全部筛选结果的库存及确认／取消订单数量。超页时明细为空但汇总保留；无匹配才是成功的真实零汇总。该数据来自 MySQL 当前一致性快照，不随应用进程清零，与购票请求累计指标口径不同。读取失败返回明确错误，不以零库存代替未知状态。

只验证新增行为时，执行 Maven verify 并整体引用 -Dtest=StatisticsQueryTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest。并发快照用例只暂停私有测试库中的读取，并使用真实 HTTP 完成另一笔购票；异常注入及账实不符夹具不进入普通启动流程，不提供生产修复或清库命令。

本步最终受影响回归整体引用 -Dtest=StatisticsQueryTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,DiagnosticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,OrderQueryHttpTest。2026-12-12 08:22:03 +08:00 完成 9 组、80 项 PASS，0 失败／错误／跳过；不是重新执行上一步全量 288 项。证据位于 .local/evidence/m4.2-statistics/verify-green.log、reports/、results.json。后续页面结果见下节。

## M4.2 监控页与浏览器验证

使用 ADMIN 登录后，在“运行监控”查看服务／数据库状态、连接池、购票累计指标和订单／库存统计。“刷新监控”分别重读两个真实接口，显示各部分北京时间采集时间；失败时移除该部分旧读数，不将失败当成零库存。连接池不可用、无延迟样本、零分母成功率和 P95 未采集均有明确提示。平均新订单／秒是采集窗口内平均值，不是压测吞吐。

活动 ID、票种 ID 可留空；输入后点击“应用筛选”才改变统计范围。当前结果单独显示已应用条件，汇总覆盖全部匹配票种，上一／下一页仅切换明细；“清空筛选”回到全部范围。窄屏可在票种表格区域内横向滚动查看所有列。库存不变量异常保留原读数并提示核查，页面不提供修复或写入入口。

游客和 USER 不挂载监控，直接调用接口仍由后端拒绝。401 请求父页面重查身份，403 清除数据并停止读取；退出或切换账号销毁原组件、取消在途请求，不在浏览器存储中保存监控数据或凭据。若权限被拒绝，通过账号区退出后重新确认身份。

前端常规检查沿用 npm run test、npm run build、npm run lint、npm run format:check。资源繁忙时可用 npm run test -- --maxWorkers=2 跑全部测试；这是限制工作进程数，不跳过用例。M4.2 最终完整前端 105 项 PASS，类型／生产构建、ESLint 和 Prettier 通过；曾出现的并行启动错误与不完整报告另行保存，最终以完整重跑结果为准。

只验证当前浏览器链路时，在根目录使用 Maven browser-e2e verify，整体引用 -Dtest=ApplicationSmokeTest 和 -Dbrowser.run-id=独立标识。M4.2 最终标识 m42-monitor-complete，2026-12-12 09:08:37 +08:00 完成：Surefire 启动冒烟 1 项，Failsafe 编排 1 项，内部 7 项真实 Chromium 全部 PASS，不重复计数；不是重新运行全部后端业务测试。

浏览器验证实际管理员读取、活动筛选、空统计、手工刷新与采集时间，退出到 USER 后接口 403；原票务链路保留全部断言，并在两次购票／取消后核对页面确认 0、取消历史 2、库存 3、新订单成功 2。窄屏包含真实票种行，验证表格内部滚动且页面无横向溢出。证据在 .local/evidence/m4.2-monitoring/，浏览器 JSON／截图在 .local/evidence/m1.5/browser/m42-monitor-complete/。Agent 和 P95／三档压测仍待对应阶段。

## M4.3 模型适配器配置与离线协议验证

模型接口仅在服务端提供，当前没有 Agent chat 产品路由或工作台。默认 PULSEPASS_LLM_MODE 为 MOCK，无须模型凭据，不会在应用启动时访问在线供应商。默认 Mock 明确标记 MOCK，先提出读取综合诊断工具的请求，再给出协议演示说明；实际工具执行与证据仍待 M4.4 编排接线，不能将该说明当作真实诊断结论。

REAL 模式需在启动后端的服务端环境设置 PULSEPASS_LLM_MODE=REAL、PULSEPASS_LLM_API_KEY（真实密钥）和 PULSEPASS_LLM_MODEL（如 deepseek-chat）。不要把密钥写入源码、浏览器或聊天记录。生产供应商地址固定为 https://api.deepseek.com/chat/completions；模型输入不能修改地址、身份或凭据。REAL 配置缺失／非法或模式不是精确 MOCK／REAL 时启动失败，不回退伪装成功。配置成功只证明适配器创建，不表示已在线调用。

真实适配器为非流式 function calling：服务端发送五个工具 Schema，接收模型选出的一个或多个调用，调用结果可关联 tool_call_id 回传到后续轮次。出站对话最多 64 条，请求／响应体各最多 1 MiB；单次等待最多 60 秒并服从调用方较小预算（当前模型阶段默认 30 秒），连接预算 3 秒。读取整个响应体也受等待预算约束；不跟随重定向，不自动重试，供应商异常正文及密钥不进入安全错误消息。应用关闭会取消客户端请求。

离线契约测试使用进程内、仅绑定 127.0.0.1 的 HTTP 供应商夹具和合成凭据，真实发送／接收 HTTP，测试替换地址只限 agent 包内构造器，不提供请求字段或生产配置入口。运行 Maven test／verify，整体引用 -Dtest=DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest，沿用本地 Java 21 与 Maven 缓存参数。单独这些测试不需要 MySQL；包含真实授权与工具服务回归时继续使用 Testcontainers 私有 MySQL。

本轮在线 DeepSeek 验证为 NOT RUN；未读取或使用个人真实模型密钥。完整执行预算、多轮自动调度、可信证据及 Agent 浏览器端到端仍按 M4.4／M4.5 推进。

本轮最终定向回归在 2026-12-12 09:45:52 +08:00 完成，13 组、131 PASS，0 失败／错误／跳过；新增模型协议／模式配置 33 项，既有工具／MySQL／授权／诊断／启动回归 98 项。证据 .local/evidence/m4.3-model/verify-green.log、reports/、results.json；范围与完整选择器见测试报告，不代表重新执行完整后端、前端或浏览器。

## M4.4 内部多轮调度验证

当前 AgentConversation 已在服务端内部支持模型选择工具、真实受控服务读取、按 call ID 回传和后续轮次。入口仍依赖可信管理员身份，不接受请求中的用户 ID、角色、历史或地址；事务中不能启动模型调用。没有新增产品 chat API 或工作台，不能通过任意 URL 直接调用内部服务。

本小步先落实 6 轮和累计 10 次工具执行的固定上限；模型失败、未知工具／非法参数、重复 ID、轮数／调用次数超限均停止并保留已有结果。Draft 的 MODEL_FINISHED 仅表示模型停止请求工具，原始模型文本仍不可信，已排除出 JSON；工具记录尚不提供最终证据 ID，也没有可信答案字段。

定向测试使用 Maven test／verify，整体引用 -Dtest=AgentConversationTest,AgentConversationHttpTest，可追加既有模型／工具／权限／统计回归。HTTP 探针仅位于 src/test：真实管理员 Cookie／CSRF、私有 MySQL、真实统计事务与诊断服务，模型边界使用明确的测试替身，不能冒称在线模型或浏览器验收。正常启动不创建探针，不清理个人数据库。

共享 30 秒整体截止、单工具 3 秒硬等待、隔离线程的授权传播、证据生成与事实／引用校验仍待 M4.4 后续小步。本步不能作为有完整超时保护的生产 Agent 使用；在线模型、A01—A07 与浏览器工作台仍为 NOT RUN。

本步最终定向回归在 2026-12-12 09:57:58 +08:00 完成，10 组、111 PASS，0 失败／错误／跳过；新增 21、已有相关回归 90。证据 .local/evidence/m4.4-conversation/verify-green.log、reports/、results.json。完整选择器与红绿记录见测试报告／实施日志；不表示完整 M4.4、A01—A07 或浏览器端到端已通过。

## M4.4 共享截止与隔离执行配置

本节更新前一小步的“预算尚未实现”边界：内部调度已具备整体、模型与工具等待预算，有界隔离与身份传播。仍未开放产品 Agent chat 路由，证据生成和事实／引用校验仍待后续步骤。

服务端可设置三个整数毫秒环境变量：PULSEPASS_AGENT_TIMEOUT_MS 默认 60000，PULSEPASS_AGENT_MODEL_TIMEOUT_MS 默认 30000，PULSEPASS_AGENT_TOOL_TIMEOUT_MS 默认 3000。每项范围 1—60000，缺省使用默认值，0、负数、溢出／超限或非整数导致启动失败；请求体和模型不能修改预算。单阶段上限可以大于整体预算，实际每次等待始终取阶段上限和本次整体剩余时间较小值；真实模型适配器另有 60 秒保护上限。6 轮及 10 次工具执行上限不变。

编排默认最多占用 4 个隔离执行槽。超时取消并中断任务，工具记录保留规范化参数、FAILED、安全错误码和 null data；之前完成的结果保留，迟到数据不会变为本次成功结果。OVERALL_TIMEOUT、MODEL_TIMEOUT、TOOL_TIMEOUT、INTERRUPTED、EXECUTION_BUSY 区分整体、阶段、中断及容量不足。底层驱动若忽略中断，会继续占用原槽直到返回，满额时拒绝后续任务；这不是底层 I/O 已被强制终止的证明，也不是整个 HTTP 链路的硬截止承诺。

工作线程取得提交时的可信认证身份，执行器再次校验 ADMIN；每个任务有独立安全上下文并在结束时清理，不传播调用线程事务，统计事务在工作线程正常建立和结束。共享 Hikari 获取／校验与交易预算未修改，不通过缩短交易等待实现 Agent 超时。关闭应用会关闭隔离执行器。

本步最终定向回归于 2026-12-12 12:38:30 +08:00 完成：13 组、134 PASS，新增 23、已有回归 111，0 失败／错误／跳过，格式、编译与打包通过。证据 .local/evidence/m4.4-budget/verify-green.log、reports/、results.json；完整选择器见测试报告。超时与不响应中断场景用明确依赖替身，真实会话和 MySQL 回归验证新线程上的授权与只读统计，不冒称停止了个人数据库或进行了在线模型验收。

## M4.4 当前执行证据记录

本节更新前一小步的证据状态：AgentConversation 已将应用证据账本接入工具结果回传，仍无产品 chat 路由、可信答案或工作台。

每个执行生成独立 executionId，每条已采纳工具结果生成 E 加 UUID 十六进制的 evidenceId，和模型 callId 分离。后续模型收到带应用证据 ID 的 tool 消息；内部 Draft.evidence 返回同一批不可变记录，旧 steps.result 也只保留同样的脱敏数据。证据包含工具、规范化参数、成功／失败、安全错误码、实际 observedAt 与 recordedAt。失败没有成功观测，observedAt 与 data 为 null；综合诊断不创造统一观测时间，保留各部分时间。

健康、池、累计计数／延迟／口径、持久化库存订单数字和筛选 ID 经白名单保留；未知字段、活动／票种名称等自由文本不进入模型或证据。原管理员统计 API 不变，Agent 仍能用活动／票种 ID 查询全量汇总与前 20 条预览；账实不符原样显示，不自动修复。必需结构、状态或时间不合法时记录 FAILED／INVALID_TOOL_RESULT，不以默认零值掩盖。

EvidenceLedger.require 只允许当前账本的 executionId 和已登记 evidenceId；伪造／外部执行引用统一拒绝。此项只证明证据索引作用域，尚不证明模型答案中的数值、状态和引用相互匹配。原始模型答案仍排除 JSON，下一小步才实现事实匹配与确定性输出。

定向用例 EvidenceLedgerTest、AgentEvidenceConversationTest 验证生成、作用域、不可变性、失败、采集时间、白名单与调度回传；AgentConversationHttpTest 使用真实会话和 MySQL 验证证据与实际统计一致、执行 ID 一致及读取不改账本。HTTP 探针仍只在 src/test，模型为明确测试替身，不是在线模型或浏览器验收。

本步最终定向回归于 2026-12-12 12:50:17 +08:00 完成：15 组、158 PASS，新增 24、已有回归 134，0 失败／错误／跳过，格式、编译与打包通过。证据 .local/evidence/m4.4-evidence/verify-green.log、reports/、results.json；完整选择器见测试报告。事实匹配及可信答案、产品路由、全量后端、前端／浏览器、在线模型、A01—A07 与性能仍为 NOT RUN。

## M4.4 内部可信答案

AgentChat 内部入口已串接已鉴权的调度与可信答案装配。当前仍没有产品 chat 路由或工作台；测试专用探针不能作为运行入口。

模型最终内容只接受 claims 数组，每项含本次 evidenceId、证据 data 内的受支持字段路径和对应 value。系统指令已声明字段范围与派生值规则；最多 40 项，不允许重复字段、额外文案、重复 JSON 键或尾随 JSON。应用检查当前执行、SUCCESS 证据、字段和值，而非只检查引用存在。伪造／跨执行引用、错误状态或数值、未知字段、失败证据支持成功结论均不能成为可信模型事实。

成功率依据本次新订单、重放、业务拒绝与系统失败计数计算，包含重放、排除处理中与在途；平均服务内延迟依据累计耗时／样本数计算。比例和平均值按 6 位小数 HALF_EVEN 舍入，模型须使用 0—1 比例，应用展示时转为百分数。无分母／无样本、池不可用均保留未知，不显示为实测零；P95 和持续瓶颈因果结论不在可验证字段内。

答案文本由应用标签、校验值、筛选交集、采集时间与当前证据引用生成，保留每个事实的 sourceFields、单位和参数。模型不能在文案中换掉活动／票种范围，也不能把当前页当作全部订单汇总。任何一条模型声明不合法时整批弃用，改由本次成功证据生成确定性事实；模型自由文案不进入输出。默认 Mock 的固定自由文案会走这一安全回退，modelMode 与限制仍明确标记 MOCK。

answerMode 为 VERIFIED_CLAIMS 或 DETERMINISTIC；仅模型正常结束、全部工具成功、非空声明全部校验通过才为 COMPLETE。有可信事实但执行或声明校验不完整为 INCOMPLETE，无可校验事实为 FAILED；部分结果和失败证据仍保留。确定性回退会明确说明未展示未验证模型文案，快照不足以证明持续瓶颈或唯一失败原因。

定向检查 FactVerifierTest、TrustedAnswerAssemblerTest、TrustedAnswerHttpTest。HTTP 测试使用真实 Cookie／CSRF、私有 MySQL 和明确的模型替身，分别验证正确声明与将成交数故意改错后的安全回退；模型工具选择仍经实际统计服务。在线供应商、产品工作台、浏览器和公开 A01—A07 完整验收继续留在 M4.5。

本步最终相关回归于 2026-12-12 13:04:43 +08:00 完成：18 组、190 PASS，新增 32、旧相关回归 158，0 失败／错误／跳过，格式、编译及打包通过。证据 .local/evidence/m4.4-answer/verify-green.log、reports/、results.json。M4.4 内部链路完成；M4.5 产品 chat、工作台、公开 A01—A07 与浏览器，在线模型、完整后端／前端全量及性能本轮仍为 NOT RUN。

## M4.5 产品管理员 chat API

正式入口为 POST /api/admin/agent/chat。先使用 ADMIN 会话登录并获取当前 CSRF token，通过同源 Cookie 和 CSRF 请求头提交 application/json，请求对象只含 question。可询问“系统现在正常吗？”等问题；不传身份、模型、工具、地址、预算或对话历史，不带查询参数。问题非空白且至多 2000 个 UTF-16 单元，UTF-8 JSON 整体不超过 8192 字节。完整字段及错误码见 API 第 10 节与 OpenAPI 0.7.0。

返回 200 仍须检查 body.status，FAILED 不显示成功，INCOMPLETE 保留证据及限制。modelMode=MOCK 和 answerMode=DETERMINISTIC 会明确标记；默认固定 Mock 文案触发安全回退是已说明的行为，不是假装在线模型或完整模型声明验证。每次请求新建执行，不用购票 Key 缓存诊断。成功及控制器错误响应 no-store，X-Request-Id 可与安全日志中的 executionId 关联；日志不包含问题或模型原文。

参数错误 400、体积超限 413、媒体类型不符 415，授权／CSRF 按既有 401／403；未形成结构化执行结果的主机异常为安全 500 或依赖 503。模型失败若仍能返回结构化结果则为 200＋FAILED／INCOMPLETE，不能把网络状态当作业务完成状态。

本步最终相关回归于 2026-12-12 13:16:23 +08:00 完成，19 组、207 PASS，新 17、旧相关 190，格式、编译与打包通过；证据 .local/evidence/m4.5-api/verify-green.log、reports/、results.json。API 与 OpenAPI JSON／内部引用检查通过，未运行完整 Schema 验证器。前端工作台、浏览器、公开 A01—A07 完整验收、在线模型、全量后端／前端与性能本轮 NOT RUN；下一步为前端请求层和工作台。

## M4.5 Agent 前端请求层

M4.5 接口小步当时只提供 src/api/agent.ts 请求层，后续已挂载工作台，见下节。请求层只发送 question 到固定同源 chat API，先取得 CSRF，带 Cookie 与 no-store；总客户端等待 75 秒并支持调用方取消，不自动重试。问题长度／UTF-8 请求体本地校验，不保存问题、token 或结果。

闭合响应校验保留 HTTP 200 中的 FAILED／INCOMPLETE，并核对五类证据、当前执行 ID、规范化参数、事实值／单位／来源字段／采集时间及答案引用。派生成功率和平均延迟复核六位 HALF_EVEN 结果，未知值不补零，不安全整数直接拒绝，不静默舍入后端 BIGINT。错误展示使用本地文案，合法且一致的请求 UUID 才显示，原始服务端异常不呈现。

在 frontend 执行 npm run test -- --maxWorkers=2、npm run build、npm run lint、npm run format:check。2026-12-12 13:27:55 +08:00 完整前端 11 个文件、138 PASS，本轮新 33、原 105；类型／构建／lint／最终格式通过。首次格式告警和路径错误的 NOT RUN 记录见测试报告，不与真实红灯混淆。证据 .local/evidence/m4.5-client/，Vitest 全量 JSON 与 results.json 已核验。

本轮后端／浏览器／在线模型／完整 A01—A07／性能 NOT RUN。下一小步实现工作台组件、可信 ADMIN 挂载、加载及失败／取消清除、退出隔离和证据展开，再进行真实浏览器验证。当前 Git 已初始化但无提交，不自动提交或改动其他未跟踪文件。

## M4.5 管理员 Agent 工作台

使用服务端已确认的 ADMIN 登录后，可在“运营 Agent”输入问题并提交。页面不自动查询；请求期间禁止重复提交，可“停止等待”，该动作停止客户端等待，不宣称已终止服务器任务。新查询会立即清除旧答案，结果标注当次已提交问题，之后编辑草稿不改变旧结果的业务范围。

状态区分已完成、结果不完整与执行失败，并始终标记 MOCK／REAL、事实已校验或确定性回退。失败和网络异常不显示旧回答或假零值；401 重查身份，403 停止继续查询并提示从账号区退出确认。退出、身份重查与账号切换销毁原实例并取消在途请求，不在浏览器存储保存问题或结果。

可展开“校验事实”和“本次工具证据”，查看安全参数、调用 ID、北京时间、失败原因及本次 JSON；综合诊断显示分项采集说明。回答与 JSON 按纯文本展示，不执行 HTML。长内容在可聚焦滚动区查看，窄屏无需整页横向滚动。

本步完整前端 13 个文件、156 PASS，新 18、原 138；类型／构建／lint／格式通过。真实浏览器最终 run ID=m45-workbench-final，2026-12-12 13:49:59 +08:00 完成 8 项 Chromium（新 Agent 1、旧 7），另 Java 启动 1 与浏览器编排 1 单独通过，不重复计数。测试夹具显式 MOCK、私有 MySQL，不访问在线模型或个人库；网络不被拦截。证据 .local/evidence/m4.5-workbench/，最终截图与 JSON 在 .local/evidence/m1.5/browser/m45-workbench-final/。

本次基础浏览器核对真实响应、证据展开、默认 Mock 诚实回退、390 像素布局、退出清除和 USER 403；取消、网络失败、401／403、HTML 转义及迟到回调另由组件测试替身验证。公开 A01—A07 完整矩阵、全量后端、在线模型及性能本轮 NOT RUN；下一步为该公开矩阵与对应可核验证据。

## M4.5 A01—A07 离线验收

正式接口矩阵已完成：21 个场景覆盖正常、多工具／多轮、工具超时／依赖故障、非法调用、权限／提示注入／写操作／秘密字段、伪造／旧引用及轮数／次数／整体预算。真实 HTTP、会话、CSRF、私有 MySQL、事务与只读工具均正常执行，模型为受控 Mock；本地 HTTP 供应商另经过真实 DeepSeek 适配器的完整往返，仍不是在线模型。

单独复现时在根目录运行 Maven spotless:apply verify，选择 AgentAcceptanceHttpTest，并将 agent.acceptance.evidence 指向本仓库的 .local/evidence/m4.5-acceptance/cases，沿用 JDK 21、Maven 缓存和 Docker Desktop Linux 参数。21 份安全输入／响应与本轮 XML／results.json 已归档；详见 docs/agent-acceptance.md。普通 Maven 测试未指定该证据属性时仍执行断言，但不额外写入逐场景文件。

2026-12-12 14:26:50 +08:00 最终 21 PASS，0 失败／错误／跳过，格式／编译／打包通过，五张业务表逐场景不变。归档原始问题字段修正后已完整重跑，证据校验红绿分别保留 artifact-red.log／artifact-green.log，早一轮 21 项结果保留 verify-initial.log；不重复累加测试数量。测试预算仅在该上下文缩短，产品 30／10／3 秒默认不变；依赖故障与不配合中断是边界夹具，不是实际关闭数据库。默认演示 Mock 固定综合诊断脚本不代表自然语言理解所有问题，在线验证仍 NOT RUN。

M4 离线里程碑完成；本步只新增验收测试，没有改动生产或前端，后端旧 207／前端 156／浏览器 8 保留历史执行范围，不重复累加。本轮全量后端、前端／浏览器重跑与性能 NOT RUN，下一阶段为 M5.1 负载数据和脚本验证。

## M5.1 负载数据分配验证

首个行为的定向命令在仓库根执行：mvn -B -ntp -f backend/pom.xml -Dtest=PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。需要 Java 21 与 Docker，MySQL 由 Testcontainers 新建私有实例，不连接个人库。Maven 缓存、JAVA_HOME 和 DOCKER_HOST 按本机环境设置，不写入源码。

2026-12-12 14:33:04 +08:00，共 17 PASS：新增分配单元 9、真实认证 HTTP／MySQL 1，已有账本回归 7，0 失败／错误／跳过；格式、编译及打包通过。先运行分配骨架得到 9 项红灯，再实现最小分配逻辑；真实 HTTP 集成为补充验证，不追认独立业务红灯。

证据 .local/evidence/m5.1-data/；python .local/evidence/m5.1-data/extract-results.py 已实际 PASS 并归档三份 XML／results.json。该命令只验证分配与交易数据，不执行持续压测，不产生三档吞吐或分位延迟报告。计时脚本和资源采集仍待下一小步，见 [性能验证记录](performance.md)。

## M5.1 负载响应分类验证

仓库根定向命令：mvn -B -ntp -f backend/pom.xml -Dtest=PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。使用 Java 21 与 Docker，Testcontainers 创建私有 MySQL，不连接个人数据库；Maven 缓存与本机 JAVA_HOME／DOCKER_HOST 按现有说明配置。

2026-12-12 14:39:30 +08:00，共 64 PASS，0 失败／错误／跳过，格式、编译、打包通过。新增分类单元 46、真实 HTTP／MySQL 1，已有相关回归 17；最新总数包含前步回归，不重复累加。证据 .local/evidence/m5.1-response/，python .local/evidence/m5.1-response/extract-results.py 已实际 PASS。

该命令仅验证响应分类与相关交易数据。5xx／无传输结果为单元夹具，不代表实际断网、停库或持续负载；计时、资源采集与三档性能仍 NOT RUN，详见 [性能验证记录](performance.md)。

## M5.1 有界持续 VU 与短链路验证

仓库根定向命令：mvn -B -ntp -f backend/pom.xml -Dtest=ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。需要 Java 21 与 Docker，测试自动创建私有 Testcontainers MySQL，不连接个人库。

可选参数 load.vu.evidence 指向本仓库 .local/evidence/m5.1-vu/short-run.json，以导出两用户短链路的安全样本；本轮使用该参数，目录由测试创建。不设置时仍执行全部断言，但不写 JSON。该入口固定仅做两个 100ms 窗口，不是正式三档执行入口。

2026-12-12 14:54:20 +08:00，共 79 PASS（本轮新 14 单元＋1 集成，原相关 64），0 失败／错误／跳过；格式、编译及打包通过。证据 .local/evidence/m5.1-vu/，python .local/evidence/m5.1-vu/extract-results.py 实际 PASS。原 13 项红灯、首次 13 PASS、错过窗口复现红灯与最终结果分别保留，不重复累加测试数。

回调计时包含意图查找、编码、HTTP 完整往返及分类，登录和 CSRF 在计时前准备；预热／正式分别新成交 2／4，六笔订单及账本核验通过。速率／分位、资源采集、完整正式入口和三档性能仍 NOT RUN，见 [性能验证记录](performance.md)。

## M5.1 速率、分位与完整性汇总验证

仓库根定向命令：mvn -B -ntp -f backend/pom.xml -Dtest=PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。使用 Java 21 与 Docker，MySQL 由 Testcontainers 私有创建。可选 load.vu.evidence 指向本仓库 .local/evidence/m5.1-summary/short-run.json，导出本轮原始短链路样本及每阶段汇总。

2026-12-12 15:02:42 +08:00，92 PASS（新统计单元 13、旧相关 79，已有短链路加强汇总验证），0 失败／错误／跳过，格式、编译及打包通过。证据 .local/evidence/m5.1-summary/，python .local/evidence/m5.1-summary/extract-results.py 已实际 PASS，独立重算短链路速率及分位。

每阶段新增订单 ID 从真实数据库前后差集取得，汇总须与客户端观察的唯一新订单集合完全相等；耗时包括收尾，零样本或不完整测量不生成有效速率。本轮仍是两个 100ms 窗口的两用户短链路，不是三档正式压测。资源采集及独立运行入口仍待补充，详见 [性能验证记录](performance.md)。

## M5.1 资源与连接池单次采集验证

仓库根命令：mvn -B -ntp -f backend/pom.xml -Dtest=LoadResourceProbeTest,PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。需要 Java 21 与 Docker；只使用 Testcontainers 私有 MySQL。可选 load.vu.evidence 指向 .local/evidence/m5.1-resources/short-run.json 的本机绝对路径，导出本轮短链路、汇总和资源快照。

2026-12-12 17:38:25 +08:00，103 PASS（新增单元 11、原相关 92），0 失败／错误／跳过，格式、编译及打包通过。python .local/evidence/m5.1-resources/extract-results.py 实际 PASS。资源读取位于计时回调之外，每阶段前后各一份；未启动采样后台线程或新增产品接口。

四份快照读取当前测试／客户端／服务端共用 JVM 及本地池，不能解释成独立服务器或数据库容器资源。顺序读取非原子，CPU 比例窗口由 JVM／OS 决定，堆／非堆不是 RSS。周期采样和正式入口仍待补充，三档性能仍 NOT RUN，见 [性能验证记录](performance.md)。

## M5.1 有界周期资源记录验证

仓库根命令：mvn -B -ntp -f backend/pom.xml -Dtest=LoadResourceRecorderTest,LoadResourceProbeTest,PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。使用 Java 21、Docker 与 Testcontainers 私有 MySQL；可选 load.vu.evidence 指向 .local/evidence/m5.1-recorder/short-run.json 的本机绝对路径，导出周期记录及原短链路证据。

2026-12-12 17:49:43 +08:00，111 PASS（新单元 8、原相关 103），0 失败／错误／跳过，格式、编译及打包通过。python .local/evidence/m5.1-recorder/extract-results.py 实际 PASS。每阶段周期记录为 25ms fixed-delay、32 次容量、2s 收尾；首次采集有界等待完成后才开始购票计时，负载结束先关闭记录器再做账本核验。

本轮周期记录预热 2／正式 1 条，成交 2／4，原四份前后快照保留。停止时丢弃在途读会显式计数，容量耗尽和错误不能忽略；短窗口不保证峰值覆盖。数据库容器资源、正式运行入口与三档性能仍待补充，详见 [性能验证记录](performance.md)。

## M5.1 可复现压测入口

显式执行 scripts/run-purchase-load.ps1，默认 SMOKE（2 VUs、预热 1s、正式计时 2s、每阶段 128 票种）。需要已配置 Java 21、Maven 和 Docker Desktop Linux。每次新建 Testcontainers 私有 MySQL，不接入个人数据库；应用、负载驱动和 JVM 采样共处 Failsafe JVM，前端不参与。

脚本参数 Mode 取 SMOKE／FORMAL；Vus 未给定时短模式为 2、正式为 10。FORMAL 仅接受 10／50／100，固定 10s＋30s，不接受缩短窗口冒充正式结果。TicketsPerPhase 控制每阶段票种容量，范围 32—8192，短／正式默认 128／2048。MavenRepository 可选，仅配置本机缓存路径。参数 0 表示脚本使用模式默认值，其他非法数值由 Java 配置校验拒绝。Maven 的 load.mode／load.vus／load.tickets-per-phase 与这些参数对应。

底层 Maven 入口为 purchase-load profile，Failsafe 只选择 PurchaseLoadIT。脚本选 PurchaseLoadOptionsTest 作参数回归；不替代完整业务测试。每次创建 200 个账号、一个热点活动和互斥阶段票种，库存为 VUs；登录与 CSRF 在计时前完成。证据保存在 .local/evidence/purchase-load/<运行 UUID>/run.json，每次独立目录。Maven 参数 load.output 可指定该归档父目录，脚本默认本仓库 .local/evidence/purchase-load。

归档含配置、部署范围、数据库版本／容器标识、池配置、JVM 最大堆、两阶段样本／统计／资源／账本。失败或断言未通过保持 FAILED 并保留已获得阶段结果；不宣称硬杀进程一定执行 finally。每阶段容量耗尽、未确认交易或资源收尾失败会拒绝通过，不能将日志里的快速拒绝 RPS 解释成成交能力。

本轮实际脚本命令：scripts/run-purchase-load.ps1 -MavenRepository C:\Users\gank\.m2\repository（此缓存路径仅为本次环境，其他机器按需替换或省略）。显式使用本机 JDK 21 与 Docker Desktop Linux。2026-12-12 18:04:26 +08:00，SMOKE 1 项 PASS，参数 17 项重复回归通过；前一轮相关 128 项另行归档，不重复累加。

运行 7a3b1185-33b1-42a4-b2f8-c2cce7b4f6a3：200 账号、256 票种、预热 30／正式计时 55 笔新成交，账本与统计通过。证据校验 python .local/evidence/m5.1-entry/extract-results.py 实际 PASS。数据库容器 CPU／内存、FORMAL 三档、故障触发归档本轮 NOT RUN，详情见 [性能验证记录](performance.md)。

## M5.1 数据库容器资源验证

ContainerResourceProbe 使用本次 Testcontainers MySQL 的实际 ID，通过已有 Docker 客户端读取 stats；无需新配置或外部地址，不关闭共享客户端。正式入口自动归档容器 CPU 当前／前次计数、Docker 时刻、在线 CPU 数、内存 usage／limit 和配置限制。CPU 百分比允许多核超过 100%，内存含缓存，不是 RSS；错误与未知字段如实保留。

本轮相关命令是在前述定向测试列表前增加 ContainerResourceProbeTest，spotless:apply verify，143 PASS。随后再次实际运行 scripts/run-purchase-load.ps1 默认 SMOKE，2026-12-12 18:17:34 +08:00 通过；运行 42d1ac9d-6f66-47af-921d-6b8327e60548，成交 25／41、容器周期记录 1／2。python .local/evidence/m5.1-container/extract-results.py 实际 PASS，独立复算 Docker CPU 并核验账本。

M5.1 门禁完成。三档正式命令使用同一脚本，依次指定 Mode FORMAL、Vus 10／50／100；Java 21／Docker 条件与缓存选项沿用前述说明。每次创建全新私有 MySQL 和唯一归档目录，不复用个人数据；正式结果按运行 UUID及日志核对，不能以 SMOKE 代替。

## M5.2 正式三档复现与结果

在仓库根依次实际执行 scripts/run-purchase-load.ps1 -Mode FORMAL -Vus 10、50、100，每次均传入本机 MavenRepository 缓存选项。Java 21 与 Docker 条件同上。每档默认每阶段 2048 票种、200 个准备账号、独立新建 MySQL，10s 预热＋30s 正式窗口；不同时运行多个档位，前档归档后再执行下一档。

2026-12-12，10／50／100 VUs 分别于 18:22:29／18:26:46／18:30:37 +08:00 BUILD SUCCESS。每档 Failsafe 入口 1 PASS、参数单元 17 重复 PASS，不累计为新增测试。测量新订单 654／786／820，全部持久化与库存不变量通过；速率 21.17／24.11／25.60 新订单/s，分母包含在途请求收尾。

原始归档仍位于 .local/evidence/purchase-load/<UUID>/run.json；每档证据在 .local/evidence/m5.2/vus-10、vus-50、vus-100，包含原始副本、参数及入口 XML、核验结果。archive-run.py 已对每档实际 PASS，summarize.py 实际 PASS 并生成 summary.csv／results.json，核对独立三库、SHA-256、统计、资源和账本。docker-environment.log 为实际 Docker 版本／CPU／内存视图。

完整指标、资源观测、运行 ID与方法限制见 [性能报告](performance.md)。M5 完成；下一步 M6.1 干净环境启动。该完成范围不包含在线模型、独立压测机、SQL 锁／I/O 专项剖析或最终全量交付回归。


## 干净源码与空库启动复现（M6.1）

根目录 .env.example 仅含配置占位说明，Spring 不会自动加载此文件，实际配置通过进程环境变量提供。当前交付使用可执行 JAR、Vite 同源开发代理与 Docker MySQL；未提供整套 Compose 部署。

配置上述工具后，在仓库根执行 python scripts/verify-clean-startup.py。Python 3 只用于可选工程审验驱动，不是业务运行依赖；可用 --maven-repository 指定自己的 Maven 缓存。脚本创建唯一源码副本，排除依赖及构建缓存，重新构建后端（执行 ApplicationSmokeTest）和前端（npm ci、类型检查及构建）。

随后创建仅本次使用的空 MySQL，依次验证普通 JAR 启动迁移且不生成业务账号、显式 seed 两次保持数据、Vite 真实代理及未认证拒绝、普通 JAR 重启保留数据。结束时只停止本次进程及容器。日志与结果位于 .local/evidence/m6.1/<运行 UUID>，临时合成凭据文件结束后移除。

2026-12-12 实际运行 c2990f74-1cee-4737-b996-d861fb59680b：十项检查 PASS；七条迁移，203 账号、一个活动、两个票种、零订单；重复 seed／重启前后计数及数据摘要一致。构建冒烟 1 PASS，原始已验证 JAR 归档为该目录 verified-app.jar。此处“干净”指新源码副本、重新构建与空库，复用本机工具链及依赖缓存，不代表全新机器、生产部署或完整回归。


## 本地初始化／一键启停／压测看板

用户追加的可直接运行入口：scripts/init-local.ps1、start-local.ps1、stop-local.ps1、run-load-dashboard.ps1、stop-load-dashboard.ps1。详细参数、密码输出、DeepSeek隐藏配置、数据保留及实际验证见 [本地脚本指南](local-quickstart.md)。当前实例前端5174、后端8081、看板8090；URL以脚本输出为准。DeepSeek Key不保存，当前运行MOCK，实际在线NOT RUN。


2026-12-13 管理页补充：已关闭／已发布活动的配置按规则只读，页面会说明原因；点击“新建活动”可创建可编辑草稿。时间字段依次为售票开始、售票结束、活动开始，均按北京时间输入，约束为开始早于结束、结束不晚于活动开始；非法关系在提交前明确提示。当前Vite页面热更新生效，无须重启后端或重设DeepSeek Key。


### D5 修复生效与在线诊断

当前默认整体／模型／工具预算为 60／30／3 秒，历史阶段结果保留当时配置。REAL 健康链路已真实验证，见测试报告 D5；已有运行进程不会自动加载源码改动或终端新 Key。先运行 scripts/stop-local.ps1，再运行 scripts/start-local.ps1，隐藏输入自己的有效 Key，脚本重新构建过期包，最终网址以输出为准。无需重新初始化或重置数据库。前端 Agent 请求预算 75 秒已覆盖默认 60 秒编排预算。


### D6 管理员观察隔离压测

使用本地脚本正常停止并重新启动前后端后，管理员“运行监控 → 隔离压测”每2秒观察最新运行，启动run-load-dashboard.ps1即可产生状态。压测源码在各run的workspace/backend独立构建，MySQL仍隔离；最终MEASURED指标与当前业务指标分开显示。完整使用与停更说明见local-quickstart.md第7节；状态源PULSEPASS_LOAD_STATUS_DIRECTORY由本地启动脚本自动设置。无需初始化或清空业务数据。
