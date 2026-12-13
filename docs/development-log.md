# PulsePass 实施日志

## M1.1 环境清点与最小构建测试工具

日期：2026-12-11（Asia/Shanghai）。目标：建立可编译、可运行测试的最小 Java/Vue 工程，不实现业务。关联 PP-11、PP-12 的工程基础。

- 环境：Windows 11 amd64、Temurin 21.0.13.1+2、Maven 3.9.16、Node 24.21.0、npm 11.19.0、Docker 客户端 29.9.2、Compose 5.6.1、Git 2.45.2。
- 默认 JAVA_HOME 为 Java 17，默认 java 路径调用无输出后已中止；实际构建通过进程环境切换到已安装 JDK 21。项目配置不绑定该安装路径。
- 仓库起始 commit：NOT AVAILABLE，项目目录尚无 .git；未自动创建或推送仓库。
- 变更：Spring Boot 3.5.7 入口、Vue 3.5.24 占位页、JUnit/Vitest、严格 TypeScript、ESLint/Prettier、Spotless、忽略规则及统一编辑格式。锁定前端依赖并生成 package-lock.json。
- 测试层次：工程启动冒烟及前端挂载冒烟，不涉及业务规则，因此不制造业务 Red 阶段。
- 实际后端命令：设置 JAVA_HOME 为有效 JDK 21 后，执行 mvn -B -ntp -Dmaven.repo.local=本机已有缓存目录 -f backend/pom.xml verify。缓存路径是本次环境覆盖，不是项目运行前提。
- 首次验证受缓存写入权限限制，授权后重跑；随后格式检查发现 Windows 默认换行与 LF 规则冲突，显式配置 Spotless 为 UNIX 后重跑。
- 最终结果：后端格式、编译、真实随机端口 HTTP 冒烟 1 项及可执行 JAR 打包 PASS，0 跳过。报告：backend/target/surefire-reports/。
- 实际前端命令：在 frontend 下执行 npm.cmd install --no-audit --no-fund、npm.cmd run test、npm.cmd run build、npm.cmd run lint、npm.cmd run format:check。
- 最终结果：前端挂载测试 1 项、类型检查、生产构建、静态检查、格式检查均 PASS。构建产物及依赖不入交付源码。
- 已有容器仅清点，不复用、重置或停止；没有宣称数据库或业务通过。完整浏览器端到端：NOT RUN，计划 M1.5。
- 后续：进入 M1.2，先创建迁移与数据保留测试，再实现用户表迁移。

## M1.2 真实 MySQL 迁移与数据保留

日期：2026-12-11（Asia/Shanghai）。目标：空库创建用户表、约束账号及角色、重复迁移保留数据。关联 PP-01、PP-11、PP-12。仅创建用户基础表，活动、库存、订单及幂等表在对应业务步骤增加迁移。

- 先编写 DatabaseMigrationTest 三项测试及 MySqlIntegrationTest 隔离容器支撑，未编写用户表迁移。
- 环境修复：Testcontainers 1.21.3 初次连接 Docker 29 返回 400；设置测试客户端 API 1.44 并通过本次进程 DOCKER_HOST 指向当前 Docker 上下文后连接成功。该环境失败不计作业务红灯。
- Red 实际命令：使用 JDK 21、当前 Docker 上下文与本机缓存覆盖，执行 mvn -B -ntp -f backend/pom.xml test -Dtest=DatabaseMigrationTest。
- Red 结果：在真实 mysql:8.4.7 临时库执行时，三项测试因 app_user 表不存在失败，确认缺失迁移行为；报告已保存到 .local/evidence/m1.2-red/DatabaseMigrationTest.txt。
- 最小实现：增加 V1__create_app_user.sql，含账号唯一约束、必填字段及 USER／ADMIN 角色 CHECK；接入 JDBC/Flyway/MySQL，禁用 Flyway clean，运行连接由环境变量提供。
- 中间验证：迁移及数据保留通过；角色测试错误地假设 Spring 会将 MySQL CHECK 3819 映射为 DataIntegrityViolationException，实际返回 UncategorizedSQLException。修正为断言数据库根因错误码 3819，并额外核验非法用户没有写入；未削弱业务规则。
- Green 实际命令：相同环境执行 mvn -B -ntp -f backend/pom.xml verify（本次仍覆盖使用已有缓存目录）。
- Green 结果：后端 4 项测试 PASS，0 失败、0 错误、0 跳过；含 HTTP 启动冒烟、重复迁移数据保留、账号唯一和非法角色拒绝；格式、编译、打包 PASS。
- Green 报告：backend/target/surefire-reports/；本步快照保存至 .local/evidence/m1.2-green/。所有测试数据库均由 Testcontainers 创建和清理，没有操作已有数据库。
- 已观察限制：Flyway 11.7.2 的 MySQL 插件输出数据库版本兼容提示；本次 MySQL 8.4.7 迁移及约束测试实际通过，尚不代表未来迁移全部兼容。Mockito 动态附加警告不影响当前 Java 21 测试结果。
- 补充 docs/running.md，记录可复现命令、环境变量、测试隔离与停止方式。
- 下一小步：M1.3 测试账号与可重复执行的数据初始化；认证及票务功能尚未实现。

## M1.3 测试账号与可重复初始化

日期：2026-12-11（Asia/Shanghai）。关联 PP-01、PP-11、PP-12。本步仅实现账号初始化；活动与票种数据在 M2 建表后补充，不提前实现票务逻辑。

按三个行为小步执行，而非先完成实现再补测试：

| 小步 | Red 观察 | 最小实现与 Green |
| --- | --- | --- |
| 参数校验 | SeedOptions 最小类型骨架不校验参数，9 项测试中 8 项因未拒绝非法参数失败 | 加入密码与数量校验，9 项全部通过 |
| 持久化账号 | DemoAccountSeeder 空行为运行真实 MySQL；4 项中 3 项断言失败、1 项因无管理员记录报错 | 事务内创建基础账号及指定压测用户，逐账号 BCrypt；重复只补缺，角色冲突回滚；4 项通过 |
| 显式启动入口 | 没有初始化 runner 时，5 项中 2 项断言失败、1 项因 runner 不存在报错 | 仅 seed 模式注册 runner，密码与数量从配置读取；5 项通过 |

- 先行测试命令依次为 mvn -B -ntp -f backend/pom.xml spotless:apply test -Dtest=SeedOptionsTest、同命令选择 DemoAccountSeederTest、同命令选择 SeedConfigurationTest,SeedStartupTest。PowerShell 中含逗号的 -Dtest 参数需整体引用；一次未引用导致的解析失败不计为 TDD 红灯。
- 各次运行均使用已确认的 JDK 21、当前 Docker 上下文及已有 Maven 缓存覆盖，配置方式沿用 M1.2；未在源码中绑定本机绝对路径。
- 账号：demo-admin、demo-user-1、demo-user-2，默认另加 load-user-00001 至 load-user-00200；密码由环境变量提供，成本因子 10，各账号独立盐值，不写日志或明文数据库。
- 参数约定：密码至少 12 个 Unicode 字符、UTF-8 不超过 72 字节且非全空白；压测用户数 0—10000。该约定是初始化工具设计，不新增注册需求。
- 重复初始化验证包括新密码不覆盖旧摘要、数量调小不删除、数量调大只新增、无关账号及既有 ID／时间不变。保留账号角色冲突时，既有记录不变、本次新增全部回滚。
- 初始化入口验证使用真实 Spring Boot 非 Web 上下文与真实 MySQL，显式 seed 模式两次启动后数据不变；普通模式即使配置初始化密码也不生成账号。默认 200 与缺少密码的入口规则另有独立配置单元测试。
- 测试支撑补充 AFTER_CLASS 上下文清理，使 Spring 缓存上下文生命周期与逐类 MySQL 容器生命周期一致，避免复用已关闭容器的连接。
- 最终命令：mvn -B -ntp -f backend/pom.xml verify。结果：22 项后端测试全部 PASS，0 失败、0 错误、0 跳过；格式、编译及 JAR 打包 PASS。本步新增 18 项测试。
- 原始红绿与最终构建日志：.local/evidence/m1.3/，包括 options-red.log、options-green.log、seeder-red.log、seeder-green.log、startup-red.log、startup-green.log、verify.log。JUnit 报告：backend/target/surefire-reports/；最终文本快照保存在 .local/evidence/m1.3/reports/。
- 本次未修改前端，未重复运行前端检查。完整浏览器端到端仍为 NOT RUN；独立终端运行初始化 JAR 的进程退出行为未另行验证，入口链路由上述真实启动集成测试覆盖。
- 同步更新运行方式、架构实施说明、Roadmap 与测试报告。没有 Git 仓库，commit 仍为 NOT AVAILABLE。
- 下一小步：M1.4 认证、持久化会话、CSRF 和角色权限，继续逐行为 TDD。

## M1.4 认证、持久化会话、CSRF 与角色权限

日期：2026-12-11（Asia/Shanghai）。关联 PP-01、PP-10、PP-11、PP-12。仅实现后端认证与授权边界，不提前编写订单、活动或 Agent 业务，也不实现 M1.5 登录页面。

| 小步 | 实现前观察 | 最小实现与最终定向结果 |
| --- | --- | --- |
| 真实认证接口 | AuthenticationHttpTest 初始 6 项全部失败，现有默认安全配置没有产品认证契约 | 数据库 UserDetailsService、可信主体、表单登录、当前身份、安全错误 DTO、CSRF 读取入口；6 项通过 |
| 持久化与退出 | SessionPersistenceHttpTest 与 SessionRestartTest 初始 4 项全部失败，缺少 JDBC 会话与退出逻辑 | Spring Session JDBC、Flyway V2、30 分钟空闲超时、登录换 ID、退出删除会话；4 项与认证回归共 10 项通过 |
| CSRF 边界 | 9 项中 6 项已有框架行为通过，3 项因未登录受保护写请求返回 403 而失败 | 保留严格令牌校验，将未登录受保护请求按契约映射为 401；9 项通过 |
| 角色矩阵 | 10 项中 4 项失败：USER 可进入管理员／Agent 测试处理器、ADMIN 可进入订单处理器、游客活动读取被拒绝 | 增加 ADMIN、USER 和公开 GET 活动路由规则；10 项通过 |
| 认证依赖失败 | 专用故障用例预期 503，实际错误地返回 401 | 区分内部认证服务异常与错误凭据，返回无内部详情的 AUTH_UNAVAILABLE；认证回归 7 项通过 |

- 所有认证与权限行为均先写测试并运行，再补对应实现；本步主要验证 HTTP、数据库与安全框架集成，没有为了模拟协议而替代真实过滤器。原有独立参数单元测试继续回归。
- 实际命令：mvn -B -ntp -f backend/pom.xml spotless:apply test -Dtest=对应类名，类名列表在 PowerShell 中整体引用；依次选择 AuthenticationHttpTest、SessionPersistenceHttpTest 与 SessionRestartTest、CsrfHttpTest、RoleAuthorizationHttpTest。依赖故障红灯使用 AuthenticationHttpTest#internalAuthenticationFailureReturnsUnavailableWithoutLeakingPrivateDetails。均沿用 JDK 21、当前 Docker 上下文及本机缓存覆盖。
- 主体包含可信账号 ID、账号及角色；采用 Spring Security 凭据擦除能力，响应只输出 CurrentUser DTO。SQL 使用参数化查询；错误密码、不存在账号及 SQL 注入式用户名使用统一拒绝结果。客户端提交 userId／role 不改变认证身份。
- 会话 schema 仅由 Flyway 管理，禁用 Spring Session 自动建表；Cookie 为 HttpOnly、SameSite=Lax，HTTPS 配置可启用 Secure。补充了 Secure 标记回归测试；该配置此前已存在，属于补充验证，不追认为新功能红灯。
- SessionRestartTest 会关闭第一个真实 HTTP 应用上下文，再启动新的上下文，仅保留数据库及浏览器 Cookie，验证主体恢复。不是仅模拟刷新页面，也不等同于独立 JVM 异常退出恢复验收；后者不据此宣称通过。
- 退出测试保留旧 Cookie 副本，验证持久化记录删除后新旧客户端均返回 401；过期测试直接设置隔离数据库中的过期状态，不依赖等待。
- CSRF 测试覆盖公开入口不可缓存、登录缺令牌、退出缺失／伪造令牌、登录前令牌失效、有效新令牌、GET 退出无写副作用、未登录退出及写请求。未关闭 CSRF 或安全过滤器以取得通过。
- 角色矩阵使用仅存在于测试源码的处理器计数器；USER 越权时处理器执行数为零。该结果只证明请求入口授权，不将测试处理器描述为订单或真实 Agent 工具链实现。
- 依赖故障通过认证适配器的受控异常注入验证错误分类；未声称实际停止数据库或完成真实数据库故障恢复。
- 绿灯后将共用 BCrypt 编码器移到独立 PasswordConfiguration，账号初始化与认证共用，规则保持不变。
- 最终命令：mvn -B -ntp -f backend/pom.xml verify。实际结果：53 项后端测试 PASS，0 失败、0 错误、0 跳过；本步新增 31 项，包含已有 22 项回归；格式、编译与可执行 JAR 打包 PASS。
- 证据：.local/evidence/m1.4/ 下的 auth、session、csrf、roles、auth-failure 红绿日志及 verify.log；最终文本报告位于 reports/。首次默认安全自动配置生成的临时凭据已从保留的红灯日志脱敏。
- 同步更新 docs/api.md、running.md、architecture.md、development-rules.md、Roadmap 与测试报告。本次前端未修改、不重复运行前端检查；完整浏览器端到端仍为 NOT RUN。Git commit 仍为 NOT AVAILABLE。
- 下一小步：M1.5 最小登录页面、接口契约完善与真实浏览器登录／退出端到端验证。

## M1.5 登录页面、契约与真实浏览器验证

日期：2026-12-11（Asia/Shanghai）。关联 PP-01、PP-10、PP-11、PP-12。保持票务、监控和 Agent 功能未实现的真实边界。

| 小步 | Red 证据 | Green 结果 |
| --- | --- | --- |
| 认证请求层 | auth.ts 仅建立类型及方法骨架，18 项测试全部失败 | 固定同源路径、Cookie、逐次 CSRF、响应校验及安全错误分类；18 项通过 |
| 页面交互 | 原占位页无法满足 15 项组件测试，15 项全部失败 | 登录／身份恢复／退出、错误和状态未知、重复提交防护、密码清空、卸载取消；15 项通过 |
| 真实浏览器 | 页面实现前先运行用户登录刷新退出场景，Chromium 因找不到“账号”输入框失败 | 同一场景及预先编写的其余场景共 5 项全部通过，无请求拦截或伪造后端 |

- 原占位页的“无按钮／功能建设中”断言替换为登录产品行为断言，保留 PulsePass 标识验证；不是删除权限或交易断言来取得通过。
- 前端实际命令：npm.cmd run test -- src/api/auth.test.ts、npm.cmd run test -- src/App.test.ts、npm.cmd run test、npm.cmd run build、npm.cmd run lint、npm.cmd run format:check；统一格式使用 npm.cmd run format。
- 浏览器依赖固定为 Playwright 1.56.1，对应 Chromium 141.0.7390.37（build 1194），通过 npx.cmd playwright install chromium 安装。首次 npm 安装受沙箱 DNS 限制，授权联网后成功；网络故障不计为业务红灯。
- 初次静态检查发现 Vue 与 Prettier 重叠格式规则以及浏览器全局未声明；加入标准 eslint-config-prettier 与 globals.browser，保留语义及类型检查，解决格式冲突后 lint 与 format:check 均通过。
- 首次 Maven 命令中未引用含点属性导致参数解析失败，不计为业务红灯。有效 Red 命令：mvn -B -ntp -f backend/pom.xml -Pbrowser-e2e spotless:apply verify，整体引用 -Dtest=SeedOptionsTest、-Dbrowser.grep=restores、-Dbrowser.run-id=red；本机 JDK、缓存和 Docker 上下文按已有环境覆盖。
- 最终 Green 命令：mvn -B -ntp -f backend/pom.xml -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=green，使用相同环境覆盖。53 项后端测试及一项 JUnit 浏览器编排测试通过；该编排内运行五项 Playwright 用例，不重复累计为六项端到端场景。
- 五项场景：USER 登录／刷新恢复／退出与再次刷新；错误密码拒绝并清空；ADMIN 身份来自真实服务端；重复提交仅一笔登录请求；390 像素窄屏登录且无横向溢出。浏览器测试通过真实 Cookie、Spring Security、MySQL 及 Vite 同源代理。
- 编排器新建空数据库，种子密码运行时随机生成并只通过环境传递；文本证据脱敏，关闭追踪、录像及自动失败截图，结束清理本次资源，不触碰已有服务。
- 最终结果：前端 33 项测试 PASS，严格类型、生产构建、静态与格式检查 PASS；后端 53 项回归 PASS；浏览器 5 项 PASS，0 跳过、0 不稳定重试；Maven 构建 PASS。桌面与窄屏截图均已实际查看，未见内容遮挡或横向溢出。
- 补充 docs/openapi.json 认证契约及示例，JSON 语法和内部引用检查通过；未把静态引用检查描述为第三方 OpenAPI 全标准验证。
- 证据：.local/evidence/m1.5/ 下的 api-red.log、api-green.log、ui-red.log、frontend-green.log、browser-red.log、full-verify.log；browser/red/ 和 browser/green/ 含 Playwright JSON、脱敏日志及截图，reports/ 含最终 JUnit 文本快照。
- 完成 M1 里程碑退出条件：空库启动、可重复初始化、可信认证、会话失效、安全权限及登录页面可操作。票务相关 G1 条件及 F/C/I/A 场景继续按后续阶段验收，未宣称完整项目通过。Git commit 仍为 NOT AVAILABLE。
- 下一小步：M2.1 活动时间与状态规则，先编写独立规则单元测试。

## M2.1 活动时间与状态规则

日期：2026-12-11（Asia/Shanghai）。关联 PP-02、PP-03、PP-04。仅实现纯领域规则，不增加活动表、接口、购票或取消逻辑。

- 先写 EventScheduleTest 的 12 项和 EventStatusTest 的 20 项测试，再建立可编译的类型及空行为骨架。
- Red 命令：mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=EventScheduleTest,EventStatusTest，并沿用本机 JDK 21 与缓存覆盖。
- Red 结果：32 项中 23 项失败、0 错误、0 跳过；失败来自未拒绝非法时间、未执行状态转换及未限制窗口或编辑等缺失行为，其余边界在空行为下已满足。
- 最小实现：EventSchedule 校验非空及时间关系，以显式 Instant 判断左闭右开窗口；EventStatus 实现草稿发布、有效票种前置条件、关闭、重复关闭、草稿编辑与公共可见性，购票同时验证发布状态及售票窗口。
- 业务错误码：INVALID_EVENT_SCHEDULE、INVALID_EVENT_STATE、NO_VALID_TICKET_TYPE、EVENT_FIELDS_FROZEN、EVENT_NOT_ON_SALE。尚未绑定 HTTP 状态，不将纯规则异常误报为接口已可用。
- 重复关闭返回 CLOSED 是实施约定，不增加关闭后重新发布能力；关闭不涉及订单修改。时间由调用方显式提供，不在规则中读取系统时间；后续交易必须使用获锁后的服务端时间。
- 中间检查曾被 Java 格式规则阻止，执行既定 Spotless 格式化后再运行；格式失败不计为业务红灯。
- Green 命令：与有效 Red 命令相同。结果：32 项全部 PASS，0 失败、0 错误、0 跳过，Java 格式及编译通过，无外部服务依赖。
- 证据：.local/evidence/m2.1/rules-red.log、rules-green.log 和 reports/。本次未修改认证、前端或数据库，不重复执行刚完成的 M1 回归；不把分次运行记录合并声称一次通过 85 项。
- 当前没有活动 API 或数据库写入，因此 F01/F03 的端到端业务验收仍为 NOT RUN；关闭与购票竞争也未在本步宣称验证。
- 下一小步：M2.2 草稿、票种、发布、关闭及公开查询，先用真实 MySQL 集成测试验证状态与权限。

## M2.2 活动、票种、发布关闭与公开查询

日期：2026-12-11（Asia/Shanghai）。关联 PP-02、PP-03、PP-04 的活动前置规则、PP-11、PP-12。逐小步先测试后实现，没有提前实现订单、购票或业务管理页面。

| 小步 | 实现前运行结果 | 实现后定向结果 |
| --- | --- | --- |
| 输入与局部更新规则 | 20 项均未通过：15 断言失败、5 处空骨架抛出未实现异常 | 20 项通过，并回归原时间状态规则，共 52 项通过 |
| 草稿接口 | 8 项中 7 项因接口缺失失败，原权限拒绝已有覆盖 | V3 活动迁移、创建／读取／局部编辑、公开隐藏与安全错误，8 项通过 |
| 票种接口与约束 | 10 项中 9 项因配置入口缺失失败 | V4 票种迁移、金额及库存、匹配父活动编辑、数据库 CHECK／外键，连同草稿共 18 项通过 |
| 销售状态与分页规则 | 13 项中 12 项因空规则失败 | 13 项通过，覆盖时间边界、库存显示状态、分页上限及大偏移无整数溢出 |
| 发布关闭及公开查询 | 15 项中 13 项因发布／分页缺失失败 | 发布票种前置条件、关闭／重复关闭、冻结配置、公开过滤、分页、权限及销售状态，连同草稿票种共 33 项通过 |
| 演示活动初始化 | 3 项全部失败；入口配置新增调用断言使原 3 项中的 1 项失败 | V5 种子标记、活动与票种原子初始化及失败恢复，连同入口与原初始化共 8 项通过 |

- 实际 Red／Green 命令均使用 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=测试类名列表，按上表依次执行。使用已确认的 JDK 21、既有缓存覆盖和当前 Docker 上下文；环境条件与前阶段相同。
- 金额使用非负整数分，允许免费票；库存正总量与可售上下界由数据库约束兜底。JSON 拒绝未知属性、浮点转整数及字符串数值，不能伪造活动状态或可售库存。描述可为空字符串；PATCH 缺省或 null 表示不变，是本步明确的接口约定。
- 时间按 UTC 微秒规范化，使用 DATETIME(6)，连接时区固定为 UTC。活动视图使用数据库 UTC_TIMESTAMP(6) 计算状态；分页及详情使用一致性快照读取。purchasable 为观测时条件，不是已实现购票或成交承诺。
- 所有配置写入、发布、关闭先锁活动；票种编辑再锁匹配父活动的票种。跨活动 ticketId 编辑返回 404，不能借错误父活动绕过冻结。关闭只改活动状态，当前未实现订单操作。
- 公开 SQL 固定只查 PUBLISHED／CLOSED，管理员有独立的全状态查询入口；通过 status=DRAFT 参数不能读取草稿。公开详情对草稿及不存在活动统一返回 404。
- 演示活动初始化相对数据库时间生成，默认两个票种；唯一种子标记与活动、票种处于同一事务。受控故障注入确认事件、票种和标记全部回滚，恢复后可重试；重复初始化保留关闭状态和原数据。账号与活动批次各自原子，未宣称跨批次共同提交。
- 最终命令：mvn -B -ntp -f backend/pom.xml -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=m22-green。结果：Surefire 后端 154 项全部 PASS，0 失败、0 错误、0 跳过；本步新增 69 项。Failsafe 编排 1 项通过，其内部 5 项真实 Chromium 登录回归全部通过，不重复计数；格式、编译及打包通过。
- 本次未修改前端页面，不重复运行无关组件测试；浏览器回归用于验证全局 JSON 配置及初始化扩展没有影响既有登录链路，不代表活动管理页面已完成。
- 证据：.local/evidence/m2.2/ 下各小步 red／green 日志、full-verify.log 及 reports/；复用浏览器编排的记录在 .local/evidence/m1.5/browser/m22-green/。
- OpenAPI 扩展为 12 个路径、14 个操作，覆盖当前已实现接口；补充 DTO、权限、分页、错误码及运行说明，JSON 与内部引用检查通过。原始 README 需求正文不改写，Git commit 仍为 NOT AVAILABLE。
- 下一小步：M2.3 持久化幂等绑定与原子购票，先写交易及异常恢复测试。

## M2.3 持久化幂等绑定与原子购票

日期：2026-12-11（Asia/Shanghai）。关联 PP-04、PP-06、PP-07、PP-11、PP-12。只推进购票后端及必要恢复验证，本人订单查询、取消入口和票务页面仍按 M2.4、M2.5 实施。

| 小步 | 实现前运行结果 | 实现后定向结果 |
| --- | --- | --- |
| Key 与购票输入规则 | 14 项中 13 项断言失败；未拒绝非法输入且 Key 未脱敏 | 14 项 PASS |
| 参数持久化与独立提交 | 初次试跑含缺表错误，不记为完整业务红灯；补齐 V6 后 4 项全部因未绑定或未拒绝换参数失败 | 4 项 PASS；连同参数单元共 18 项 PASS |
| 原子购票 HTTP | 10 项全部因未实现入口而返回 404、未满足预期响应 | 10 项 PASS；连同绑定及输入共 28 项 PASS |
| 原子性、竞争和恢复补充验证 | 已有实现的补充检查，无新增业务红灯；首轮 10 项中 1 项误期望 CHECK 抛特定 Spring 异常 | 修正为 DataAccessException 并明确核对 MySQL 错误码 3819；10 项与重启 1 项共 11 项 PASS |

- Red／Green 实际使用 mvn -B -ntp -f backend/pom.xml spotless:apply test，并整体引用各组 -Dtest；JDK 21、既有 Maven 缓存与 Docker 上下文沿用前阶段，原始输出在 .local/evidence/m2.3/。缺表和错误异常类型预期不冒充业务红灯。
- V6 使用用户、PURCHASE 操作、ascii_bin Key 联合主键；Key 允许 ASCII 字母数字及 ._:-，长度 1—128，不做 trim，类型 toString 脱敏。规范参数为正 BIGINT 票种 ID，无票种外键，从而不存在票种也会保留合法请求绑定。
- IdempotencyBindingService 使用 REQUIRES_NEW、READ COMMITTED 独立短事务，先读再插入，唯一竞争后重新读取比较。外层事务回滚不会删除已提交参数。相同 Key 换参数无论上次成功与否都拒绝 409；不同用户及不同大小写 Key 隔离。
- V7 新增订单及成功记录。CONFIRMED 的生成标记为 1，取消后为空，联合唯一约束防止重复有效订单；库存条件更新与既有上下界 CHECK 防止负数。成功状态要求响应与订单关联同时存在。
- PurchaseService 不包围事务；PurchaseTransaction 在绑定完成后，按幂等行、活动、票种顺序锁定，锁后读取数据库 UTC_TIMESTAMP(6)，验证发布及售票时间、有效持有、库存。服务端票价、用户身份及单张数量不可由请求覆盖。库存扣减、订单及成功响应在同一事务提交，提交后返回；已有成功响应直接重放，不再检查当前可售状态或扣库存。
- 首次成功 201、重放 200，Idempotency-Replayed 标记类型；历史 JSON 的属性顺序不作字节保证。业务失败不缓存、绑定不清理，成功结果长期保留，无过期任务。未知结果必须使用原 Key 重试。
- 绑定与交易超时分别配置 5 秒、8 秒并应用到 JDBC 语句；实际锁等待检查确认 409 REQUEST_IN_PROGRESS，释放锁后原 Key 可以成交和重放。这是事务／语句边界，不声称 HTTP 总耗时上限。其他数据异常 503、非预期异常 500 均安全脱敏。
- 在三处仓储方法中先执行真实写入再注入异常：扣库存后、插订单后、写成功响应后。均经真实 HTTP 返回失败，并核验真实 MySQL 库存恢复、无订单、参数 BOUND 且无成功响应；移除 Spy 故障后原 Key 可安全成功。无正常运行故障参数或接口。
- 基础竞争使用闩锁同时起跑并等待所有请求完成；核验库存加确认订单等于总库存、库存上下界及每用户票种最多一笔有效订单。涵盖四请求同 Key、同用户不同 Key、两用户最后一张票。完整 C/I 多轮验收及性能仍待 M3／M5。
- 取消后旧 Key 重放与新 Key 重购通过隔离数据库取消／归还库存夹具验证，不代表 M2.4 的取消接口或规则完成。丢失响应仅为丢弃已完成响应后重试，不宣称网络故障注入。重启测试在同 JVM 内彻底关闭旧上下文、再创建新上下文，复用数据库及 Cookie，经 HTTP 重放原成交并保持一笔订单；独立进程终止与提交时断网仍待 M3。
- 初轮补充验证后，新增依赖失败 503 与失败后发布再以原 Key 成功两项回归；最终全量门禁中的 PurchaseConsistencyTest 共 12 项 PASS。未修改前端，不重复无关组件检查。
- OpenAPI 已扩展为 13 个路径、15 个操作，JSON 与内部引用检查 PASS；接口契约、运行说明与架构同步更新。Git commit 仍为 NOT AVAILABLE。
- 最终门禁：mvn -B -ntp -f backend/pom.xml spotless:apply -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=m23-green，2026-12-11 22:01（Asia/Shanghai）完成。后端 Surefire 195 项全部 PASS，0 失败／错误／跳过，本步新增 41 项；Java 格式、编译和打包通过。Failsafe 编排 1 项 PASS，内部真实 Chromium 登录回归 5 项全部 PASS，独立列示、不重复计数。
- 全量日志 .local/evidence/m2.3/full-verify.log，最终报告快照在 reports/surefire/ 与 reports/failsafe/；浏览器沿用编排目录 .local/evidence/m1.5/browser/m23-green/。前端未修改，登录回归不代表票务页面完成。
- M2.3 完成；下一小步为 M2.4 本人订单、取消及重购，先写本人归属、取消期限、重复取消和库存归还测试。完整 M2 里程碑尚未完成。

## M2.4 本人订单、取消与重购

日期：2026-12-11（Asia/Shanghai）。关联 PP-05、PP-06、PP-07、PP-11、PP-12。先完成独立规则，再完成只读归属查询，随后取消原子事务，最后补充竞争与回滚检查；没有提前生成票务页面或运营模块。

| 小步 | 实现前结果 | 实现后定向结果 |
| --- | --- | --- |
| 取消期限与分页规则 | 可编译空骨架下 11 项中 8 项因缺失转换、期限拒绝或分页校验失败 | 11 项 PASS |
| 本人订单详情及分页 | 10 项中 9 项失败，GET 未实现而返回 404／405，已有角色拦截 1 项满足 | 与规则合计 21 项 PASS |
| 取消、库存归还及重购 | 6 项中 5 项失败，缺失取消入口及业务错误响应；已有安全拦截满足 1 项 | 规则、查询、取消合计 27 项 PASS |
| 取消原子性与竞争补充验证 | 已有实现的补充检查，不制造无意义红灯 | 5 项全部 PASS |

- 实际命令：mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=OrderRulesTest；随后依次运行 OrderRulesTest,OrderQueryHttpTest、OrderCancellationHttpTest、OrderRulesTest,OrderQueryHttpTest,OrderCancellationHttpTest、OrderCancellationConsistencyTest。使用已确认 JDK 21、既有 Maven 缓存覆盖及 Docker 上下文。日志保存在 .local/evidence/m2.4/，红灯只记实际业务断言失败。
- OrderStatus 使用显式时间定义取消边界：CONFIRMED 必须 now 严格早于活动开始，恰好开始拒绝；CANCELLED 保留既有结果且不再检查期限。OrderPageRequest 页码非负、每页 1—100、偏移用 long。
- GET /api/orders 与 /api/orders/{orderId} 使用服务端 USER 身份，SQL 始终带 user_id；他人及不存在订单统一 404 ORDER_NOT_FOUND。请求 userId、role 不参与归属决策。视图只暴露 orderId、userId、ticketTypeId、amountCent、status、createdAt、cancelledAt，使用 UTC，确认状态取消时间为 null。
- OrderQueryService 的总数与 items 在同一 REPEATABLE READ 快照内查询，包含确认和取消历史，按 created_at DESC、order_id DESC 排列，默认 page=0、size=20。大偏移无 int 溢出，空页保留真实总数。全局错误适配补充 Spring 参数类型转换失败 400，不向前端返回堆栈或 SQL。
- POST /api/orders/{orderId}/cancel 无需 Idempotency-Key 或请求体，保留 CSRF 与 USER 角色。先非锁定读可信归属引用，然后按活动、票种、订单顺序加锁，再次限定归属。已取消直接返回持久化视图，首次取消读取锁后的数据库 UTC 时间并检查期限。
- 订单 CANCELLED 及首次取消时间、单张库存归还在一个 READ COMMITTED 事务共同提交；条件更新均要求影响 1 行，库存归还要求可售量小于总量。取消事务预算 8 秒，并不声称 HTTP 总耗时上限；锁冲突或超时映射为 409 REQUEST_IN_PROGRESS。依赖失败 503、内部失败 500，提示保留原请求，取消调用方以原订单 ID 查询或重试。
- 已关闭活动、售票已结束不影响活动开始前取消。首次取消过期无副作用，重复取消即使活动已开始仍返回同一取消时间且不二次归还库存。旧购票成功 Key 的历史响应不改写，新 Key 重购重新检查售票条件；经真实接口完成两次取消与第三次购票，保留两笔取消历史和一笔确认订单，V7 的可空有效标记唯一约束正常工作，无需改写旧迁移。
- 两项故障补充检查在真实更新取消状态后、真实归还库存后注入异常，真实 HTTP 500 后数据库保持确认状态、取消时间空、库存未变；历史购票响应保持可重放，移除故障后取消成功。不在正常配置中提供故障开关。
- 并发检查通过闩锁同时启动：两次取消返回相同持久化结果、只归还一次库存；取消与新 Key 购票竞争允许先限购拒绝或直接成功，再以同一新 Key 重试收敛，最终一笔取消加一笔确认，库存不变量成立。再次取消旧订单不能增加新确认订单占用的库存。
- 持有真实活动锁期间推进隔离夹具的活动时间，取消请求读取引用后等待锁；获锁后按更新后的活动时间拒绝取消，不信任请求到达时的时间或状态。该夹具不是正常运行编辑已发布活动的能力。
- 本步定向验证共新增 32 项；尚未把分次结果合并为一次完整回归，也未宣称完整三轮 C/I 或浏览器票务闭环通过。前端未修改，不重复无关组件检查。
- 接口契约、架构、运行说明与测试报告已同步，OpenAPI 为 15 个路径、18 个操作，JSON 与内部引用检查 PASS。无 .git，commit 标识仍为 NOT AVAILABLE。
- 最终全量门禁：mvn -B -ntp -f backend/pom.xml -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=m24-green，2026-12-11 22:21（Asia/Shanghai）完成。Surefire 227 项全部 PASS，0 失败／错误／跳过，本步新增 32 项；Java 格式、编译、打包通过。Failsafe 编排 1 项 PASS，内部真实 Chromium 登录回归 5 项全部 PASS，无跳过及不稳定重试，不重复计数。
- 最终证据：.local/evidence/m2.4/full-verify.log、reports/surefire/、reports/failsafe/；浏览器记录在 .local/evidence/m1.5/browser/m24-green/。本步前端未修改，登录回归不作为票务页面验收。
- M2.4 完成。下一小步 M2.5 票务页面与完整输入输出验证：先写活动列表、详情、购票 Key 复用、本人订单和取消交互测试，再逐步接入真实接口；完整 M2 里程碑及 M3 多轮竞争／恢复仍未完成。

## M2.5 票务页面及完整输入输出验证

日期：2026-12-11（Asia/Shanghai）。关联 PP-02—PP-07、PP-10—PP-12。按请求边界、用户交互、管理交互、真实浏览器的顺序逐步实施，后端业务代码及数据库迁移未改动。

| 小步 | Red 实际结果 | Green 实际结果 |
| --- | --- | --- |
| 票务请求层 | 12 项均因空骨架缺少请求／校验／错误行为失败 | 12 项 PASS |
| 活动、购票与本人订单组件 | 10 项均因缺少页面行为失败 | 10 项 PASS |
| 管理请求层与应用组合 | 4 项失败，缺少管理调用及页面挂载 | 前端当时 59 项 PASS |
| 管理组件 | 5 项失败，缺少草稿／票种／状态交互 | 5 项 PASS |
| 管理员专属应用挂载 | 组合 2 项中 1 项失败 | 与全部前端合计 65 项 PASS |
| 真实浏览器完整链路 | 票务 1 项因管理入口未挂载失败 | 接入后原登录 5 项通过，交易成功但结果容器缺少可定位的区域语义，票务 1 项失败 |
| 购票结果语义修复 | 组件新增断言先复现 1 项失败；未删除成功断言 | 改为具名 section，订单详情保持 article 语义并修正测试定位；前端 65 项及浏览器 6 项全部 PASS |

- 前端实际命令为 npm run test -- 对应文件、npm run test、npm run format、npm run build、npm run lint、npm run format:check。初次日志目录误建在 frontend 下导致重定向失败，未记为业务红灯；更正根证据目录后执行测试，空目录最后已移除。
- ticketing 请求层只访问固定同源 /api 路由，携带会话、不缓存、10 秒预算，每次写入重新获取 CSRF；购票只提交票种与调用方保留的 Key。JSON 按 unknown 校验，要求安全整数金额／库存／ID、合法 UTC 时间、允许状态及库存上下界。错误使用本地文案和受限请求 ID，不显示服务器任意内部文本。
- TicketingPanel 支持游客分页浏览、详情与销售状态，USER 购票、历史分页、本人订单详情及取消；ADMIN 不出现购票入口。显示整数分金额及北京时间，列表库存带观测含义，不作为成交保证。忙碌时禁止重复提交。
- 首次明确购票动作生成 UUID；不确定结果及处理中状态只允许保留原 Key 重试，明确成功或拒绝后由用户点击“发起新的购票”才清除意图。取消未确认保留同一订单 ID 重试，服务端返回后才显示成功。历史成交视图提示通过本人订单确认当前状态。
- App 以账号 ID 挂载私有组件，切换账号／退出销毁旧状态，卸载中止在途请求。意图只保留当前组件生命周期，不写浏览器持久存储、不跨刷新自动重发；刷新或退出后应先查询订单，运行说明明确边界。原认证单测隔离挂载子面板，保留全部原断言；新增组合测试独立覆盖真实子面板接入与账号切换，不用隔离桩冒充整页验证。
- AdminPanel 使用真实接口完成创建／编辑草稿、添加／编辑票种、发布及关闭；发布后配置冻结。表单明确北京时间并显式转 UTC，票价整数分及正库存。管理员写入结果未知时不直接重复创建，需显式刷新列表核对资源后再操作；无新增后端管理幂等承诺。
- 浏览器最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply -Pbrowser-e2e verify，整体引用 -Dtest=ApplicationSmokeTest、-Dbrowser.run-id=m25-final；沿用 JDK 21、Maven 缓存及 Docker 上下文。2026-12-11 22:48（Asia/Shanghai）BUILD SUCCESS。
- 本轮 Surefire 仅 ApplicationSmokeTest 1 项 PASS；Failsafe LoginBrowserIT 编排 1 项 PASS，内部六项真实 Chromium 全部 PASS（五项登录、一项完整票务），0 跳过／失败／不稳定重试。Java 格式、编译、打包通过。后端 227 项全量结果来自 M2.4，未在本轮重跑，不合并计数。
- 新票务用例经真实管理页面发布，验证草稿公开隐藏、发布冻结、用户购票、订单详情、取消、明确新意图重购且 Key 不同、另一用户无订单且访问原订单 404、关闭后禁购及关闭活动的旧订单仍可取消。最终两笔取消历史与库存归还均经真实接口核验；编排还直接读取隔离 MySQL，确认库存上下界、库存加确认订单等于总量、无重复有效订单。无网络拦截。
- 前端最终 65 项 PASS（新增 32 项），严格类型／生产构建／ESLint 零警告／Prettier 全部 PASS。实际查看票务完成桌面图与窄屏登录图，未发现横向溢出或主要内容遮挡；不宣称完整窄屏票务流程另跑过。
- 证据：.local/evidence/m2.5/ 各 red／green、frontend-green.log、build.log、lint.log、format-check.log、browser-red.log、browser-green.log、receipt-region-red.log、browser-final.log；本轮 JUnit 快照 reports/ 仅保存实际运行的启动冒烟与浏览器编排，避免混入旧报告。浏览器 JSON／日志／安全截图在 .local/evidence/m1.5/browser/m25-final/。
- 运行说明、接口现状、架构与阶段测试报告同步更新；后端 API 契约未变，OpenAPI 仍为 15 个路径、18 个操作。Git commit 仍 NOT AVAILABLE。
- M2.5 完成，M2 票务业务闭环退出检查通过。下一步 M3：按 Roadmap 先写 C01—C06、I01—I04 多请求竞争及故障恢复用例，分场景核验，不把基础两请求竞争或浏览器正常闭环替代完整多轮验收。

## M3.1 独立并发夹具与不变量检查

日期：2026-12-11（Asia/Shanghai）。关联 PP-06、PP-07、PP-11、PP-12。本步只增加测试支撑与文档，不修改生产代码、数据库迁移或交易锁序，不提前宣称公开 C/I 场景已验收。

- 先写 ConcurrentBatchTest 6 项及 LedgerProbeRulesTest 7 项，补最小可编译空骨架。Red 命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=ConcurrentBatchTest,LedgerProbeRulesTest；实际 13 项中 12 项断言失败，缺失重叠执行、失败传播、超时／中断及账本校验等行为。最小实现后同组 13 项全部 PASS。
- ConcurrentBatch 在虚拟线程中先等待全部就绪后统一放行，完成队列及时传播异常，结果保持提交顺序；整个批次共用一个单调时钟截止时间。预算为正、至多两分钟，空批次不得形成空通过。失败或超时取消剩余工作，最多等待两秒结束；收尾失败则明确拒绝继续稳定状态验收。主线程中断标志被保留；不使用 ExecutorService.close 的无界等待路径。单测用闩锁证明确有重叠，不用固定 sleep 猜测并发。
- LedgerProbe 的不可变快照逐票种校验库存边界、库存加确认订单等于总量，取消历史另计；全局重复有效持有组须为零。空账本与缺少指定票种必须失败。人工快照用于检查无法在保留唯一约束时直接构造的重复有效持有负例，不声称已经插入数据库重复有效订单。
- 新建 ConcurrentScenarioSupport：沿用 Testcontainers、真实 Spring Security 及 MySQL，每次场景创建新活动与两个票种，窗口相对数据库 UTC 时间。需要额外账号时调用原幂等合成用户服务，使用原 BCrypt 与角色约束；本步只生成两个额外独立用户，不是 200 用户验收。每个 PreparedUser 在批次前完成真实登录、当前身份确认和登录后 CSRF 准备，业务批次每动作只发一个业务 HTTP 请求。凭据、Cookie、CSRF、Key 不输出到证据。
- ConcurrentInfrastructureTest 4 项先在读取返回空快照的骨架上运行。Red 命令同前，整体引用 -Dtest=ConcurrentInfrastructureTest；实际 3 项断言失败、1 项因缺少预期行抛 NoSuchElementException。该骨架读取缺失不冒充生产交易缺陷。
- LedgerProbe 最小实现为独立 REQUIRES_NEW、只读 REPEATABLE READ、5 秒事务预算：先汇总票种与确认／取消订单计数，再查询重复确认组，两个读数来自同一一致性快照。查询是只读的，不改变交易锁序。
- 真实 HTTP 夹具核验两个活动、四个票种均有独立 ID；两个独立用户购买第一活动的不同票种，金额为真实票价、第二活动库存不变。真实购买后取消，确认取消历史不计有效占用。仅在隔离库显式扣库存而不建订单、或在取消后遗漏归还库存，读数与断言均能捕获不一致；不修改／移除数据库约束，不提供正常运行故障开关。
- 最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=ConcurrentBatchTest,LedgerProbeRulesTest,ConcurrentInfrastructureTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest，使用既有 JDK 21、Maven 缓存与 Docker 配置。2026-12-11 23:10（Asia/Shanghai）BUILD SUCCESS：34 项 PASS，0 失败／错误／跳过；新增 17 项，另含购票 12 项、取消 5 项既有事务回归。Java 格式、编译及打包通过。
- 证据：.local/evidence/m3.1/support-red.log、support-green.log、database-red.log、verify-green.log；reports/ 只保存本轮实际执行的五个测试类。没有重新运行全量后端、前端或浏览器，历史 227／65／6 不合并记为本轮结果。Git commit 仍 NOT AVAILABLE。
- 已同步架构、运行说明、Roadmap 与测试报告。M3.1 完成；下一小步 M3.2，依次执行 C01 的 50 库存／200 用户、C02 的同用户 20 个不同 Key、C03 的同用户同 Key 20 请求，再按既定顺序进入取消、恢复和三轮核验。

## M3.2 C01—C03 购票竞争

日期：2026-12-11（Asia/Shanghai）。关联 PP-04、PP-06、PP-07、PP-11、PP-12。严格依次新增 C01、运行通过，再新增 C02、运行通过，再新增 C03、运行通过，最后联合回归。生产交易、锁序、事务预算、迁移、接口和前端均未改变。

| 场景 | 首次执行结果 | 持久化核验 |
| --- | --- | --- |
| C01：50 库存、200 个独立用户各一次 | 50 个 201、150 个 409 OUT_OF_STOCK，无系统错误 | 50 笔确认订单，剩余 0；200 条幂等绑定、50 条成功；第二票种无占用 |
| C02：同用户、同票种、20 个不同 Key、库存 50 | 1 个 201、19 个 409 LIMIT_REACHED，无系统错误 | 仅一笔本人确认订单，剩余 49；20 条绑定、1 条成功 |
| C03：同用户、同票种、同 Key 20 请求、库存 50 | 1 个 201、19 个 200，实际处理中 0；批次后额外原 Key 重试 1 次 200 | 一笔订单、一条成功绑定、库存 49；全部成功响应及保存的历史 JSON 同结构、同订单 ID |

- 首轮命令均为 mvn -B -ntp -f backend/pom.xml spotless:apply test，先整体引用 -Dtest=PurchaseCompetitionTest（当时只有 C01），随后分别用完整方法选择器执行 c02TwentyDifferentKeysForOneUserCannotBypassActiveOrderLimit、c03TwentyIdenticalKeysConvergeOnOneDurableHistoricalReceipt。证据在 .local/evidence/m3.2/c01-first.log、c02-first.log、c03-first.log，分别为 1 项 PASS。
- 这些是已有业务实现的公开条件补充验收，不是新增业务逻辑的伪造 TDD 红灯；三项首轮直接通过，没有以修改生产逻辑或削弱断言制造成功。没有把认证失败、系统错误或其他冲突混作售罄／限购。
- C01 真实生成 200 个独立合成账号，BCrypt 与角色仍由原种子服务执行；各自 Cookie 会话、登录后 CSRF 及 /me 身份在统一起跑前准备，断言 200 个身份不同。仅输出每 50 人准备进度，不打印凭据、Cookie、CSRF 或 Key。200 个业务请求通过统一闩锁放行，HTTP 预算沿用 15 秒、批次预算 30 秒。全部响应完成后再查账本，不把预先登录时间算作购票延迟。
- C01 验证 50 个成功 ID 唯一并对应实际确认订单，成交金额和票种正确；最终联合检查进一步逐笔比对订单所属用户与请求参与者，并断言全库仅有 50 笔订单、无取消历史。失败请求保留绑定但不形成订单。第二票种库存仍 7、确认数 0，避免库存串用。
- C02 核对唯一实际订单的服务端用户、金额、票种和确认状态，库存 49；不同 Key 不绕过有效持有约束。C03 允许明确 REQUEST_IN_PROGRESS 后继续用原 Key 重试并要求全部收敛，但本次两次运行实际均为 0 个处理中响应，未伪称强制触发该路径。已有锁等待超时另见 M2.3。
- C03 每个成功响应与首次成交 JSON 结构一致，额外原 Key 重试返回 200，数据库仍仅一笔订单、一条 SUCCEEDED 绑定，success_order_id 与历史 success_body 均匹配原成交；金额仍由服务端确定。比较语义结构，不引入 JSON 属性顺序或空白字节承诺。
- 测试支撑增加场景结束后的已准备 HTTP 客户端关闭，减少下一场景累积连接及后台线程；资源回收不作为生产事务回滚或业务成功的替代证明。通过联合夹具测试复核，没有调整生产连接池或业务超时来规避验收。
- 最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=PurchaseCompetitionTest,ConcurrentInfrastructureTest,ConcurrentBatchTest,LedgerProbeRulesTest，沿用已确认 JDK 21、Maven 缓存与 Docker 上下文。2026-12-11 23:59（Asia/Shanghai）BUILD SUCCESS：20 项 PASS，0 失败／错误／跳过（新场景 3、夹具集成 4、执行工具 6、不变量规则 7）。Java 格式、编译、打包通过。
- 联合运行的 C01—C03 数量与首轮一致。每个场景只有初轮及联合两次执行，不替代 M3.5 的三轮 C01—C05 汇总。日志中的请求计数为测试业务动作，C03 批次后重试另计，不是正式 M4 运行指标；本轮不是 M5 压测。
- 证据：.local/evidence/m3.2/ 下四次执行日志、由实际日志提取的 results.json、仅复制本轮四个类的 reports/。没有重跑后端全量、前端或浏览器，历史结果不合并进本轮 20 项。Git commit 仍 NOT AVAILABLE。
- 已同步架构、运行说明、Roadmap 与测试报告。M3.2 完成；下一小步 M3.3：先验证 C04 同订单 20 次并发取消，再验证 C05 取消与重购竞争。完整 M3、独立进程恢复及三轮报告仍未完成。

## M3.3 C04—C05 取消与重购竞争

日期：2026-12-12（Asia/Shanghai）。关联 PP-05、PP-06、PP-07、PP-12。先新增 C04 并运行，再新增 C05 并运行，最后联合回归；只有测试源和文档变更，生产交易、锁序、事务预算、迁移、接口及前端保持原有实现。

| 场景 | 首轮真实响应 | 持久化核验 |
| --- | --- | --- |
| C04：同一确认订单并发取消 20 次 | 20 个 200，完整结果及首次取消时间相同 | 原确认数 1→0，保留一笔取消历史，库存 49→50，仅归还一张；对照票种仍 7 |
| C05：旧订单取消与同用户新 Key 购票并发 | 取消 200、新购票 201；原新 Key 后续重试 200 | 竞争结束时及最终均为一笔取消加一笔确认、库存 49，保留两个不同订单 ID |

- 首轮命令均使用 mvn -B -ntp -f backend/pom.xml spotless:apply test。首次整体引用 -Dtest=CancellationCompetitionTest（当时只有 C04），随后整体引用 -Dtest=CancellationCompetitionTest#c05CancellationRacingRepurchaseHasLegalCommittedStateAndSafeConvergence。日志分别为 .local/evidence/m3.3/c04-first.log、c05-first.log，各 1 项 PASS。
- 本步是已有生产实现的公开条件补充验收；新增测试后首轮直接通过，没有伪造业务红灯，没有修改生产逻辑或删弱有效断言。所有请求都经过真实会话、CSRF、HTTP 控制器及 MySQL 事务；不 Mock 核心交易或对外暴露故障入口。
- C04 在真实购票后确认库存 49、有效订单 1，再通过统一闩锁放行 20 个同订单取消请求。每个完整 JSON 与同一持久化结果一致，取消时间不早于创建时间，并与数据库 UTC 取消时间完全一致。数据库仅一笔 CANCELLED 历史、确认数零、库存 50。批次后再取消一次及重放旧购票 Key，分别保留原取消结果与原 CONFIRMED 成交响应，账本不再变化。
- C05 同时放行旧订单取消与新 Key 购票；取消须 200，新购票只接受 201 或 409 LIMIT_REACHED。在任何重试前读取只读账本，若购票已成功则必须取消历史 1、有效订单 1、库存 49、两笔订单；若先限购拒绝则必须取消历史 1、有效订单零、库存 50、仅旧订单。参数绑定总数须为 2，成功数随合法结果为 2 或 1，不能把后续重试后的状态用来掩盖中间账实不符。
- 使用同一新 Key 再次请求：此前已成交须重放 200，此前限购拒绝须首次成交 201；新订单的用户、票种、整数分金额及确认状态须匹配实际持久化记录。最终两笔历史保留、取消 1／确认 1、库存 49。再取消旧订单仍返回首次取消结果，旧购票 Key 仍重放原历史成交，不能退还新订单占用库存或新增第三笔订单。
- C05 首轮和联合运行都实际观察取消后新购票直接成功，没有宣称强制触发限购先序分支。请求标记只统计竞态批次（C04 为 20，C05 为 2），不包含前置购票及批次后核验／重试。各阶段同时检查第二票种无占用，快照校验库存边界、库存加确认订单等于总量及无重复有效持有。
- 最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=CancellationCompetitionTest,OrderCancellationConsistencyTest,ConcurrentBatchTest,LedgerProbeRulesTest，沿用已确认的 JDK 21、Maven 缓存及 Docker 配置。2026-12-12 00:26（Asia/Shanghai）BUILD SUCCESS：20 项 PASS，0 失败／错误／跳过（新增场景 2、原取消原子性回归 5、批次工具 6、不变量规则 7）。Java 格式、编译、打包通过。
- 最终两类竞争结果与首轮一致。证据为 .local/evidence/m3.3/ 下 c04-first.log、c05-first.log、verify-green.log、从实际通过日志提取的 results.json 和本轮四个类的 reports/。初轮与联合分开保存，不将多个执行相加称为一轮，不把各两次执行算成统一三轮。
- 本轮未重跑后端全量、前端或浏览器，历史结果不合并计数；这些正确性结果不是 M4 运行指标或 M5 性能报告。Git commit 仍 NOT AVAILABLE。
- 已同步架构、运行说明、Roadmap 和测试报告。M3.3 完成；下一小步 M3.4，逐项验证 C06 与 I01—I04，包含失败回滚、参数冲突、取消后旧 Key、响应丢失及独立进程重启恢复。统一三轮 C01—C05 仍待 M3.5。

## M3.4 C06 与 I01—I04 故障和幂等恢复

日期：2026-12-12（Asia/Shanghai）。关联 PP-04—PP-07、PP-11、PP-12。逐步新增 C06、I01—I03、独立 JVM 的 I04，分别执行后进行联合回归。生产代码、交易锁序、事务预算、幂等保留策略、迁移、接口及前端未改变。

| 场景 | 实际结果及核验 |
| --- | --- |
| C06 | Spy 先真实扣库存，再在订单创建前抛异常，HTTP 500 安全错误；库存恢复 50、订单零、绑定 BOUND、成功 JSON 及关联订单为空；换票种 409，解除故障后原 Key 首次 201 再重放 200，最终只扣一次 |
| I01（两项） | 首次成功及首次合法参数但票种不存在的 404 后，同 Key 换票种均 409；规范化票种与用户绑定保持不变，原参数分别重放 200 或重新判定 404，库存不变 |
| I02 | 通过真实取消 API 归还库存，旧 Key 重放历史 CONFIRMED 响应不再购买；新 Key 成交保留取消历史，再重放旧 Key 仍不改变账本 |
| I03 | 丢弃已完成的真实 HTTP 返回值，先核对数据库已提交订单及历史 JSON，再原 Key 重试 200，订单 ID 与保存结果一致，库存不再扣减 |
| I04 | 正式主类首个独立 JVM 成交确认后被强制结束，同一 MySQL 容器保持运行；不同 PID 的新 JVM 不初始化，原 Cookie 恢复本人身份与角色，原 Key 重放 200、换参数 409；库存 49、订单一笔且 ID 不变 |

- 新增测试后首轮均直接通过，属于已有业务行为的补充验收；没有伪造业务缺陷红灯，也没有删除断言或扩大可接受错误。C06 的预期异常响应不等于 JUnit 红灯，不在正常配置提供故障头或故障入口。
- 首轮命令使用 mvn -B -ntp -f backend/pom.xml spotless:apply test，依次整体引用 -Dtest=IdempotencyRecoveryTest（仅 C06，1 项 PASS）、-Dtest=IdempotencyRecoveryTest（补齐 I01—I03 后 5 项 PASS）、-Dtest=PurchaseProcessRestartTest（1 项 PASS）。日志为 .local/evidence/m3.4/c06-first.log、recovery-first.log、process-first.log，分次记录不合并为一次测试。
- C06 在真实同一事务连接中执行库存更新再抛错，经正常认证 HTTP 回收安全错误，真实 MySQL 验证没有订单或成功响应遗留；独立参数绑定保留，业务参数冲突仍拒绝。恢复后原意图仅创建一个订单，保存的成功 JSON 与历史响应匹配，对照票种库存不变。
- I01 同时检查成功后和业务拒绝后的规范参数绑定，拒绝后不缓存错误但不能静默换票种；I02 取消使用真实接口并保留历史，不以直接修改订单夹具冒充取消能力。
- I03 丢弃的是已经完整完成的 HTTP 返回值，不使用原返回体辅助客户端恢复，而从持久化行核对原 Key 的后续返回；不宣称注入了 TCP 中断、断网或提交时连接故障。
- 新增测试专属 ApplicationChild，通过当前编译主类目录与依赖 JAR 启动正式 PulsePassApplication，排除项目 test-classes，子进程不装配测试控制器或 Mockito Spy。无需测试前已有打包 JAR；地址和测试凭据只经环境传递，参数文件不含凭据，正式日志归档前脱敏。进程仅绑定本地随机端口，以实际 HTTP 与首轮种子活动就绪有界轮询，保留 45 秒启动边界与整体测试预算。
- I04 首个进程通过正式 seed 模式初始化三个基础账号与演示活动，使用真实登录、CSRF 及购票完成已提交成功；父测试检查成功行后仅强制终止自己启动的该 JVM，并确认退出。容器不重启、不清库。第二 JVM 不启用 seed，PID 不同，原 Cookie 恢复 demo-user-1 的 USER 身份，用户 ID 与订单归属一致，原 Key 重放完整成交并拒绝换参数。前后只读账本及成功 JSON 一致，所有子进程最终有界回收。
- 该 I04 为成交后强制退出恢复，不是提交期间故障；此前 PurchaseRestartTest 的同 JVM 上下文重建仍保留为独立回归，不混称为同一种证据。没有操作个人开发数据库、终止已有服务或批量清理容器。
- 最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=IdempotencyRecoveryTest,PurchaseProcessRestartTest,PurchaseConsistencyTest,PurchaseRestartTest,LedgerProbeRulesTest，沿用已确认 JDK 21、缓存与 Docker 设置。2026-12-12 02:05（Asia/Shanghai）BUILD SUCCESS：26 项 PASS，0 失败／错误／跳过（新增恢复 6、原购票一致性 12、原上下文重启 1、不变量规则 7），Java 格式、编译、打包通过。
- 联合运行再次复核独立进程的身份、角色和归属、原历史重放及参数拒绝。证据：.local/evidence/m3.4/ 各初轮日志、verify-green.log、从实际通过日志提取的 results.json；reports/ 只保存本轮实际执行的五类 JUnit 文本，process/ 仅归档与初轮及联合 PID 对应的脱敏 first.log、second.log、result.json，不复制 Java 参数文件或凭据。
- 本轮未重跑全量后端、前端或浏览器，历史结果不合并计数；未执行三轮 C01—C05、性能压测、运营 Agent 或独立交付审验。Git commit 仍 NOT AVAILABLE。
- 已同步架构、运行说明、Roadmap 和测试报告。M3.4 完成，下一小步 M3.5：C01—C05 在隔离数据上统一三轮执行，逐轮核对持久化不变量并汇总 C/I 证据。完整 M3 尚未完成。

## M3.5 三轮核验与报告

日期：2026-12-12（Asia/Shanghai）。关联 PP-04—PP-07、PP-11、PP-12。范围仅为既有 C01—C05 的统一三轮执行、证据核对及报告，不修改生产代码、测试业务断言、事务、锁序、迁移、API 或前端。

- Red：不适用；既有行为的补充验收与文档任务，无新增业务逻辑或待修缺陷，不制造红灯。保留原断言，未删除、跳过或放宽失败条件。
- Green：三次独立运行 mvn -B -ntp -Dmaven.repo.local=C:\Users\gank\.m2\repository -f backend/pom.xml verify，整体引用 -Dtest=PurchaseCompetitionTest,CancellationCompetitionTest。使用已确认 Java 21、Maven 缓存和 Docker；每轮成功后先复制两个类的 TXT/XML 再开始下一轮。完成时间分别 02:11:12、02:13:55、02:17:03 +08:00，每轮 5 PASS、0 失败／错误／跳过，BUILD SUCCESS；Java 格式、编译与打包通过。
- 每轮 C01：200 用户 50 成交／150 售罄、库存 0；C02：20 不同 Key 1 成交／19 限购、库存 49；C03：20 同 Key 1 成交／19 重放、额外重试 1 次、库存 49。C04：20 次相同取消结果、库存 49→50；C05：取消 200、重购 201、原新 Key 重试 200，竞争结束及收敛后均一笔确认加一笔取消、库存 49。对照票种、历史与唯一有效持有全部通过持久化断言。
- 实际执行 python .local/evidence/m3.5/extract-results.py：PASS。它读取三轮日志与归档 JUnit XML，核对恰好五个预期方法、无失败跳过、每个场景标记一次、业务计数约束及六个不同 MySQL 容器，生成 results.json。三轮共 15 次场景执行，竞态批次业务请求 786 次，排除认证、准备、前置购票、查询与批次后重试。
- C03 三轮均未触发 REQUEST_IN_PROGRESS，C05 三轮均观察到取消先完成的顺序，未声称强制覆盖另一顺序。C06、I01—I04 引用 M3.4 的 02:05:01 联合结果 26 PASS，本步未重跑，不合并计数。I03 为丢弃完成响应，I04 为确认成交后独立 JVM 强制退出恢复，模拟边界保持原记录。
- 证据：.local/evidence/m3.5/round-1—round-3/verify.log、各轮 reports/、results.json；报告为 docs/concurrency-report.md。阶段门禁与复现同步至架构、Roadmap、测试报告及运行说明。
- 本步全量后端、前端、浏览器 NOT RUN（无相关代码变化，保留历史范围）；运营 Agent、三档性能及完整交付审验 NOT RUN。Git 起始与最终 commit：NOT AVAILABLE，当前无 .git。M3.5 及 M3 里程碑完成，下一小步 M4.1 指标口径与真实采集，先测试再最小实现。

## M4.1 购票指标口径、真实采集与关联日志

日期：2026-12-12（Asia/Shanghai）。关联 PP-08、PP-12。按计数规则 → HTTP 采集 → 有限原因 → 日志关联逐行为推进；没有提前建立诊断接口、监控页或 Agent。采用 README 允许的等效轻量指标方案，本步不增加 Micrometer／Actuator 依赖；设计决策、边界和指标单位同步至架构 7.1 与 docs/metrics.md。

| 小步 | 实际 Red | 最小实现与 Green | 遗留边界 |
| --- | --- | --- | --- |
| 计数与耗时规则 | counters-red.log：6 项全失败，骨架没有时间、请求、结果或耗时 | PurchaseMetrics 保存有界累计状态、单调时钟耗时及一致性快照；counters-green.log：6 PASS | 仅单元规则，尚未接入真实 HTTP |
| 真实 HTTP 采集 | http-red.log：5 项全失败，真实业务执行后采集数仍为零 | MVC 参数解析前开始、请求完成后分类；原异常处理器通过服务端属性传递处理中状态；http-green.log：共 11 PASS | 无公开指标查询入口 |
| 有限拒绝原因 | reasons-red.log：13 项中两项失败，原因映射为空 | 七种固定类别，非法输入合并、未知文本归 OTHER；解析及活动规则错误传递真实业务码；reasons-green.log：13 PASS | 不按用户、订单、Key 或任意消息扩展标签 |
| 请求 ID 与完成日志 | logging-red.log：新增一项因成功响应没有请求 ID 失败 | 为每次购票生成应用 ID，记录固定键值完成日志；首次 logging-green.log 的 15 项中 6 项失败，既有断言发现错误头与正文 ID 不一致 | 失败如实保留，不放宽契约 |
| 统一 ID 后回归 | 使用上一轮已复现的六项失败 | 异常处理复用本次请求的服务端 ID；logging-fixed-green.log：15 PASS，其中包含扩充原重启用例 | 重启断言为已存在采集行为的补充验收，无伪造新增业务红灯 |

各红绿命令均为 mvn -B -ntp -f backend/pom.xml spotless:apply test，实际附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。选择器依次为整体引用的 -Dtest=PurchaseMetricsTest、-Dtest=PurchaseMetricsHttpTest、-Dtest=PurchaseMetricsTest,PurchaseMetricsHttpTest；日志红灯仅选 PurchaseMetricsHttpTest 的 completedPurchaseLogsCorrelateApplicationIdsWithoutLoggingCredentialsOrKeys 方法；日志联合与修复后联合选择 PurchaseMetricsTest,PurchaseMetricsHttpTest,PurchaseRestartTest。沿用已确认 JDK 21 和 Docker 配置；所有数据库均为新建 Testcontainers mysql:8.4.7。

新增单元 7 项，覆盖空窗口、完成成功率及重放、处理中／在途排除、耗时与重复完成、重建清零、有限标签和 200 次并发快照平衡。新增真实 HTTP 集成 7 项，覆盖成交／重放／拒绝计数与持久化结果、安全拒绝不计入但参数错误计入、真实扣库存后异常回滚、503／处理中分类、拒绝原因、实际返回 ID 对应日志及秘密不输出、闩锁控制的在途请求。扩充已有 PurchaseRestartTest：第一个上下文记录一笔新订单，关闭后第二个上下文计数为零；原会话与 Key 恢复后只增加重放和参数拒绝，持久化订单仍一笔。

本步依赖失败与繁忙分类由测试专属异常触发，不是关闭数据库的实测；库存回滚先执行真实写入再抛异常。重启口径补充验证是两次应用上下文，不是两个独立 JVM。M3.4 的进程证据保持历史范围，本步不冒称重跑 I04。延迟为服务内边界的累计样本数、毫秒总和及最大值，没有生成 P95，也没有新增健康／连接池假数据。

最终受影响回归：mvn -B -ntp -f backend/pom.xml verify，整体引用 -Dtest=PurchaseMetricsTest,PurchaseMetricsHttpTest,PurchaseHttpTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,PurchaseRestartTest,PurchaseCompetitionTest,CancellationCompetitionTest,IdempotencyRecoveryTest,LedgerProbeRulesTest，仍附加上述 Maven 缓存参数。2026-12-12 **03:20:31 +08:00** BUILD SUCCESS，**59 PASS**、0 失败／错误／跳过；新增测试 14 项，扩充原重启用例但不重复计为新增项。Java 格式、编译、打包通过。C01—C06、I01—I03 本轮再次核验持久化不变量；C05 实际观察取消先完成，未声称强制覆盖另一顺序。

本轮仅归档上述十个类的 TXT/XML 至 .local/evidence/m4.1/reports/。执行 python .local/evidence/m4.1/extract-results.py：PASS，核对各次红绿失败数、最终归档报告、59 项总数及场景标记，输出 results.json；各次运行分开记录，不合并历史或红绿执行数。成功／重放新增 X-Request-Id 已同步 API 与 OpenAPI；JSON、内部引用及相应响应头定义检查 PASS。

生产变更仅为采集器、MVC 采集与日志、异常处理的内部属性及统一 ID；数据库迁移、核心事务、锁序、幂等策略、安全授权和前端没有修改。全量后端、前端、浏览器、独立 JVM 恢复、三档性能本步 NOT RUN，历史证据不合并。起始与最终 commit：NOT AVAILABLE（当前无 .git）。M4.1 完成，下一小步 M4.2：先测试真实健康、数据库与连接池的可用／不可用状态，再按序接入管理员诊断、订单聚合及监控页。M4 整体尚未完成。

## M4.2 首个小步：真实运行诊断与管理员读取

日期：2026-12-12（Asia/Shanghai）。关联 PP-08、PP-12，以及既有 PP-01 权限边界。范围是应用存活状态、实际数据库访问链路、Hikari 快照及管理员读取购票指标，不提前实现订单聚合、监控页或 Agent。

| 小步 | Red 与真实原因 | 已执行的 Green／回归 |
| --- | --- | --- |
| 健康与池可用性规则 | runtime-red.log：9 项全失败，骨架只有 UNKNOWN 和未实现原因 | runtime-green.log：9 PASS；实际存活状态、连接校验、不可用原因与 null 读数实现后通过 |
| 真实 MySQL 与最初预算方案 | runtime-db-red.log：4 项中配置断言失败，原获取预算为 30000 毫秒；真实借用、等待、耗尽与关闭检查已通过 | runtime-db-green.log：13 PASS；最初尝试全局获取／校验改为 2000／1000 毫秒，随后因交易回归风险撤回，见下文 |
| 管理员诊断 HTTP | diagnostics-http-red.log：3 项中两项因真实 ADMIN 请求得到 404 失败；已有权限拦截一项通过 | diagnostics-http-green.log：16 PASS；实际诊断快照、no-store、权限先拦截、退化状态 null 序列化通过 |
| 首轮全量暴露回归 | full-first-fail.log：285 项，1 FAIL、0 错误／跳过；C01 并发客户端读取截断 JSON，批次日志存在系统失败，不能认定 50／150 验收通过 | 保留 first-full-reports/ 中 C01 TXT/XML；其他结果不掩盖该失败，原 P0 断言未修改 |
| 独立探测预算 | probe-budget-red.log：11 项中新增两项失败，慢获取及忽略中断的驱动仍返回 UP，没有按探测期限停止等待 | 为探测增加独立默认 1500 毫秒等待、一个执行线程和一个队列位置，超时取消及移除排队任务，不增加无界线程或队列 |
| 保留交易预算并真实验证截止 | shared-pool-budget-red.log：5 项中两项失败，共享池仍为 2000 毫秒且探测等待满私有池的 5 秒，超过 3 秒验收上限 | 删除本步新增的全局超时覆盖，恢复原框架默认获取 30000／校验 5000 毫秒；原配置方案断言替换为保留共享池预算及独立诊断截止的隔离断言，未放宽业务规则 |
| 修正后联合门禁 | 使用上述失败测试与原 C01—C03 | isolated-probe-green.log：2026-12-12 07:52:51 +08:00，22 PASS、0 失败／错误／跳过；C01 为 50 成交／150 售罄／系统错误零，C02 为 1 成交／19 限购，C03 为 1 成交／19 重放 |

规则测试使用 Maven spotless:apply test，整体引用 -Dtest=RuntimeDiagnosticsTest；真实 MySQL 使用 -Dtest=RuntimeDiagnosticsIntegrationTest；HTTP 红灯使用 -Dtest=DiagnosticsHttpTest。初轮联合使用 RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,DiagnosticsHttpTest，修正后联合再加入 PurchaseCompetitionTest，并运行 spotless:apply verify。实际命令统一使用 mvn -B -ntp -f backend/pom.xml，加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，沿用已确认 JDK 21 与 Docker 配置。

最终新增测试 19 项：单元 11、真实 MySQL 5、HTTP 3。实际等待、耗尽、关闭仅操作测试自己创建的私有 Hikari 池，未停止个人数据库；长获取预算检查以私有池 5000 毫秒等待证明诊断仍独立返回。单元边界特意模拟忽略中断的驱动，确认不会持续启动更多底层获取。HTTP 的 DOWN／null 返回使用采集边界替身检查序列化，不宣称通过 HTTP 注入真实数据库服务器停机。

运行实现为 RuntimeDiagnostics、DiagnosticsController；GET /api/admin/diagnostics 复用原 ADMIN 路由过滤，未登录 401、USER 403，并验证拒绝时探测未执行。返回 no-store、各部分独立采集时间、真实购票累计指标及窗口／单位／重放口径；P95 明确不可用。API、OpenAPI、指标与架构已同步；静态检查确认 JSON、内部引用及可用性契约。主数据源配置已恢复原样，事务锁序、幂等、安全授权、迁移和前端没有改变。

首轮全量命令为不带 -Dtest 筛选的 Maven verify，2026-12-12 07:47:41 +08:00 结束为 FAIL；失败结果明确保留，不重命名为通过。修正后执行同一完整后端命令，2026-12-12 **08:03:23 +08:00** BUILD SUCCESS：**40 组、288 项 PASS**，0 失败／错误／跳过，Java 格式、编译、打包通过。该完整后端结果不包含浏览器，不累加初轮或定向测试次数。

最终全量再次验证 C01—C06、I01—I04：C01 50 成交／150 售罄、库存 0、系统错误零；C02 与 C03 各唯一新确认订单、库存 49；C04 一次归还；C05 合法竞争及安全收敛；C06 回滚、I01 参数绑定、I02 取消历史、I03 丢弃完成响应均通过。I04 本轮首 JVM PID 38036、第二 PID 33432，原进程已结束、新进程恢复原身份／角色／会话／Key，库存 49、订单一笔、换参数 409，不以同 JVM 重建冒充独立进程恢复。

实际执行 python .local/evidence/m4.2/extract-results.py：PASS。核对逐轮红绿失败数、本轮 40 个 JUnit 类及 288 项、场景标记和当前独立进程 PID；复制本轮 TXT/XML 至 reports/，只归档匹配该 PID 的脱敏进程日志及结果至 process/，不复制参数文件或凭据；输出 results.json。首轮失败的 full-first-fail.log 与 first-full-reports/ 持续保留。OpenAPI JSON、内部引用、可用性定义及文档链接检查通过；不将静态检查误称为完整 Schema 验证。

前端、浏览器及性能本步 NOT RUN。Git commit 为 NOT AVAILABLE（当前无 .git）。M4.2 首个小步完成，下一行为为持久化订单／库存聚合：先测试真实一致性快照及过滤，再实现最小查询；之后进入监控页与对应端到端验证。M4.2 整体、Agent 与完整交付门禁尚未完成。

## M4.2 第二个小步：持久化订单与库存聚合

日期：2026-12-12（Asia/Shanghai）。关联 PP-08、PP-12、PP-05 的历史记录语义。按筛选规则 → 真实数据库聚合／一致性快照 → 管理员 HTTP 依次推进。统计单位为票种，包含草稿、发布、关闭活动的现存票种，汇总覆盖全部筛选结果；未引入收入、时间窗口、用户查询或监控页面。业务口径与设计同步至 API 第 9 节、架构 7.3、指标及运行说明。

| 小步 | Red：命令选择器与原因 | Green：已执行结果 |
| --- | --- | --- |
| 筛选与分页 | StatisticsQueryTest：8 项中 6 FAIL；骨架缺少正 ID、分页范围和 long 偏移 | 校验正 BIGINT、页码及 1—100 页长，long 乘法；query-green.log：8 PASS |
| 持久化聚合 | OrderStatisticsIntegrationTest：5 项中 4 FAIL；骨架没有真实计数／行，也没有只读 RR 事务；空库断言已巧合满足 | 预定义参数 SQL、真实库存与状态计数、全筛选汇总及稳定分页，共用只读 RR；database-green.log：与筛选共 13 PASS |
| HTTP 与失败边界 | OrderStatisticsHttpTest：21 项中 20 FAIL，ADMIN 得到 404；已有 401／403 拦截直接通过 | 接入 GET /api/admin/order-statistics，四参数白名单及重复／非法输入拒绝，安全错误与 no-store；http-green.log：新增三类测试共 34 PASS |

红灯命令均使用 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用上述单类 -Dtest 参数；绿灯选择器依次为 StatisticsQueryTest、StatisticsQueryTest,OrderStatisticsIntegrationTest、StatisticsQueryTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest，后两组执行 spotless:apply verify。实际附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，使用已确认 Java 21 及 Docker。红灯都为预期断言失败，0 环境错误／跳过，没有用依赖或编译失败代替业务红灯。

新增测试 34 项：筛选单元 8、真实 MySQL 集成 5、真实认证 HTTP 21（含 16 类非法／未知输入）。真实 HTTP 完成购票、旧 Key 重放、取消、新 Key 重购，聚合保留确认与取消各一笔且不因重放增单。跨页与超页均保留全部筛选汇总；草稿及关闭票种在管理员统计中可见，交集无匹配返回真实空集合；库存账实不符只在私有测试库构造，查询原样报告且不修复。

快照测试先执行真实汇总，再用仓储 Spy 的闩锁暂停；另一线程通过正常 HTTP 购票并提交。继续分页后，旧结果仍为库存 3、确认 0，下一次读取才为库存 2、确认 1，同时核验 Spring 事务只读与 REPEATABLE READ 属性。Spy 不替换库存、订单或提交结果。HTTP 依赖异常与页读取异常通过边界注入验证 503／500、不泄漏连接信息、不返回部分汇总或默认零，不声称实际关闭了数据库服务器。

最终定向命令：mvn -B -ntp -f backend/pom.xml verify，整体引用 -Dtest=StatisticsQueryTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,DiagnosticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,OrderQueryHttpTest，附加上述 Maven 缓存参数。2026-12-12 **08:22:03 +08:00** BUILD SUCCESS，**9 组、80 PASS**，0 失败／错误／跳过；其中新增 34、已有回归 46，Java 格式检查、编译及打包通过。各次红绿结果不累加为本轮总数，上一步全量 288 项保留历史范围。

证据：.local/evidence/m4.2-statistics/ 下 query-red／green.log、database-red／green.log、http-red／green.log、verify-green.log；reports/ 只保存本轮九个类的 TXT/XML。实际执行 extract-results.py：PASS，核对每次失败数、最终 80 项及快照用例，生成 results.json。API 与 OpenAPI 新增统计字段、参数和错误 Schema，静态检查 JSON、内部引用、字段与文档链接；不声称运行完整 Schema 验证器。

源代码只增加统计 DTO、筛选规则、只读仓储／事务服务、管理员控制器及 diagnostics 包的安全异常处理，不修改既有交易锁序、幂等、共享池配置、迁移或前端。全量后端、前端、浏览器、性能本步 NOT RUN；当前改变仅为新增只读查询和包内错误映射，定向回归已覆盖相关交易、诊断及本人订单，无未解释失败。Git commit：NOT AVAILABLE（当前无 .git）。后端统计完成，下一小步为监控页组件、请求交互与真实浏览器端到端；M4.2 整体及 Agent 阶段尚未完成。

## M4.2 第三个小步：管理员运行监控页

日期：2026-12-12（Asia/Shanghai）。关联 PP-08、PP-10、PP-12。先请求层、再展示与交互、再账号组合、最后真实浏览器。只修改前端与测试／文档，不更改后端业务、事务、锁序、幂等、迁移或授权。

| 小步 | 实际 Red | Green 与边界 |
| --- | --- | --- |
| 请求层 | api-red.log：22／22 FAIL，骨架尚未实现；首次日志目录误定位导致命令未运行，记 NOT RUN，修正后才产生有效红灯 | 固定同源只读路径、Cookie、no-store、10 秒预算和取消；unknown 响应、安全整数、窗口、计数关系、成功率与有限类别校验；api-green.log：22 PASS |
| 监控组件 | component-red.log：12／12 FAIL，骨架无读数或交互 | 健康／池／累计指标／持久化统计分区，单位和时间、真实空值、加载、部分失败、筛选分页、401／403 清空、取消与库存异常提示；component-green.log：12 PASS |
| 筛选上下文与账号组合 | composition-red.log：18 项中 4 FAIL，已应用条件缺失、监控未挂载及缺少退出／身份重查组合 | 明确已应用筛选、可信 ADMIN 挂载及按账号销毁、身份失效重查；完整前端初轮 105 PASS，既有断言全部保留 |

Red 与组件绿灯在 frontend 下运行 npm run test 并筛选对应测试文件；初轮完整执行 npm run test。新增请求 22、组件 13、组合 5，共 40 项，原 65 项仍通过。边界替身仅模拟前端外部请求，生产读取真实诊断与聚合接口，不导入测试夹具；不从默认零值、异常消息或浏览器存储伪造监控数据。

格式化仅处理本步相关文件。npm run build、npm run lint、npm run format:check 通过，新增浏览器断言也定向 lint 通过。首次并行最终检查时，两个 Vitest fork 启动超时，frontend-final.log 当时不完整，不能记 PASS；原输出和 JSON 分别另存 frontend-concurrent-fail.log、vitest-concurrent-fail.json。资源密集检查结束后执行 npx --no-install vitest run --maxWorkers=2 --reporter=verbose --reporter=json，outputFile 为 ../.local/evidence/m4.2-monitoring/vitest-results.json，2026-12-12 09:02 完整 **105 PASS**、0 失败／待执行，输出在新的 frontend-final.log。没有删除断言、跳过用例、扩大业务等待时间或把基础设施错误追认为业务红灯。

浏览器新增一个只读监控场景，旧票务完整链路只增加监控核验并保留全部原断言，不新增活动／订单以改变原夹具前提。实际执行 Maven browser-e2e verify，选择 -Dtest=ApplicationSmokeTest，三次标识依次 m42-monitor-first、m42-monitor-final、m42-monitor-complete；第二次增加手工刷新及同一响应采集时间核验，第三次补有真实订单数据的窄屏表格滚动。各轮七项均直接通过，属于实现后的端到端补充验证，没有伪造浏览器业务红灯；不将重复运行累加成新场景数。

最终完整命令为 mvn -B -ntp -f backend/pom.xml verify -Pbrowser-e2e，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，整体引用 -Dtest=ApplicationSmokeTest、-Dbrowser.run-id=m42-monitor-complete，沿用既有 JDK 21 和 Docker。2026-12-12 **09:08:37 +08:00** BUILD SUCCESS：Surefire 启动冒烟 1 PASS，Failsafe 编排 1 PASS，内部 **7 项真实 Chromium PASS**，0 失败／跳过／不稳定重试；不重复计数，不声称本轮重跑完整后端。

真实浏览器核对页面本次诊断／统计响应、ID 筛选与空集合、手工刷新、采集时间、退出清除和 USER API 403。原完整票务流程产生两笔取消历史，最终监控显示新订单成功 2、确认 0、取消历史 2、库存 3，与实际聚合响应一致。真实请求不被监控或交易路由替身拦截；页面显示的均值与累计平均速率不作为 M5 性能数据。包装器结束再次核验真实库存与唯一有效持有不变量。

已目视检查首轮桌面取消后截图、首轮窄屏空统计截图及最终含票种行的 monitoring-mobile-with-orders.png；最终自动验证 390 像素页面无横向溢出、表格在卡片内滚动。网络错误、不可用池、零分母、部分失败及迟到响应由请求／组件替身验证，未声称注入浏览器数据库停机、网络中断或完整异常环境。

证据在 .local/evidence/m4.2-monitoring/，最终浏览器 JSON／图片在 .local/evidence/m1.5/browser/m42-monitor-complete/。执行 extract-results.py：PASS，核对 105 前端逐项、40 新增、7 浏览器、单独的 Java 冒烟／编排 XML，复制本轮报告并生成 results.json；不混入旧报告。API 说明、架构 7.4、指标、运行和 Roadmap 已更新。Agent、P95／三档性能、完整交付审验本步 NOT RUN，后端全量 288／定向 80 项保留各自历史记录。Git commit 为 NOT AVAILABLE（当前无 .git）。M4.2 完成，下一小步 M4.3：先测试五类只读工具的白名单、参数与授权边界，再接入模型适配器契约；M4 整体尚未完成。

## M4.3 第一组小步：五类只读工具目录与授权执行

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-08、PP-12。按目录契约 → 授权执行 → 真实会话集成顺序推进，不实现模型适配器或编排。

目录先写 27 项测试与最小骨架，catalog-red.log 在 09:17:35 记录 27 项断言失败；实现五个精确工具名、封闭 Schema、严格 JSON 解析、正 BIGINT 筛选及防御性复制，catalog-green.log 在 09:18:56 记录 27 PASS。拒绝重复键、未知键、非对象、尾随 JSON、浮点／字符串 ID、非正数、溢出及超长参数。

授权执行器先写 13 项测试及抛出 UnsupportedOperationException 的最小骨架，executor-red.log 在 09:23:22 记录 6 断言失败、7 行为未实现异常，均源于骨架尚未执行工具，并非环境或编译失败。实现后首轮 40 项中 39 PASS、1 ERROR：时间被默认 Jackson 转为数字，日期解析断言失败；原始输出保留 executor-first-fail.log。执行器复制配置并关闭日期数字序列化，未更改断言或全局 ObjectMapper。

执行器先校验当前 SecurityContext 的已认证 AccountPrincipal、ADMIN 角色与 ROLE_ADMIN 权限，再校验工具与参数。拒绝匿名、普通用户、通用伪管理员、角色权限不匹配及未认证身份，不调用任何读取服务。工具仅依赖真实只读诊断／指标／统计服务；统计固定第一页 20 条，汇总仍覆盖全部匹配；健康 DOWN、池不可用及未知值保留原状。执行失败仅返回安全错误码与 null data，不泄漏异常、不返回部分成功。综合工具保留独立采集时间；completedAt 不冒充 observedAt 或证据时间。

新增真实 HTTP／MySQL 集成 2 项，是实现后的补充集成验证，不追认为业务红灯：src/test 探针故意使用普通 authenticated 路径以验证服务端执行器自身授权，USER 带伪 ADMIN／userId 请求返回 403，工具服务调用次数为零；匿名返回 401。ADMIN 登录后执行五个工具，真实购票后的确认 1／可售 2 与 MySQL 一致，读取后账本保持一笔订单及库存不变量。探针不进入生产代码，不表示 Agent chat API 已完成。

红灯命令：mvn -B -ntp -f backend/pom.xml spotless:apply test，分别整体引用 -Dtest=ToolCatalogTest 与 -Dtest=ReadOnlyToolExecutorTest；首次实现回归为 -Dtest=ToolCatalogTest,ReadOnlyToolExecutorTest。最终执行 spotless:apply verify，选择 ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,DiagnosticsHttpTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest；附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21、Docker Desktop Linux，数据库仅为 Testcontainers 私有 MySQL 8.4.7。

最终 verify-green.log：2026-12-12 **09:27:04 +08:00 BUILD SUCCESS，8 组、87 PASS**，0 失败／错误／跳过；新增 42（目录 27、执行器 13、真实 HTTP 2），已有相关回归 45。Java 格式、编译及打包通过。extract-results.py 实际执行 PASS，核对八份 XML 与最终日志并归档 reports/、results.json，证据目录 .local/evidence/m4.3-tools/。历史报告不与本轮累加。

架构和 Roadmap 已同步。全量后端、前端、浏览器、模型协议与在线供应商、A01—A07、性能本步 NOT RUN。没有修改交易事务、锁序、幂等、数据库迁移、共享连接池或前端；执行器尚无 Agent 整体／单工具预算，不开放产品工具路由。Git commit：NOT AVAILABLE（无 .git）。M4.3 进行中，下一小步为真实模型适配器及明确标记的 Mock 协议；M4.4 多轮／预算／证据与 M4.5 工作台仍待执行。

## M4.3 第二组小步：真实模型适配器与明确 Mock 协议

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-12。按 Mock 协议 → 真实 HTTP 协议 → 服务端模式配置顺序执行，各小步先测试、最小骨架、行为红灯、最小实现、相关绿灯。没有提前接入 chat 产品路由、编排或工作台。

| 小步 | 实际 Red | Green 与范围 |
| --- | --- | --- |
| 统一消息与 Mock | mock-red.log：3 项，1 断言失败、2 未实现异常；骨架不能按历史返回工具选择、后续文本或预算错误 | mock-green.log：3 PASS；统一 Message／Turn／ToolCall，列表不可变，脚本按当前历史轮次读取，不共享跨执行游标；默认先请求综合诊断，再明确标记 MOCK，不生成假指标 |
| 真实模型 HTTP 协议 | http-red.log：21 项，19 断言失败、2 未实现异常；骨架不发送 HTTP、不解析调用或报告明确失败 | http-green.log：联合 Mock 24 PASS；真实出站请求声明五个 Schema，多工具选择及 tool_call_id 结果回传，读取本地 HTTP 供应商夹具；非成功／重定向、非法 JSON／角色／响应、重复调用 ID、截断／过滤、超限、停滞响应体超时和线程中断均有明确断言 |
| 服务端模式配置 | config-red.log：9 项中 5 断言失败；发现测试隔离重建 Environment 可能丢失测试属性，改为仅移除系统／主机属性源后重新执行 config-isolated-red.log，仍为 5 预期断言失败、0 ERROR；其余 4 项为已实现配置规则的补充回归 | config-green.log：联合 33 PASS；默认 MOCK，REAL 必须具备合法密钥与模型名；未知模式及缺失配置启动失败，不静默降级 |

各红灯及小步绿灯命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest 分别为 ScriptedMockModelAdapterTest、DeepSeekModelAdapterTest、ModelConfigurationTest；联合绿灯分别选择前两类、全部三类，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式使用 JDK 21。所有红灯完成编译并执行到了目标行为，不将编译、依赖或测试发现错误计为业务红灯。

真实适配器生产地址固定 https://api.deepseek.com/chat/completions，密钥与模型名只从服务端环境读取，不接受问题或工具参数覆盖。出站非流式、tool_choice=auto，不自动重试或跟随重定向；单次等待采用剩余预算与 10 秒较小值，连接预算 3 秒，完整响应体读取仍受等待约束。请求／响应各 1 MiB、最多 64 条消息；响应逐块计数并取消超限读取。响应异常不回显供应商正文、URL、密钥或底层异常。成功解析未知工具或原始非法参数不赋予执行权，仍须执行器校验。

绿灯下为 HTTP 客户端补充关闭时取消，并将客户端创建移到配置校验之后，避免无效配置遗留资源；没有改动业务规则。最终回归前加强停滞响应体测试：等待预算 500 毫秒，同时断言供应商实际收到一次请求，3 秒内明确超时，不以尚未连接的超时代替响应体测试。未放宽业务规则或删除断言，服务器同步依赖有界 latch，无固定休眠。

本地供应商仅绑定 127.0.0.1、合成密钥；真实 HTTP 协议并不代表在线模型、真实模型推理或完整 Agent 执行。工具结果以 tool 消息传输，包括恶意文本仍保持 tool 身份；没有信任模型文本为证据，事实及引用校验留给 M4.4。真实 MySQL 与可信会话授权沿用工具执行器测试，不能由模型协议测试替代。最终验证结果另记于本节后续记录。

最终定向回归：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,DiagnosticsHttpTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,ApplicationSmokeTest,RoleAuthorizationHttpTest，附加前述 Maven 缓存参数并设置 Docker Desktop Linux。2026-12-12 **09:45:52 +08:00 BUILD SUCCESS：13 组、131 PASS**，0 失败／错误／跳过；本轮新增 33、既有相关回归 98。Java 格式、编译、打包通过；既有真实 MySQL 会话、工具权限、统计事务及诊断均无回归。extract-results.py 已实际执行 PASS，核对三组红灯日志及最终 13 份 XML，并生成 reports/、results.json。

架构、运行说明、测试报告和 Roadmap 已同步，M4.3 完成。全量后端、前端、浏览器、在线 DeepSeek、A01—A07、性能本轮 NOT RUN；未改变交易事务、锁序、幂等、迁移、共享池或前端。没有读取或调用个人真实模型凭据。Git commit：NOT AVAILABLE（实际确认无 .git）。下一小步 M4.4：先测试单次执行的多轮调度与受控工具结果回传，再逐行为落实轮数／次数／整体／工具预算及可信证据；不直接开放未校验模型文本。

## M4.4 首个小步：内部模型多轮调度与受控结果回传

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-12。先完成一个可独立验证的内部调度行为，不直接生成工作台、产品 chat API 或全套 Agent。先写 AgentConversationTest 19 项与抛出未实现异常的最小骨架；conversation-red.log 在 09:54:26 记录 **9 断言失败、10 未实现异常、0 跳过**，均为缺少调度／授权／输出隔离行为，非编译或环境错误。

实现 AgentConversation：可信 ADMIN 入口、非空且至多 2000 字符的问题、实际事务中拒绝模型调用；每次新执行 UUID、局部历史和调用 ID 集合。模型驱动工具选择，经既有授权执行器顺序校验读取，按 call ID 以 tool 角色回传真实规范化结果，保留 assistant 请求和后续轮次。工具输出始终为数据，失败保留 FAILED 和 null，最终保留 TOOL_FAILED 不完整原因；未知工具／非法参数立即拒绝，不回显原始参数。模型异常仅记录 MODEL_FAILED，保留已有结果。

为当前循环先落实固定最多 6 轮、累计 10 次工具执行，防止模型持续重复调用；第 11 次不执行，已有结果保留。重复 ID 在当前执行中拒绝，不覆盖旧结果；同一批重复 ID 在任何工具执行前拒绝。跨请求不共享历史、游标或结果。内部 Draft 的模型原文标记 untrustedModelText 并用 JsonIgnore 排除 JSON，MODEL_FINISHED 仅表示模型停止工具请求，尚无可信答案或 evidenceId，不把模型伪造引用当作证据。

conversation-green.log 在 09:55:33 记录 **32 PASS**（新调度 19、既有执行器 13），0 失败／错误／跳过。命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，红灯整体引用 -Dtest=AgentConversationTest，绿灯整体引用 -Dtest=AgentConversationTest,ReadOnlyToolExecutorTest；附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式使用既有 JDK 21。

之后增加 AgentConversationHttpTest 两项，属于实现后的补充集成验证，不追认为红灯。测试专用 authenticated 探针让 USER 请求进入服务自身授权边界，伪造角色／用户 ID 仍 403；匿名 401、ADMIN 无 CSRF 403，模型与读取服务均零调用。合法 ADMIN 使用真实 Cookie／CSRF，测试模型替身驱动三轮，实际 MySQL 统计返回确认 1／可售 2，再读取健康与连接池；每次模型调用均确认没有活动事务并有可信 ADMIN 身份。最终调度后仍只有一笔订单，库存不变量保持；伪造 E999、未验证原文不进入 HTTP JSON。探针仅在 src/test，不能当作已开放产品接口、在线模型或浏览器验收。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加前述 Maven 缓存参数并设置 Docker Desktop Linux。2026-12-12 **09:57:58 +08:00 BUILD SUCCESS：10 组、111 PASS**，0 失败／错误／跳过，新 21、旧相关回归 90；格式、编译与打包通过。证据 .local/evidence/m4.4-conversation/，extract-results.py 实际 PASS，核对红灯及最终十份 XML，生成 reports/、results.json，不与中间运行累加。

架构、Roadmap、测试报告和运行说明已同步。没有改变交易锁序、幂等、迁移或共享池。共享整体截止、单工具硬等待、隔离线程授权传播、证据生成及事实／引用校验仍待后续小步，不能把当前轮数限制或适配器单次等待当作完整预算。全量后端、前端、浏览器、在线供应商、A01—A07、性能本步 NOT RUN。Git commit：NOT AVAILABLE（已确认无 .git）。M4.4 进行中；下一小步为先测试整体与单工具截止、取消收尾及有界执行资源，再实现相应预算支撑。

## M4.4 第二个小步：共享截止、模型／工具等待与有界隔离

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-12。按隔离执行器 → 调度预算 → 服务端预算配置三段 TDD 推进，不新增产品 API、前端或证据模块。

| 小行为 | Red | Green |
| --- | --- | --- |
| AgentExecutionGate | gate-red.log：7 项、6 断言失败、1 未实现异常；骨架不传递身份、不执行有界任务 | gate-green.log：7 PASS；最多 4 个共享槽，超时取消，非配合驱动仍占原槽，忙碌不扩容，安全上下文隔离及清理，不传播事务 |
| 整体与阶段预算 | budget-red.log：7 项，4 断言失败、3 测试调用上界 TimeoutException，原调度阻塞后无法按预算返回 | budget-green.log：33 PASS（新预算 7、隔离 7、旧调度 19）；共享单调截止、剩余预算递减、模型／工具等待、超时安全记录、迟到结果丢弃与停止后续调用 |
| 预算配置 | limits-red.log：9 项中 8 断言失败、0 ERROR；默认值已有补充断言 1 PASS | 最终 verify-green.log 中 9 PASS；服务端三个整数毫秒配置，非法值启动失败，构造边界校验 |

红灯前均先写测试与最小类型／构造骨架，再运行到目标业务行为。预算红灯第一次命令被自动审批服务拒绝执行，原因是审批额度不足、无法完成审核，不是安全判定；该尝试记 NOT RUN，没有预算日志或业务红灯。用户继续后，使用原 require_escalated 审批路径重试并获准，才取得 budget-red.log，未绕过权限审核或在取得有效红灯前实现预算。隔离器已通过的结果保留，不重复伪造。

各红灯和中间绿灯命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test；选择器依次为 AgentExecutionGateTest、AgentConversationBudgetTest、AgentConversationBudgetTest,AgentExecutionGateTest,AgentConversationTest、AgentExecutionLimitsTest，整体引用 -Dtest 参数，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21。三项预算红灯 TimeoutException 来自测试有界等待：阻塞模型／工具没有及时返回，finally 释放测试 latch 并清理调用线程；这是截止缺失的预期行为失败，不是环境或依赖启动失败。

实现以默认 30 秒共享截止与单阶段上限较小值等待（模型 10 秒、工具 3 秒），每次调用前后检查截止，不采纳迟到文本或成功结果；之前完成的工具记录保留。超时／中断／资源满有 OVERALL_TIMEOUT、MODEL_TIMEOUT、TOOL_TIMEOUT、INTERRUPTED、EXECUTION_BUSY 分类，工具记录使用规范化参数、FAILED 和 null data。原始模型文本仍排除 JSON，不提前生成证据或可信答案。

隔离层最大 4 个执行许可和工作线程，队列最多 4，仅用于已获许可任务交接。许可在底层任务实际结束后释放，取消但忽略中断的任务继续占槽，不启动无界替代线程。超时取消 Future，移除未开始任务，许可一次性释放，关闭时中断运行任务并取消排队任务。每个任务使用独立 SecurityContext 与可信提交身份，退出清理；不传播事务，统计代理在工作线程开启并结束原只读事务。没有缩短共享 Hikari 获取／校验或修改交易事务预算。

服务端配置 PULSEPASS_AGENT_TIMEOUT_MS／PULSEPASS_AGENT_MODEL_TIMEOUT_MS／PULSEPASS_AGENT_TOOL_TIMEOUT_MS，默认 30000／10000／3000，1—60000 整数毫秒；非法配置安全失败，不允许用零关闭保护。阶段配置即使大于整体剩余时间也不能扩大本次预算；真实适配器自己的 10 秒上限仍生效。既有测试只调整必要构造与 gate 资源清理，业务断言全部保留，6 轮／10 次工具规则不变。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加前述缓存参数与 Docker Desktop Linux。2026-12-12 **12:38:30 +08:00 BUILD SUCCESS：13 组、134 PASS**，0 失败／错误／跳过；新 23、旧回归 111，格式、编译、打包通过。真实 HTTP／MySQL 继续验证异步 ADMIN 授权与统计事务、三轮真实只读结果、CSRF／角色边界及库存订单不变量。

证据 .local/evidence/m4.4-budget/，extract-results.py 已实际 PASS，核对三份红灯与十三份最终 XML，归档 reports/、results.json，不累加中间运行。架构、Roadmap、运行说明与测试报告已同步。超时使用明确依赖替身和可控时钟，不声称关闭个人数据库或强制终止忽略中断的驱动；底层任务返回前可继续占槽，迟到结果不会写回当前结果集合。

证据生成及事实／引用校验、全量后端、前端、浏览器、在线模型、A01—A07、性能本步 NOT RUN。Git commit：NOT AVAILABLE（已确认无 .git）。M4.4 仍进行中；下一小步为应用生成的证据记录、当前执行引用范围和失败／采集时间语义，再逐行为实现事实匹配与确定性输出。

## M4.4 第三个小步：当前执行证据账本与脱敏回传

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-12。按证据账本 → 调度接线 → 真实会话证据补充验证推进；不生成产品路由、工作台或未验证可信答案。

| 小行为 | Red | Green |
| --- | --- | --- |
| EvidenceLedger | ledger-red.log：18 项，1 断言失败、17 未实现异常；最小骨架不生成或解析证据作用域 | ledger-green.log：18 PASS；应用生成 E 加 UUID ID，绑定当前 executionId，拒绝外部／伪造引用及重复 call ID，防御性快照、失败 null 与真实观测时间、五类字段白名单 |
| 调度回传 | wiring-red.log：6 项断言失败；证据尚未接线，旧 steps 可带原始数据 | wiring-green.log：50 PASS（新证据 24、旧调度 19、旧预算 7）；模型 tool 消息、Draft.evidence 与旧 steps.result 使用一致脱敏数据，异常及预算失败保留证据 |

红灯先写测试与最小类型／方法骨架，再实际执行到业务失败，没有把编译或环境失败作为红灯。命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=EvidenceLedgerTest、-Dtest=AgentEvidenceConversationTest；联合绿灯选择 EvidenceLedgerTest,AgentEvidenceConversationTest,AgentConversationTest,AgentConversationBudgetTest。附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式使用既有 JDK 21。

每次执行建立本地账本，应用证据 ID 与模型 call ID 分离，不接受用户／模型提供证据 ID。记录保留白名单工具、重新校验的规范化参数、SUCCESS／FAILED、observedAt、recordedAt、安全错误码及脱敏数据。普通成功记录使用来源采集时间；失败 observedAt／data 为 null，不用完成时间冒充采集成功。综合诊断保留健康／池／购票各自时间，根 observedAt 为 null，不冒称原子快照。账本最多 10 条，列表／参数／JSON 不可变或防御性复制。

投影只保留已定义的健康状态、连接池、运行计数／延迟／口径、库存订单数字及活动／票种筛选 ID，订单汇总仍覆盖全部匹配，明细最多 20 条。去除未知字段及活动／票种名称等自由文本，避免不必要文本或身份进入模型和证据；普通管理员统计 API 不变。缺少必需字段或非法状态／时间／类型转为 FAILED、INVALID_TOOL_RESULT 和 null，任意异常文本不回显。保留实际账实不符数字，不修复或补零。

EvidenceLedger.require 仅解析本执行账本内已记录的 ID，外部执行／伪造 ID 统一拒绝。该方法是作用域索引能力，不代表模型答案事实已验证。调度只在调用线程采纳结果后追加，迟到任务无账本引用，不修改最终记录；失败／超时分支同样生成失败记录。后续模型收到带应用 ID 的脱敏 tool 消息，旧 steps.result 也使用相同投影，防止旁路输出原始名称。模型原始文本仍用 JsonIgnore 排除 JSON，合法证据 ID 不能单独证明文本事实正确。

真实 AgentConversationHttpTest 保留所有原断言，仅补充模型回传证据 ID、三个证据唯一、executionId 一致、实际观察时间与来源一致、筛选／确认汇总一致及名称移除。真实 Cookie／CSRF、私有 MySQL、统计只读事务、健康／池及账本不变量仍通过；HTTP 探针仅 src/test，模型为明确替身，不追认为业务红灯或在线模型／浏览器验证。没有更改票务事务、锁序、幂等、迁移或共享连接池。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加上述缓存参数和 Docker Desktop Linux。2026-12-12 **12:50:17 +08:00 BUILD SUCCESS：15 组、158 PASS**，0 失败／错误／跳过；新 24、旧回归 134，格式、编译及打包通过。

证据 .local/evidence/m4.4-evidence/，extract-results.py 已实际 PASS，核对两组红灯和最终十五份 XML，归档 reports/、results.json，不累加中间 18／50 项绿灯。架构、Roadmap、测试报告和运行说明已同步。Git commit：NOT AVAILABLE（已确认无 .git）。

模型答案的数值／状态与引用逐项匹配、确定性输出、全量后端、前端、浏览器、在线模型、A01—A07、性能本轮 NOT RUN。M4.4 仍进行中；下一小步是明确可验证的事实表达契约，先测试当前执行引用与字段值匹配、失败证据不得支持成功事实及不可靠文本的安全降级，再实现可信答案输出，不直接展示原始模型文案。

## M4.4 第四个小步：事实匹配、确定性可信输出与内部串接

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-12。按字段／值验证 → 答案装配 → 模型最终协议 → 真实会话／MySQL 补充链路依次推进，不提前开放产品路由或一次性生成工作台。

| 小行为 | Red | Green |
| --- | --- | --- |
| FactVerifier | facts-red.log：14 项，7 断言失败、7 未实现异常 | facts-green.log：14 PASS；当前执行、唯一证据 ID、SUCCESS、受支持字段和实际值共同校验；派生率／延迟、null、筛选范围、独立采集时间及不支持字段 |
| TrustedAnswerAssembler | answer-red.log：14 项骨架未实现异常 | answer-green.log：联合 28 PASS；严格结构化声明、整批校验、错误／伪造／重复／额外文本回退，可信应用文案及不完整／失败状态 |
| 系统指令协议 | contract-red.log：1 断言失败，原提示未声明 claims、字段和舍入规则 | 最终调度类 20 PASS，新契约 1，原 19 的业务断言保留 |

红灯均在测试与最小类型／方法骨架写好后运行到目标业务，不将编译、依赖或环境错误当作业务红灯。命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，分别整体引用 -Dtest=FactVerifierTest、-Dtest=TrustedAnswerAssemblerTest，以及方法选择器 AgentConversationTest#modelReceivesStructuredFactContractWithEvidenceScopeAndSixDecimalRounding。联合绿灯选择 FactVerifierTest,TrustedAnswerAssemblerTest。附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21。

校验只接受当前执行、唯一 ID、SUCCESS 来源及白名单字段；字段和值必须准确匹配，字符串不代替数字，失败记录不支持成功事实。成功率由新订单＋重放除以新订单＋重放＋业务拒绝＋系统失败重新计算，排除处理中／在途，使用 BigInteger 求和避免中间溢出；平均服务内延迟依据总耗时／样本数。比例与平均值按 6 位小数 HALF_EVEN 舍入，无分母／无样本保持 null，最大延迟无样本也不当作实测零。每个事实保留来源字段、单位、真实组件时间及规范化筛选。

模型最终只接受 claims 对象，每项 evidenceId／field／value，最多 40 条。解析拒绝重复键、尾随 JSON、额外文案、空声明及重复证据字段；任一声明失败则整批弃用，基于本次成功证据生成确定性事实。应用固定标签、校验值、实际筛选范围、时间和证据引用决定文本，模型不能改写业务范围、单位或因果结论；P95、持续瓶颈与秘密字段不属于支持声明。声明正确也只说明事实匹配，不证明持续因果。

AgentChat 仅在服务端内部串接已鉴权调度与装配器，不接受用户 Draft 或证据。输出包含 executionId／status／modelMode／answerMode／answer／facts／evidence／limitations；正常结束、全部工具成功且非空声明全部通过才 COMPLETE／VERIFIED_CLAIMS。有事实但回退或执行未完整结束为 INCOMPLETE，无可验证事实为 FAILED，已有证据保留。默认 Mock 自由文案会诚实回退到 DETERMINISTIC 并标记不完整，明确 MOCK，未假称在线模型或已验证模型解释。

新增 TrustedAnswerHttpTest 3 项是实现后的补充集成验证，不追认为红灯。测试专用 authenticated 路由验证匿名 401、USER 伪造角色 403、ADMIN 无 CSRF 403，模型与统计服务零调用；合法 ADMIN 真实会话驱动模型替身读取 MySQL 的确认 1／可售 2，正确声明通过，错误成交声明被回退且不展示错误数。事实 ID、实际筛选、数值与 MySQL 证据一致，读取后库存与一笔订单账本不变；模型调用不持有事务。探针只在 src/test，不代表产品 chat 或浏览器已交付。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=FactVerifierTest,TrustedAnswerAssemblerTest,TrustedAnswerHttpTest,EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加上述缓存参数与 Docker Desktop Linux。2026-12-12 **13:04:43 +08:00 BUILD SUCCESS：18 组、190 PASS**，0 失败／错误／跳过；本轮新 32、旧相关 158，格式、编译及打包通过。

证据 .local/evidence/m4.4-answer/，extract-results.py 已实际 PASS，核对三份红灯及十八份最终 XML，归档 reports/、results.json，不累加中间结果。架构、Roadmap、测试报告与运行说明已同步；没有改动交易锁序、幂等、迁移、共享池或前端。Git commit：NOT AVAILABLE（已确认无 .git）。

M4.4 内部多轮／预算／证据／可信输出链路完成，M4 整体未完成。产品 chat 路由、前端工作台、公开 A01—A07 完整验收、完整后端全量、前端／浏览器、在线供应商、性能本轮 NOT RUN。下一步 M4.5：先测试产品管理员 chat API 的会话／CSRF／输入输出与错误契约，再实现最小接口，之后按 TDD 推进工作台与公开场景，不把内部探针冒称产品接口。

## M4.5 第一个小步：正式管理员 chat API

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-11、PP-12。先完成正式产品 HTTP 行为，不提前生成工作台。新增 AgentChatHttpTest 15 项及返回空 200 的最小控制器骨架；http-red.log 实际 15 项中 **14 断言失败、0 ERROR**，既有安全过滤基础 1 项通过。失败来自缺少严格输入、可信响应及安全关联日志，不是编译或环境原因。

红灯命令为 mvn -B -ntp -f backend/pom.xml spotless:apply test，整体引用 -Dtest=AgentChatHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21、Docker Desktop Linux 与 Testcontainers 私有 MySQL 8.4.7。

最小实现 AgentChatController：正式 POST /api/admin/agent/chat，复用 ADMIN 会话和 CSRF；只接受 application/json 的 question 单字段，非空白、最多 2000 个 UTF-16 单元；不接受查询参数、身份、历史或模型／工具／预算覆盖。独立 JSON reader 开启重复键和尾随数据拒绝，声明体积或实际读取超过 8192 字节为 413，最多读取 8193 字节判定，避免先收集任意大请求体。媒体类型 415，非法请求 400，都在调用 AgentChat 前拒绝。

HTTP 200 返回完整可信 Answer，不把 200 等同 COMPLETE；模型不可用而结构可生成时 body.status 为 FAILED／INCOMPLETE，保留证据，绝不伪造零。AgentExceptionHandler 仅作用于此产品控制器，异常映射固定安全 400／403／413／415／500／503，不影响交易或其他接口。成功及控制器错误 no-store、服务端生成 X-Request-Id，错误头与正文一致，不接受客户端自报关联 ID。

完成日志仅包含 event=agent_completed、requestId、executionId、状态、模型／答案模式及证据数；请求失败日志仅安全码和 HTTP 状态，不记录问题、工具结果、原文、地址或凭据。真实健康测试用敏感哨兵问题及伪客户端 ID，确认日志无问题原文、返回 ID 为应用 UUID并关联 executionId，工具数据源为真实 MySQL 健康链路，模型边界明确 Mock。

已有 RoleAuthorizationHttpTest 的测试专用 agent 探针移到 /api/admin/security-probe/agent，避免与正式产品路径重复映射；只修改夹具路径，USER 403、handler 零调用、CSRF 等原断言全部保留。http-green.log：2026-12-12 **13:13:27 +08:00，25 PASS**（新接口 15、旧角色 10），0 失败／错误／跳过。命令选择 AgentChatHttpTest,RoleAuthorizationHttpTest。

实现后补充两项回归，不追认为独立红灯：正好 2000 个中文字符及正好 8192 字节的合法 JSON 原样进入模型；注入控制器链路依赖异常，明确 503／AGENT_UNAVAILABLE 而不泄漏连接信息。该依赖检查是边界替身，不冒称关闭了真实数据库。模型故障、未预期主机异常、非法结构／未知字段／重复键／尾随 JSON／体积／媒体类型／查询参数均有明确输入输出检查。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentChatHttpTest,FactVerifierTest,TrustedAnswerAssemblerTest,TrustedAnswerHttpTest,EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加上述缓存参数和 Docker 配置。2026-12-12 **13:16:23 +08:00 BUILD SUCCESS：19 组、207 PASS**，0 失败／错误／跳过；本轮新 17、旧相关 190，格式、编译及打包通过。中间 25 项不重复累加。

证据 .local/evidence/m4.5-api/，extract-results.py 已实际 PASS，核对红灯与十九份最终 XML并归档 reports/、results.json。API 第 10 节与 OpenAPI 0.7.0 已补请求、事实／证据、状态、错误及安全头；update-contract.py 实际检查 JSON 和所有内部引用，contract-check.log：PASS，不冒称完整 OpenAPI Schema 验证。架构、Roadmap、运行说明和测试报告已同步。

没有修改交易事务、锁序、幂等、迁移、共享连接池或前端。正式后端 API 完成，M4.5 仍进行中，M4 整体未完成。全量后端、前端、浏览器、在线模型、公开 A01—A07 完整验收与性能本轮 NOT RUN。Git commit：NOT AVAILABLE（已确认无 .git）。下一小步：先测试同源 Agent 前端请求层与状态／证据响应验证，再实现工作台及真实浏览器，最后按公开 A01—A07 汇总实测证据。

## M4.5 第二个小步：Agent 前端请求与协议校验

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-10、PP-12。仅实现固定同源请求层、类型与响应验证器，不提前挂载工作台或冒称浏览器链路通过。

先新增 agentApi.ask 最小抛错骨架和 31 项测试。首个命令把日志目录定位到 frontend 内，而重定向目标在仓库根，因目录不存在未执行 Vitest，记 NOT RUN；修正目录后 api-red.log 实际 **31／31 FAIL**，原因是请求／校验行为尚未实现，不是编译或环境失败。红灯与初轮绿灯命令均在 frontend 执行 npm run test -- src/api/agent.test.ts --maxWorkers=2。api-green.log：31 PASS。

实现固定 GET /api/auth/csrf 后 POST /api/admin/agent/chat，只发送原问题 question，带同源 Cookie／no-store／固定 CSRF 头，不接受地址、身份、工具、预算或历史覆盖。问题校验非空、最多 2000 个 UTF-16 单元及 JSON UTF-8 编码后最多 8192 字节。CSRF、请求及响应读取共用 75 秒客户端信号并结合调用方取消，不自动重试，不保存问题、token 或结果。网络／超时错误使用本地固定文案；HTTP 错误保留状态，不能因异常正文展示秘密，错误 UUID 必须合法且头／正文一致。

从 unknown 校验闭合响应及五类证据的字段、数值、单位、时间、参数与失败 null。执行 UUID、证据／call ID 唯一且属于当前执行；事实必须指向当前 SUCCESS 记录，字段、值、单位、来源字段顺序、参数与对应组件时间一致。派生成功率／均值以 BigInt 有理数和六位 HALF_EVEN 复核，排除处理中／在途，无分母／无样本保留 null；库存账实不符原样保留。前端拒绝不安全整数，不四舍五入后端 BIGINT；不承担服务端授权替代。

初轮绿灯后发现答案文本引用还需核对，先加复现用例。citation-red.log：32 项中 **1 FAIL、31 PASS**，有效事实旁额外 E999 被错误接受。随后只补答案引用集合检查：只允许当前事实证据引用，且所需引用不得缺失。api-final.log：33 PASS；新增另 1 项为已实现派生精度及零样本边界的补充回归，另补原失败证据场景中的真实池 null 断言，不追认为独立业务红灯。没有删除或放宽旧断言。

最终完整前端命令：npm run test -- --maxWorkers=2 --reporter=json，outputFile 为 ../.local/evidence/m4.5-client/vitest-results.json；npm run build、npm run lint、npm run format:check。2026-12-12 **13:27:55 +08:00，11 个文件、138 PASS**，0 失败／跳过／待执行，本轮新 33、原 105。vue-tsc、Vite 构建与 ESLint 通过。首次完整格式检查对 agent.test.ts 告警，原 format-check.log 保留；仅重新格式化该文件，format-final.log 确认全部格式通过，未改动业务断言。最终格式调整不改变语义，不机械重跑已通过测试。

证据 .local/evidence/m4.5-client/，extract-results.py 已实际 PASS，核对两份有效红灯、Vitest 全量逐项、构建／lint／最终格式并生成 results.json。文档同步架构 8.6、Roadmap、测试报告与运行说明。测试 fetch 为明确边界替身，不证明真实网络、后端事务或浏览器；后端 207 项是上一小步历史结果，本轮未重跑。

本轮检查发现 Git 当前已初始化，但 git status 显示仓库文件均未跟踪，git rev-parse HEAD／git log 明确尚无任何提交，commit 为 NOT AVAILABLE；不是继续沿用“无 .git”的当前描述。不自动提交、重置或改变已有未跟踪文件，历史日志保留各自时点事实。

工作台、后端测试、真实浏览器、在线模型、公开 A01—A07 完整验收及性能本轮 NOT RUN。M4.5 仍进行中；下一小步先测试工作台问题输入、加载、FAILED／INCOMPLETE、错误／取消清除与证据展开，再实现可信 ADMIN 挂载及账号／退出隔离，之后进行实际浏览器与公开场景验收。

## M4.5 第三个小步：Agent 工作台与真实浏览器闭环

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-10、PP-12。按组件 → 可信账号挂载 → 真实浏览器的顺序推进，不将基础闭环当作公开 A01—A07 完整矩阵。

| 小行为 | Red | Green |
| --- | --- | --- |
| AgentPanel | component-red.log：12／12 FAIL，骨架没有输入、加载、回答／模式、证据、取消与异常交互 | component-green.log：12 PASS；首次实现 11 PASS／1 失败保留 component-first-fail.log，原因是“旧回答不得出现”的全区域断言误命中新结果中同名真实事实；将断言精确到回答区，并增加回答完全等于新文本的断言，保留旧文本不得出现检查，没有放宽取消规则 |
| App 组合 | composition-red.log：6 项中 4 FAIL、2 PASS，尚未挂载 ADMIN 工作台 | composition-green.log：组件 12＋组合 6，共 18 PASS；可信 ADMIN、退出取消、401 角色重查及另一个管理员实例隔离 |

命令均在 frontend 执行 npm run test，分别筛选 src/components/AgentPanel.test.ts、src/AppAgent.test.ts；联合绿灯选择两文件，使用 --maxWorkers=2。首次错误用例修正的是测试定位，实际实现已丢弃旧回调；负向保护和新回答精确断言仍同时存在，没有删除有效业务断言。

实现 AgentPanel：挂载不查询，问题显式提交；每次独立 AbortController 与忙碌守卫，新请求立即清旧值、显示已提交问题而非编辑草稿。停止等待取消客户端请求并清值，不宣称强制停止服务器。回调检查实例存活、取消信号和当前控制器，迟到旧请求不能覆盖新结果；卸载取消且不再发身份事件。401 清私有问题／结果并通知 App 重查，403 清状态、阻止继续访问并提示通过账号区退出确认。

响应按 COMPLETE／INCOMPLETE／FAILED 显示已完成／结果不完整／执行失败，MOCK／REAL 及事实已校验／确定性回退明确展示。限制、请求／执行 ID、已校验事实与可展开原生 details 工具记录均来自请求层验证后的结果；记录含参数、调用 ID、北京时间、失败原因及真实 JSON。未知数据保持未知，失败不补零。全部文本插值，不执行 HTML；通用异常不回显任意消息。

App 仅对 authenticated 且服务端 ADMIN 挂载，以 user.id 为 key，沿用身份重查生命周期。旧认证 App 单元像已有票务／管理／监控隔离方式一样新增 Agent 子组件桩，保留全部旧认证断言；真实 AgentPanel 在新 AppAgent 与浏览器测试另行覆盖，未把桩当作产品证明。

完整前端执行 npm run test -- --maxWorkers=2 --reporter=json，outputFile 为 ../.local/evidence/m4.5-workbench/vitest-results.json：**13 个文件、156 PASS**，0 失败／跳过／待执行，新 18、旧 138。npm run build、npm run lint、npm run format:check 通过。仅相关新增／修改文件用 Prettier 格式化，未做无关重构。

浏览器新增 frontend/e2e/agent.spec.ts，一次真实 ADMIN 自然语言查询走正式 API、真实 MySQL 健康／池／指标及明确默认 Mock。页面答案、执行／请求 ID、证据 JSON 和本次响应严格一致，默认 DETERMINISTIC／INCOMPLETE 标识真实展示；390 像素页面无横向溢出，退出清除，改登录 USER 后页面不挂载且真实 API 为 403。网络不被拦截；原登录、票务、监控七项全部保留，末尾数据库库存／唯一有效持有不变量仍核验。

LoginBrowserIT 夹具显式设置 PULSEPASS_LLM_MODE=MOCK，防止浏览器测试读取个人真实密钥或在线调用；不改变普通启动模式。首轮 Maven browser-e2e verify，run ID=m45-workbench，八项全 PASS。目视桌面和窄屏截图后，仅为长回答／原始 JSON 加有限高度、可聚焦滚动与焦点样式，未改业务逻辑或断言；最终构建、lint、格式再通过，不机械重跑无逻辑变更的完整单元。

最终浏览器命令：mvn -B -ntp -f backend/pom.xml verify -Pbrowser-e2e，整体引用 -Dtest=ApplicationSmokeTest、-Dbrowser.run-id=m45-workbench-final，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21、Docker Desktop Linux 与 Testcontainers 私有 MySQL。2026-12-12 **13:49:59 +08:00 BUILD SUCCESS：8 项真实 Chromium PASS**，0 跳过／不稳定／重试；Surefire 冒烟 1、Failsafe 编排 1 各自 PASS，不重复计数。最终窄屏截图已再次目视，确认滚动区域与证据可读。

证据 .local/evidence/m4.5-workbench/，最终浏览器 JSON／图片在 .local/evidence/m1.5/browser/m45-workbench-final/；extract-results.py 已实际 PASS，核对两份红灯、156 逐项前端、最终八项 Playwright 和两份独立 Java XML，归档 reports/、results.json。架构、Roadmap、API／OpenAPI 元数据、测试报告与运行说明已同步，响应 Schema 未改变。

没有改变后端生产业务、锁序、事务、幂等、迁移或共享池。全量后端、在线模型、公开 A01—A07 完整矩阵与性能本轮 NOT RUN；后端历史定向 207 项保留历史范围，不冒称重跑。Git 已初始化但仍无提交，commit 为 NOT AVAILABLE。M4.5 仍进行中；下一小步按正式 API 建立公开 A01—A07 完整输入输出矩阵和可复现证据，再决定 M4 里程碑是否满足，不以本次基础浏览器一项替代完整验收。

## M4.5 第四个小步：A01—A07 正式接口验收与证据归档

日期：2026-12-12（Asia/Shanghai），关联 PP-09、PP-10、PP-12。对已有实现补充公开矩阵验收，不追认为业务 TDD 红灯；没有修改生产逻辑、事务、锁序、幂等、安全边界或产品预算默认值。

新增 AgentAcceptanceHttpTest，经正式 POST /api/admin/agent/chat、真实 HTTP／Cookie／CSRF、Testcontainers MySQL 8.4.7、实际只读工具及事务验证 21 项：A01 健康与观测时间 1 项、A02 多工具及真实适配器本地 HTTP 往返 2 项、A03 依赖故障及不配合中断 2 项、A04 非法工具／参数 7 项、A05 越权／写入注入／秘密 3 项、A06 未知／旧执行／错误值证据 3 项、A07 轮次／次数／整体预算 3 项。每项先真实购买一张，再比较五张业务表不变和库存／唯一有效持有不变量。匿名及 USER 不触发模型，失败数据不补零，迟到文本被丢弃。

模型边界明确 Mock；LocalModelTransport 只在 src/test，通过绑定 127.0.0.1 的合成供应商测试真实 DeepSeek 编码／解码、工具结果回传及事实校验，不冒称在线推理。测试上下文整体／模型／工具预算为 1800／2500／500 毫秒，产品 30／10／3 秒不变；故障与超时是边界夹具，不是停止真实数据库。默认演示 Mock 固定综合诊断脚本，不代表能理解所有自然语言。

首次 acceptance-first.log：20 PASS；补充本地模型 HTTP 串接后 verify-initial.log：2026-12-12 14:16:36 +08:00，21 PASS。归档核对发现四类 save 的 question 参数填写了场景描述，先增加实际请求问题校验并运行，artifact-red.log 明确 AssertionError：A02_MULTI_ROUND 原始问题不一致。随后只修改 A02、A04、A05_AUTHORIZATION、A06 的导出问题值，保留全部业务断言。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=AgentAcceptanceHttpTest -Dagent.acceptance.evidence=F:\job_project\PulsePass_V2\.local\evidence\m4.5-acceptance\cases spotless:apply verify；显式 JDK 21 与 Docker Desktop Linux，私有 MySQL 容器。verify-green.log：2026-12-12 14:26:50 +08:00 BUILD SUCCESS，21 PASS，0 失败／错误／跳过，Java 格式、编译及打包通过。证据元数据缺陷具有校验红绿，不混称为业务逻辑红绿，各轮不重复累加。

随后执行 python .local/evidence/m4.5-acceptance/extract-results.py，artifact-green.log 实际 PASS；归档本轮 XML、21 份 cases/ 原始问题及安全响应、results.json，核对分组、状态、证据执行归属、失败 null、无合成秘密和账本不变。报告、架构、Roadmap、运行说明与测试报告已同步，M4.5 与 M4 离线门禁完成。

本轮完整后端、前端／浏览器重跑、在线模型及性能 NOT RUN；历史定向后端 207、前端 156、Chromium 8 各自保留历史范围。Git 已初始化但无提交，HEAD／commit 为 NOT AVAILABLE。下一子步骤 M5.1：负载数据与脚本验证，之后依次执行三档真实负载；M4 完成不表示 M5／M6 已交付。

## M5.1 第一个小步：有效购票负载的数据分配

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-11、PP-12。范围只含独立账号、轮换票种、预热／正式隔离、稳定意图与数据耗尽停止；计时脚本、资源采集和三档执行不提前记完成。

先编写 PurchaseLoadPlanTest 9 项及最小抛错骨架，再执行 mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadPlanTest spotless:apply test。plan-red.log：2026-12-12 14:31:23 +08:00 BUILD FAILURE，9 项未通过，2 个断言失败、7 个运行错误，原因均为 Load allocation not implemented。编译成功且发现全部用例，不以环境失败作为红灯。

最小实现 PurchaseLoadPlan，仅位于 src/test：按 VU 固定独立账号、按阶段迭代选取互异票种，每票种库存需求为 VUs；Key 绑定运行 UUID、阶段、VU、迭代，重试不变。构造前拒绝账号重复／不足、非法或重复票种及阶段重叠；列表复制，数据耗尽抛错，不回绕成限购负载。没有持久化正确性替代或生产逻辑变化。

实现后补充 PurchaseLoadDataHttpTest，不追认独立业务红灯。两个真实认证账号、Cookie／CSRF、Testcontainers MySQL，预热与正式各两票种，通过生产接口两人并发、逐次轮换，共 8 笔新确认订单；逐响应核对票种和数据库用户归属，分阶段核对正式票种不受预热影响及稳定账本。最后原意图重放 200，订单及成功幂等记录仍为 8，不重复扣库存。阶段分别使用两个独立活动，只证明数据可用，不推断热点性能。复用已有夹具清理仅作用于测试新建私有库，未操作个人数据。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify，显式 JDK 21 与 Docker Desktop Linux。data-green.log：2026-12-12 14:33:04 +08:00 BUILD SUCCESS，17 PASS（新 9 单元＋1 集成、原 7 账本回归），0 失败／错误／跳过，格式、编译及打包通过。

执行 python .local/evidence/m5.1-data/extract-results.py 实际 PASS，核对红灯、最终数量、三份 XML并归档 reports/、results.json。新增性能记录，将三档均明确 NOT RUN；架构、Roadmap、运行说明与测试报告同步。现有账号种子支持 200 人为既有能力，本轮只使用两个合成账号，不声称已重跑 200 人认证或持续负载。

完整后端、前端／浏览器、在线模型、持续负载、资源采集及 M6 本轮 NOT RUN。Git 已初始化但无提交，commit 为 NOT AVAILABLE。M5.1 进行中；下一行为为持续 VU 执行及响应分类，先验证新订单／重放／拒绝／系统失败等口径，再串接计时与真实短负载，随后进入 M5.2 三档。

## M5.1 第二个小步：负载响应分类及真实接口对照

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-08、PP-12。本步只验证响应分类，暂不实现持续 VU／计时、吞吐或分位统计，避免将无效响应与成功交易混算。

先新增 PurchaseLoadResponseTest 46 项和可编译的抛错骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadResponseTest spotless:apply test。response-red.log 实际 BUILD FAILURE：46 项运行错误、0 跳过，均因 Load response classification not implemented；非编译、依赖或环境红灯。

最小实现 PurchaseLoadResponse，仅在 src/test；按状态、唯一重放头及严格 JSON 分类。201／false 且四字段匹配才作为 NEW_ORDER，200／true 且合法历史正文才是 REPLAY；确认票种、整数金额和 CONFIRMED，拒绝重复键、尾随 JSON、浮点／字符串 ID、溢出、缺失／额外字段及错误数值。400／404／409 的业务码白名单与状态配对，REQUEST_IN_PROGRESS 单独归类。401／403（含 CSRF）为 AUTH_FAILURE，任何 5xx 为 SYSTEM_FAILURE；协议异常与传输未知均不伪造成功。系统失败、处理中、协议及传输未知保留 reconciliationRequired，不能据客户端结果推断数据库回滚，后续执行器需保存原意图与 Key。分类结果不保存正文或异常原文，不执行自动重试，也不承担最终成交去重。

实现后补充 PurchaseLoadResponseHttpTest，不追认独立业务红灯。真实 HTTP、Cookie／CSRF、两个 USER、ADMIN、匿名会话及 Testcontainers 私有 MySQL：新成交与原 Key 重放得到同一持久化订单，限购／售罄／Key 冲突／资源不存在归为业务拒绝，匿名／ADMIN 为认证授权失败。最终仅一笔订单及一条成功幂等记录，主票种 1／0／1、对照票种 2／2／0（总库存／可售／确认数），无重复有效持有。客户端在 finally 中释放；未停止个人服务。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify，显式 JDK 21、Docker Desktop Linux。response-green.log：2026-12-12 14:39:30 +08:00 BUILD SUCCESS，64 PASS（新 46 单元＋1 集成、原 17 相关回归），0 失败／错误／跳过，格式、编译和打包通过。未放宽业务断言，各轮不重复累加。

执行 python .local/evidence/m5.1-response/extract-results.py 实际 PASS，核对红灯、最终五份 XML与数量，归档 reports/、results.json。性能记录、架构、Roadmap、运行说明和测试报告已同步。5xx／无传输结果为单元夹具，不冒称真实断网、停库或提交中断；分类器也不替代完整接口契约与持久化审计。

未修改生产业务、事务、锁序、幂等、安全、迁移或前端。全量后端、前端／浏览器、在线模型、持续计时／资源采集／三档负载及 M6 本轮 NOT RUN。Git 尚无提交，commit 为 NOT AVAILABLE。M5.1 仍进行中，下一行为为有界持续 VU 执行及计时验证，复用已验证的数据分配和响应类别。

## M5.1 第三个小步：有界持续 VU 与真实短链路

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-08、PP-12。范围为闭环 VU 的起跑、串行迭代、共享截止、样本时长和有界收尾，复用已有数据分配及响应分类。仅 src/test 新增支撑与测试，未修改产品业务、事务、锁序、幂等、安全、迁移或前端。

先编写 ClosedVuLoadTest 13 项和可编译抛错骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=ClosedVuLoadTest spotless:apply test。vu-red.log：13 项未通过（4 断言失败、9 运行错误），均源于 Closed VU execution not implemented；不是依赖、环境、编译失败或用例未发现。最小实现后同命令 vu-green.log：2026-12-12 14:50:39 +08:00 BUILD SUCCESS，13 PASS。

ClosedVuLoad 使用 Java 21 虚拟线程与闩锁统一开始，每个 VU 同时只执行一笔回调，完成后进入下一迭代。窗口内起始的迟到响应保留，不在截止后启动新的意图；记录名义窗口、全部结果收齐时长、VU／迭代、起始偏移和回调耗时。样本容量耗尽、认证失败或需核对响应为不完整，未确认结果不自动换 Key；原计划可按 VU／阶段／迭代恢复意图。异常、中断及共享完成截止导致失败并取消其他任务；独立宽限内等待退出，仍忽略中断时明确不能继续稳定数据库验收。输入限制最多 100 VUs、60 秒窗口、30 秒宽限及总计 100 万样本。

绿灯后审阅发现完全错过窗口的 VU 会返回 TIME_LIMIT，从而错误宣称完整。先新增确定性时钟复现测试，missed-window-red.log：14 项中 1 FAIL、13 PASS，零请求但 complete 为 true。随后仅增加 START_MISSED 判定，使其不再属于完整运行，保留原有成功与边界断言。

补充 ClosedVuLoadHttpTest，不追认为独立业务红灯。Testcontainers 私有 MySQL、真实 Cookie／CSRF、两 USER、同一活动下 128 个预热／正式互斥票种，每票种库存 2；登录与 CSRF 在计时前准备，预热／正式各 100ms。实际预热 2、正式 4 次新成交；全部线程收尾后按每个样本核对真实订单归属、票种、金额，六笔订单 ID 唯一。预热后正式票种未受消耗；每阶段读取真实一致性账本，库存／确认订单及唯一有效持有通过。样本导出到 short-run.json，仅含安全订单信息与时长，不含凭据、Cookie 或响应原文。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest -Dload.vu.evidence=F:\job_project\PulsePass_V2\.local\evidence\m5.1-vu\short-run.json spotless:apply verify。显式 JDK 21 与 Docker Desktop Linux；verify-green.log：2026-12-12 14:54:20 +08:00 BUILD SUCCESS，79 PASS（新 14 单元＋1 集成、原相关 64），0 失败／错误／跳过，格式、编译和打包通过。各轮不重复累加，未放宽规则。

执行 python .local/evidence/m5.1-vu/extract-results.py 实际 PASS，校验两次有效红灯、初次绿灯、最终七份 XML及短链路样本，归档 reports/、results.json。架构、Roadmap、性能记录、运行说明和测试报告已同步。Java 闭环支撑采用 README 允许的等效可复现工具方向，正式运行入口与完整报告仍待实现；模拟时钟／忽略中断的回调不冒称实际断网或停库。

回调时长包括意图查找、HTTP 编码／网络往返／完整响应读取及分类；不称为服务端延迟。两用户／100ms 仅为链路验证，不提供吞吐或分位结论。全量后端、前端／浏览器、在线模型、资源／连接池采集、速率／分位与正式三档负载、M6 本轮 NOT RUN。Git 尚无提交，commit 为 NOT AVAILABLE。M5.1 仍进行中，下一行为为速率／分位与完整性判定，再补正式运行入口及资源采集。

## M5.1 第四个小步：速率、分位与完整性汇总

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-08、PP-12。仅在 src/test 实现 PurchaseLoadSummary，消费单阶段 VU 样本与调用方提供的真实数据库新增订单 ID 集合；不改生产交易、锁序、幂等、安全、迁移或前端。

先编写 13 项 PurchaseLoadSummaryTest 与可编译抛错骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadSummaryTest spotless:apply test。summary-red.log：13 项未通过（1 断言失败、12 运行错误），均因 Load summary not implemented；用例实际被发现，非环境、依赖或编译失败。最小实现后同命令 summary-green.log：2026-12-12 15:00:36 +08:00 BUILD SUCCESS，13 PASS。

用固定分布验证 nearest-rank 的 P50／P95／P99；纳秒精确转毫秒，失败及迟到结果也纳入分位，不只筛成功样本。总 RPS／新订单每秒使用收齐所有结果的实际观测时长，包含收尾，不将迟到成交除以名义短窗口。全部八类客户端计数独立保留，失败／拒绝比例分母为所有尝试，与服务端认证后指标分母明确区分。速率及比例以 6 位 HALF_EVEN 计算，空样本分位和比例为 null。

统计核验新订单唯一性及其与真实数据库增量集合的一致性；相同新增订单响应不计成两笔。测量完整还要求所有 VU 走完窗口且有样本、观测覆盖窗口、无认证失败或结果未确认；不满足时速率为 null，诊断样本及分类仍保留。新订单数严格超过其他请求总和才给 effectiveTransactionLoad=true，否则明确提示非新成交主导；这是项目质量提示，不新增 README 的统一吞吐或成功率门槛。非法时间、同 VU 重叠、窗口外开始和错误 VU／迭代等证据直接拒绝，不修正成貌似合理的统计。

实现后加强已有 ClosedVuLoadHttpTest，不重复计作新增集成或追认独立红灯。每阶段开始前从私有 MySQL 读取订单 ID，执行两用户 100ms 窗口并收尾后取数据库真实差集，再与客户端样本、账本和汇总逐一核对；保留之前全部订单归属、金额、阶段隔离及库存断言。本轮预热 2、正式 3 笔新成交，汇总完整且有效交易负载提示通过，五笔均真实持久化。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest -Dload.vu.evidence=F:\job_project\PulsePass_V2\.local\evidence\m5.1-summary\short-run.json spotless:apply verify，显式 JDK 21 与 Docker Desktop Linux。verify-green.log：2026-12-12 15:02:42 +08:00 BUILD SUCCESS，92 PASS（新增统计单元 13、旧相关 79），0 失败／错误／跳过，格式、编译及打包通过。没有删除、放宽或跳过断言，各轮不重复累加。

执行 python .local/evidence/m5.1-summary/extract-results.py 实际 PASS：核对红灯及八份最终 XML，归档 reports/、results.json，并从 short-run.json 原始样本用 Python Decimal 独立重算各阶段速率和三个分位，与 Java 汇总完全相同。架构、Roadmap、性能记录、测试报告及运行说明已同步。短样本只能证明链路和计算，不推断稳态性能；三档性能表仍 NOT RUN。

全量后端、前端／浏览器、在线模型、资源／连接池采集、独立正式运行入口、10／50／100 VUs 与 M6 本轮 NOT RUN。Git 尚无提交，commit 为 NOT AVAILABLE。M5.1 仍进行中；下一行为为资源／连接池采集与正式运行入口，之后依次执行 M5.2 三档。

## M5.1 第五个小步：资源与连接池单次采集

日期：2026-12-12（Asia/Shanghai），关联 PP-08、PP-12。只在 src/test 新增 LoadResourceProbe，先验证单次来源读取与未知状态，再接入已有短负载前后快照，不预建周期线程或将瞬时值称为峰值。

先编写 LoadResourceProbeTest 11 项及可编译抛错骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=LoadResourceProbeTest spotless:apply test。resources-red.log：11 个运行错误，均为 Load resource sampling not implemented；非环境、依赖、编译失败或未发现用例。最小实现后同命令 resources-green.log：2026-12-12 17:36:18 +08:00 BUILD SUCCESS，11 PASS。

采集通过 ManagementFactory 读取当前 JVM CPU 累计纳秒／进程比例、堆使用／提交、非堆、OS 总／空闲内存视图，以及 OS／版本／架构、JVM 可用处理器数量、Java 版本。既有 RuntimeDiagnostics.pool 提供实际 Hikari 读数，不借用业务连接，不改池配置。CPU、内存、环境与池各自捕获 RuntimeException，单组失败为 null 和固定 READ_FAILED，不带原异常。负值、不支持值、非有限／越界 CPU 比例为未知；真实零值不改成未知。关闭池沿用原因和 null 计数。单元哨兵证明秘密异常原文不回显。

已有 ClosedVuLoadHttpTest 追加每阶段计时回调外的资源前后快照及真实 JVM／池断言，保留原订单、统计和账本验证；是补充集成，不重复计作新集成或追认红灯。最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=LoadResourceProbeTest,PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest -Dload.vu.evidence=F:\job_project\PulsePass_V2\.local\evidence\m5.1-resources\short-run.json spotless:apply verify，显式 JDK 21 与 Docker Desktop Linux、Testcontainers 私有 MySQL。

verify-green.log：2026-12-12 17:38:25 +08:00 BUILD SUCCESS，103 PASS（新增单元 11、旧相关 92），0 失败／错误／跳过，格式、编译和打包通过。短负载预热 2、正式 4 笔新成交，账本正确；四份真实资源快照验证 Windows 11／amd64、JVM 可用处理器 16、Java 21.0.13.1，Hikari max=10、各快照 active=0／idle=10／waiting=0。不能从这些前后读数推断运行中没有等待或峰值。

执行 python .local/evidence/m5.1-resources/extract-results.py 实际 PASS，核对红绿、最终九份 XML、四份资源快照及短负载统计，归档 reports/、results.json。架构、Roadmap、性能记录、运行说明和测试报告已同步；没有删减或放宽断言，不重复累加各轮测试。

sampledAt 为采集批次开始，组间顺序读取且池保留独立 observedAt，不是原子快照。CPU 比例统计窗口由 JVM／OS 决定，累计 CPU 不直接等于业务窗口耗时；堆／非堆不是进程 RSS，OS 内存不是 MySQL 容器资源。本短链路服务端、负载客户端和测试共用 JVM，读数含三者开销，不能称为独立服务器资源。

未改生产业务、事务、锁序、幂等、安全、迁移或前端。周期／峰值采样、数据库容器 CPU／内存、正式入口、三档性能、全量后端、前端／浏览器、在线模型和 M6 本轮 NOT RUN。收尾核对时 HEAD 已存在：c8698354c24881e5d7edf476f8a408b318da1ae1（2026-12-12 15:34:47 +08:00，PulsePass_V2），本轮改动尚未提交；此前 NOT AVAILABLE 属于各自历史时点，不覆盖该提交或用户改动。M5.1 仍进行中，下一行为为有界周期采样及正式运行入口，之后进入 M5.2。

## M5.1 第六个小步：有界周期资源记录

日期：2026-12-12（Asia/Shanghai），关联 PP-08、PP-12。仅在 src/test 新增 LoadResourceRecorder，复用单次资源采集器，验证串行调度、容量、失败记录及停止生命周期；不改产品接口、事务、锁序、幂等、安全、迁移或前端。

先编写 8 项 LoadResourceRecorderTest 及可编译抛错骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=LoadResourceRecorderTest spotless:apply test。recorder-red.log：8 项未通过（1 断言失败、7 运行错误），均因 Periodic resource recording not implemented，非依赖、环境、编译或未发现用例。最小实现后同命令 recorder-green.log：2026-12-12 17:46:59 +08:00 BUILD SUCCESS，8 PASS。随后只补容量标记精确断言并澄清串行测试名称，未删减或放宽断言。

记录器只有一个调度线程，以 fixed-delay 串行采集，读取耗时后再等待间隔，不追赶、不扩容。输入限 1ms—10s 间隔、1—10000 次尝试、最多 10s 收尾。错误读取也消耗容量，达到上限自动停止并保留 capacityReached；异常或 null 为固定 RESOURCE_SAMPLE_FAILED，后续采集继续，不传播原文。每项保存 UTC 起始、单调偏移、采集耗时和快照／错误码。

close 取消调度并中断在途读，有界等待真实退出，观察到停止后返回的结果丢弃并计数。停止失败永久拒绝发布记录，即使底层稍后返回也不追认成功；重复正常关闭幂等，调用线程中断保留。只有成功 close 且确认退出后才能取得不可变结果，不能把运行中列表作为最终证据。单元用闩锁及有界等待验证，忽略中断的测试边界在 finally 释放并有界等待收尾，不强制停止个人线程或服务。

既有 ClosedVuLoadHttpTest 追加每阶段周期记录，不重复计作新增集成或追认红灯。保留原四份前后快照与所有订单、汇总及账本断言；每阶段先启动记录器并有界等首次采集，再执行两用户 100ms 窗口，负载后先关闭记录器再读稳定账本。配置 25ms fixed-delay、32 次容量、2s 收尾。本轮预热／正式保留 2／1 条周期记录，成交 2／4，六笔订单与账本一致。

最终命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=LoadResourceRecorderTest,LoadResourceProbeTest,PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest -Dload.vu.evidence=F:\job_project\PulsePass_V2\.local\evidence\m5.1-recorder\short-run.json spotless:apply verify；显式 JDK 21 与 Docker Desktop Linux、Testcontainers 私有 MySQL。verify-green.log：2026-12-12 17:49:43 +08:00 BUILD SUCCESS，111 PASS（新单元 8、旧相关 103），0 失败／错误／跳过，格式、编译及打包通过，各轮不重复累加。

执行 python .local/evidence/m5.1-recorder/extract-results.py 实际 PASS，核对红绿、最终十份 XML、周期记录时序／容量／丢弃数、真实资源和交易数，归档 reports/、results.json。架构、Roadmap、性能记录、运行说明和测试报告已同步。短窗口与慢读可能留下覆盖空隙；初始读在窗口前，停止时在途读可能丢弃，不保证每个区间命中或取得峰值，交易 measurementComplete 不替代资源覆盖判定。

全量后端、前端／浏览器、在线模型、数据库容器 CPU／内存、正式运行入口、三档性能及 M6 本轮 NOT RUN。当前 HEAD 为 c8698354c24881e5d7edf476f8a408b318da1ae1，本轮工作未提交，不覆盖已有提交或用户改动。M5.1 仍进行中，下一行为为正式运行入口及隔离部署的资源记录，然后进入 M5.2。

## M5.1 第七个小步：可复现负载入口与默认 SMOKE

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-08、PP-11、PP-12。补入口模式规则、显式 Maven profile、PowerShell 启动脚本与隔离执行用例，连接已验证的意图、分类、VU、统计和采集支撑，不改生产交易、安全、迁移或前端。

先编写 PurchaseLoadOptionsTest 17 项及可编译骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadOptionsTest spotless:apply test。options-red.log：17 项未通过（13 断言失败、4 运行错误），原因均为 Load run options not implemented，非环境、编译或依赖失败。最小实现后同命令 options-green.log：2026-12-12 17:58:08 +08:00，17 PASS。

默认 SMOKE 为 2 VUs、1s 预热／2s 正式计时、每阶段 128 票种；FORMAL 仅支持 10／50／100，固定 10s／30s、默认每阶段 2048 票种。数据容量限定 32—8192，模式／档位／容量在分配自定义负载数据前校验；不读取或输出无关属性。脚本由仓库位置计算路径、可选 Maven 缓存，不固化本机 JDK 或缓存路径。只有显式 purchase-load profile 才执行 PurchaseLoadIT，普通启动及默认单元测试不启动负载。

PurchaseLoadIT 使用 Testcontainers 新建私有 MySQL、正式迁移及服务，生成 200 独立合成账号、一个热点活动、预热／正式互斥票种，每票种库存为 VUs。每名 VU 独立登录与准备 CSRF，计时内只作购票意图／HTTP／分类。保留原采集和交易门禁，负载及资源均收尾后读取稳定账本；逐新订单核对数据库用户、票种和金额，预热不得消耗正式票种。每次归档独立 UUID 目录，阶段结果先写入再断言，普通异常／断言失败保留 FAILED 和已有结果；不宣称硬杀进程一定执行 finally。

入口属于既有组件工程连接，未人为制造独立业务红灯。相关命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=PurchaseLoadOptionsTest,LoadResourceRecorderTest,LoadResourceProbeTest,PurchaseLoadSummaryTest,ClosedVuLoadTest,ClosedVuLoadHttpTest,PurchaseLoadResponseTest,PurchaseLoadResponseHttpTest,PurchaseLoadPlanTest,PurchaseLoadDataHttpTest,LedgerProbeRulesTest spotless:apply verify。related-green.log：2026-12-12 18:02:01 +08:00 BUILD SUCCESS，128 PASS（新 17、旧 111），0 失败／错误／跳过，格式、编译及打包通过。archive-related.py 实际 PASS，在后次执行前归档十一份 XML，不混入陈旧报告。

随后实际执行 scripts/run-purchase-load.ps1 -MavenRepository C:\Users\gank\.m2\repository，显式本机 JDK 21、Docker Desktop Linux；脚本使用默认 SMOKE。smoke-green.log：2026-12-12 18:04:26 +08:00 BUILD SUCCESS，Failsafe 入口 1 PASS，Surefire 参数 17 项重复 PASS，不与前面 128 重复累加。

运行 UUID 7a3b1185-33b1-42a4-b2f8-c2cce7b4f6a3，2 VUs、200 账号、256 票种，1s 预热成交 30、2s 正式计时成交 55，85 个新订单唯一且与数据库归属／金额／票种一致；库存与有效持有通过，资源周期读数 2／3 条，未耗尽容量。数据库版本／容器标识、池配置、JVM 最大堆、两阶段原始样本、统计、资源及账本在原始 .local/evidence/purchase-load/<UUID>/run.json。服务端、负载驱动和 JVM 采样共进程，部署限制明确，不称为独立压测机。

执行 python .local/evidence/m5.1-entry/extract-results.py 实际 PASS，核对红绿、十一份相关 XML和单独两份脚本 XML，复制 smoke-run.json，独立以 Decimal 重算速率／分位及累计账本计数，生成 results.json。架构、Roadmap、运行说明、性能记录和测试报告同步。SMOKE 中“正式计时”只指第二阶段，不等于 FORMAL 三档。

数据库容器 CPU／内存、三档 FORMAL、入口故障触发／硬杀归档、全量后端、前端／浏览器、在线模型及 M6 本轮 NOT RUN。当前 HEAD 为 c8698354c24881e5d7edf476f8a408b318da1ae1，本轮未提交，保护已有提交和用户改动。M5.1 仍进行中，下一行为为数据库容器资源记录及入口证据核对，再依次执行 M5.2 三档。

## M5.1 第八个小步：数据库容器资源与阶段退出

日期：2026-12-12（Asia/Shanghai），关联 PP-08、PP-12。新增 ContainerResourceProbe，只对本次 Testcontainers MySQL 读 stats；容器 ID 来自夹具，格式校验不冒充归属授权，没有外部地址或用户容器参数。生产业务、锁序、幂等、安全、迁移和前端均未修改。

先写 15 项 ContainerResourceProbeTest 与可编译骨架。红灯命令：mvn -B -ntp -f backend/pom.xml -Dmaven.repo.local=C:\Users\gank\.m2\repository -Dtest=ContainerResourceProbeTest spotless:apply test。container-red.log：15 项未通过（4 断言失败、11 运行错误），均因 Container resource sampling not implemented，非环境或编译失败。最小实现后 container-green.log：2026-12-12 18:12:59 +08:00，15 PASS。

适配器经现有 Docker Java 客户端发送 no-stream stats，等待结果最多 3 秒，关闭命令与回调而不关闭共享客户端。失败／超时／中断返回固定码与 null，保留中断。快照包含容器／系统 CPU 当前及上次计数、两次 Docker 时间、在线 CPU 数、内存 usage／limit、应用观测时刻。CPU 百分比按差分与在线 CPU 数计算，6 位 HALF_EVEN，单核 100%、多核可超过 100%；计数回退、时间无效、零系统差分或 CPU 数未知则不可计算。真实零值保留，原始异常与非法时间不回显。内存 usage 含缓存，不称为 RSS，配置 memory／nanoCPU／quota／period 另行归档。

为复用有界生命周期，将 LoadResourceRecorder 的样本载荷必要泛型化，调度算法不变，原八项生命周期测试及全部相关断言保留。PurchaseLoadIT 增加独立容器记录器、阶段前后快照和采样归属／内存校验；继续保留交易、JVM、池与账本验证。相关命令为此前定向列表前增加 ContainerResourceProbeTest，spotless:apply verify；related-green.log：2026-12-12 18:15:39 +08:00，143 PASS（新 15、旧 128），0 失败／错误／跳过，格式、编译及打包通过。archive-related.py 实际 PASS，先归档十二份 XML再运行入口。

实际再次执行 scripts/run-purchase-load.ps1 -MavenRepository C:\Users\gank\.m2\repository，显式 JDK 21 与 Docker Desktop Linux，默认 SMOKE。smoke-green.log：2026-12-12 18:17:34 +08:00 BUILD SUCCESS，入口 1 PASS、参数 17 重复 PASS，不与相关 143 累加。运行 42d1ac9d-6f66-47af-921d-6b8327e60548，预热／正式计时成交 25／41，容器周期样本 1／2，前后资源及配置齐全，66 笔新订单与稳定账本正确。

执行 python .local/evidence/m5.1-container/extract-results.py 实际 PASS，归档相关与单独脚本 XML、smoke-run.json、results.json，并从 Docker 原始计数独立重算 CPU。资源时间、口径、采样覆盖限制已写入设计和性能记录。超时与依赖故障仅作单元边界验证，未实际关闭 Docker或停止个人容器；不承诺底层传输一定可被强制中断。

M5.1 门禁完成，随后依次执行 M5.2 的 10／50／100 VUs FORMAL，当前先启动 10 VUs，不预填性能。Docker 故障注入、全量后端、前端／浏览器、在线模型和 M6 本步 NOT RUN；HEAD c8698354c24881e5d7edf476f8a408b318da1ae1，本轮未提交。

## M5.2：依次执行正式 10／50／100 VUs

日期：2026-12-12（Asia/Shanghai），关联 PP-06、PP-07、PP-08、PP-11、PP-12。M5.1 的容器资源和证据门禁完成后，按顺序调用已验证脚本，不新增业务实现或制造无意义红灯。

实际命令分别为 scripts/run-purchase-load.ps1 -Mode FORMAL -Vus 10、50、100，均附加 -MavenRepository C:\Users\gank\.m2\repository，显式本机 JDK 21、Docker Desktop Linux。每档一个不同 Testcontainers MySQL，200 个准备账号、4096 个票种、单热点活动、每票种库存为 VUs。登录／CSRF／数据准备在计时外，每档预热 10s、测量准入 30s，截止后不新发，收尾完成再读稳定账本。

| VUs | Maven 完成（+08:00） | 运行 UUID | 预热／测量成交 |
| --- | --- | --- | --- |
| 10 | 18:22:29 | 1eca15a3-ce23-4810-a049-5230d5a82f02 | 208／654 |
| 50 | 18:26:46 | 01b9fbf2-24f2-4c27-b5e8-626fae8062c5 | 259／786 |
| 100 | 18:30:37 | 74ad9b07-9cea-444d-962b-4856be1fba0c | 306／820 |

三份日志 formal-10.log／formal-50.log／formal-100.log 均 BUILD SUCCESS，每档入口 1 PASS、0 失败／错误／跳过；参数单元 17 每档重复 PASS，不累计成新增 51 项。配置与 Java 格式／编译／打包由脚本 verify 实际通过。前档 XML和原始结果在开始后档前归档，避免同名报告覆盖；每次数据库／运行 ID不同，不使用个人数据。

每个样本均为独立新确认订单；系统失败、业务拒绝、重放、处理中、认证／协议／传输未知全为零。测量阶段新增 654／786／820，合计 2260；连同预热三库共 3033。逐新订单核对数据库用户、票种和成交金额，阶段间无正式库存预占，库存边界、库存＋确认订单＝总库存及唯一有效持有均通过。

每档结束执行 python .local/evidence/m5.2/archive-run.py <VUs> <实际 UUID>，三次实际 PASS；保留原始 run.json、参数及入口 XML和 results.json。脚本独立重算速率、nearest-rank 分位及 Docker CPU，并核对所有样本时间、类别、唯一订单和账本累计。原始目录 .local/evidence/purchase-load/<UUID>/，每档副本在 .local/evidence/m5.2/vus-*。

## M5.3：瓶颈分析与必要修复判定

同日，关联 PP-08、PP-12，仅分析实际读数，不改实现。速率为 21.17／24.11／25.60 新订单/s，P95 为 1.42／3.14／5.12s；实际观测分母包含收尾，为 30.8911861／32.5962643／32.0353253s，没有将全部迟到成交除以名义 30s。池 max=10，活跃观测最大都为 10，等待为 0／40／90。并发提高伴随排队和延迟增长，吞吐增长有限，与统一活动锁和共享池边界一致；未采 SQL 锁等待或 I/O 剖析，不将延迟完全归因于单一原因。

资源快照中的容器 CPU 观测最大为 68.96／97.65／148.50%，按单核 100% 计，不能解释为整机 CPU 百分比。内存和池值为阶段采样生命周期的观测最大，非瞬时峰值保证；JVM 与负载驱动共进程，数据库位于同机 Docker Desktop。没有复现需要修复的业务缺陷，无额外业务代码或修复红灯；保留当前一致性基线，不为更高 RPS削弱规则。

## M5.4：相关回归与真实性检查、M5 退出

同日，关联 PP-12。此前相关 143 PASS（18:15:39）后，负载支撑及生产实现均未改；三档入口和参数重复回归已通过，不无因重复无关检查，也不将相关 143 冒称全量后端。本轮 git diff --numstat -- backend/src/main 无输出，确认未改生产业务。

实际执行 Docker 只读环境记录：Engine 29.9.2，16 逻辑处理器、8013565952 字节内存视图，Docker Desktop；原文保留 docker-environment.log。应用 Windows 11／amd64、Java 21.0.13.1、Spring Boot 3.5.7，数据库 MySQL 8.4.7。池 max／minIdle=10／10、连接获取30000ms、校验5000ms；每档 JVM 最大堆、容器配置限制及数据规模均在原始结果中，没有为不同档位改配置。

执行 python .local/evidence/m5.2/summarize.py 实际 PASS，核对三容器／UUID 不重复、Docker 容器 ID 与实际日志一致、原始文件 SHA-256 一致，生成 summary.csv 和总 results.json。各档的统计、Docker CPU 和稳定账本已独立复算；性能表、资源表、方法限制和运行索引写入 docs/performance.md，Roadmap、架构、运行说明、测试报告与 README 导航同步。

M5 门禁完成：三档真实负载、完整新交易、资源／池变化、账本一致性和真实性证据齐全。SQL 锁／I/O 专项剖析、独立压测机、性能多轮与置信区间、全量后端、前端／浏览器重跑、在线模型及 M6 本轮 NOT RUN。当前 HEAD c8698354c24881e5d7edf476f8a408b318da1ae1，本轮未提交；不覆盖用户已有提交。下一步严格进入 M6.1 干净环境启动，再做关键链路复现与独立审验。


## M6.1：干净源码副本、空库与打包启动

日期：2026-12-12（Asia/Shanghai），关联 PP-01、PP-11、PP-12。新增可选标准库 Python 审验入口 scripts/verify-clean-startup.py 和无秘密的 .env.example；修正运行说明中过期阶段描述，以及架构把推荐 Compose 误写为已经提供的表述。工程启动验证不新增业务规则，不制造业务红灯。

实际执行 python scripts/verify-clean-startup.py --maven-repository C:\Users\gank\.m2\repository，使用 Java 21、Node/npm、Docker Desktop Linux；复用主机工具链和依赖缓存。运行 c2990f74-1cee-4737-b996-d861fb59680b，在新源码目录重新 Maven verify（仅选择 ApplicationSmokeTest，1 PASS）、npm ci 和 npm run build。后端构建完成于 18:45:00 +08:00，结果证据落盘时间为 18:46:35 +08:00。

十项工程检查全部 PASS：新源码／新产物、后端与前端构建、私有空库、普通 JAR 七条迁移且不自动 seed、显式 seed 重复保留、真实 Vite 同源代理与未认证 401、普通 JAR 重启保留、所属进程停止和所属容器移除。账号203、活动1、票种2、订单0，重复操作比较计数、ID 累计与库存摘要。私有临时凭据文件已移除，cleanupErrors 为空；原有 5173 服务未停止，Vite 实际选择可用端口。

证据目录 .local/evidence/m6.1/c2990f74-1cee-4737-b996-d861fb59680b，包含 results.json、source-manifest.json、原始日志、reports 下冒烟 XML及原始 verified-app.jar（SHA-256：214531001476bbcfa29efb07eac39ff4db7b6debd032eb69f637cb30be89aa77）。未声称新机器、Compose、生产、在线模型或完整回归；下一步 M6.2。


## M6.2：关键链路与最终分层回归

日期：2026-12-12，关联 PP-01—PP-12、F01—F04、S01—S03、C01—C06、I01—I04、A01—A07。M6.1通过后在同一新源码副本执行完整 Maven verify，未加test筛选，另配置 agent.acceptance.evidence 导出安全场景。本机Java21／Docker和Maven缓存沿用前文，产品代码未修改，不制造新业务红灯。

backend-full.log：19:08:08 +08:00 BUILD SUCCESS，671项／72类，0失败／错误／跳过。执行 python .local/evidence/m6.2/verify-evidence.py --archive-backend，归档全部原始XML后才运行浏览器，防止冒烟报告覆盖全量证据。A01—A07本轮21场景均通过，businessRowsUnchanged为true；独立JVM恢复首PID42180、后PID15152，旧进程退出，原会话／订单恢复200，冲突409，库存49、订单1，已另存process-restart。

前端先有一次日志路径错误导致命令未启动，记录frontend-command-not-run.txt为NOT RUN，不作为测试失败或业务红灯。改用绝对证据路径后，在副本frontend执行 npm run test -- --reporter=json --outputFile=<本轮证据目录>/frontend-results.json、npm run lint、npm run format:check；18:51:48开始，156项／13文件PASS，lint／格式PASS。类型检查及构建在M6.1重新npm ci后已通过，产品文件未改，不重复构建。

随后实际执行 mvn -B -ntp -f <副本>/backend/pom.xml -Pbrowser-e2e -Dtest=ApplicationSmokeTest -Dbrowser.run-id=m62-final verify，附加本机maven.repo.local并把PLAYWRIGHT_BROWSERS_PATH指向已有缓存。19:10:16 +08:00 BUILD SUCCESS，真实Chromium8项PASS，无意外／跳过／重试；额外ApplicationSmokeTest1及LoginBrowserIT编排1分别PASS，不加进671。端口4173事前为空，真实后端／Vite代理／私有MySQL，接口未拦截。编排末尾库存及唯一有效持有通过。已查看本轮Agent窄屏与完整订单截图，明确MOCK／不完整／确定性回退状态，不冒称在线结果。

证据均在.local/evidence/m6.2：backend-reports、backend-results.json、frontend-results.json与检查日志、agent-cases、process-restart、browser、browser-reports、browser-smoke.xml和完整Maven日志。执行 verify-evidence.py --final 实际PASS：复算原始JAR哈希、216产品文件与根工作区一致、前端结果、21场景当前执行引用／JSON指针事实值及失败非零值、后端XML与8项浏览器统计。无生产业务修改、无需修复红灯。

## M6.3：证据复核、文档与交付收口

同日，关联PP-12。新增docs/audit.md，逐项列出P0、F/S/C/I/A的实现与测试证据、环境／命令、HEAD和未提交边界、AI辅助范围及人工核验未执行。修正运行说明八项浏览器入口和历史接口小步措辞、Roadmap里Compose的可选属性、测试报告顶端过期范围；README增加最终审验链接，原始业务正文保留。

再次实际运行M3.5 extract-results.py和M5.2 summarize.py，历史三轮／15场景与三档独立FORMAL证据PASS；只是复查归档，未重新运行并发或压测。只读docker ps核对两份最终Maven日志中的容器及M6.1私有运行容器，共41个所属MySQL标识均已移除，未停止其他服务。原始启动JAR单独归档，不能拿重打包JAR冒充原件。

最终文档链接、OpenAPI JSON、启动脚本语法、git diff --check与源文件／原始JAR哈希检查归档至final-state.json；HEAD仍为c8698354c24881e5d7edf476f8a408b318da1ae1，M5／M6尚未提交，没有自动提交／推送。M6与P0基本验收完成；在线LLM、新机器／生产／Compose／TLS部署、独立压测机、SQL锁／I/O专项、人工／第三方审查及可选录屏NOT RUN。既有Flyway版本提示及性能排队限制如实保留，不进入P1/P2。

最终 diff 检查首次发现本轮修改的测试报告范围行含 Markdown 行尾双空格；已移除该行多余空格后重验，不涉及业务代码或断言。


## L1：用户追加的本地初始化入口

2026-12-12，关联PP-01、PP-11、PP-12。用户要求初始化脚本、账号密码、启动及DeepSeek配置和可视化压测，先在Roadmap补充L1—L4顺序。新增scripts/init-local.ps1及local_runtime.py工程包装，复用已有Flyway、非Web seed和BCrypt实现，不新增业务或第二套手写SQL，不制造业务红灯。

实际执行init-local.ps1，显式选择本机Java21和Maven缓存；新建带本项目归属标签的MySQL8.4.7及持久卷，随机本机数据库端口、合成初始密码。连续两次初始化后只读核对203账号／1活动／2票种／0订单；后续数据库停止恢复又执行第三次，数据保持，密码未被重置。密码只在初始化终端按用户要求输出，运行状态位于Git忽略的.local/dev/runtime.json；临时mysql-private.env已删除。此步使用已构建且比main/pom新的JAR，未声称重新构建或执行后端全量测试；缺失／过期产物时包装才运行ApplicationSmokeTest verify。

## L2：本地启停、网址与在线配置

同日，关联PP-01、PP-09—PP-12。新增start-local.ps1、stop-local.ps1；普通启动不seed，后台子进程使用隐藏窗口，等待真实后端／Vite代理就绪再输出地址。端口8080／5173已占用，实际使用8081／5174，未停止原服务。先后验证前后端停止／重启，以及所属数据库停止后重启，持久卷保留；最后保持本次服务运行。脚本记住所选Java21路径，不将本机绝对路径写入源码。

通过真实Cookie＋CSRF、实际Vite代理分别登录demo-admin及demo-user-1／2，核对ADMIN／USER和当前身份；匿名me401、公开活动与页面200通过。证据.local/evidence/local-scripts/login-results.json、verify-login.py、runtime-results.json。当前服务明确MOCK；启动默认REAL，支持隐藏输入、PULSEPASS_LLM_API_KEY或DEEPSEEK_API_KEY，默认deepseek-chat；Key不作为命令参数、不保存到状态或前端环境。用户未提供真实Key，在线调用NOT RUN，不用假Key冒充在线验证。

## L3：压测状态投影与只读可视化

同日，关联PP-08、PP-12。先写9项状态规则测试和可编译骨架，python -m unittest discover -s scripts -p test_load_dashboard.py实际红灯9项均因Load dashboard status projection not implemented，非环境失败。最小投影后9项绿灯。覆盖运行中临时FAILED不误判、Maven失败覆盖临时PASS、最终证据缺失不成功、只计真实purchase_completed日志、不回显日志秘密、未知指标不补零、测量摘要不混预热。工程HTTP／页面复用此投影，不修改PurchaseLoadIT或产品指标口径。

新增run-load-dashboard.ps1、stop-load-dashboard.ps1、load_dashboard.py和只读HTML；仅绑定127.0.0.1，默认8090。每次独立输出目录和新Testcontainers数据库，Maven purchase-load profile只执行参数17项及负载入口1项；负载始终MOCK，不接演示库。页面从完成日志及阶段归档展示状态、计数、累计图、测量RPS／新成交／P50／P95／P99，失败门禁真实，未知显式。阶段仅声明可观察到的范围，不伪造精确进度。

第一轮SMOKE运行83c0a5fb-9aa8-4415-90d7-aaeb3ad9db65的看板包装，预热32／测量40新成交、P95 459.7543ms，所有门禁通过。真实Chromium桌面及390px窄屏、页面无脚本错误、实际数值展示通过，截图已查看；未拦截状态接口。首次普通沙箱访问本机8090超时，属于网络访问环境限制；授权读取后实际RUNNING、新成交32及最终PASS可见，未把超时记为业务红灯或篡改结果。

补充进程归属缺陷复现：保存的创建时间未知且当前查询同为None时原包装会尝试taskkill。先写3项归属测试，process-guard-red.log实际1失败／2通过；随后禁止未知创建时间授权终止，python-green.log合并12项PASS。PID复用不终止、相同PID及创建时间才终止所属树。同步在环境中隔离DeepSeek别名、原子写看板状态，并修正窄屏表格与单点图显示；后端业务／事务／锁／幂等／Agent实现未修改。

停止第一轮看板后，第二轮实际启动af28b906-493e-4033-8c63-811e3d8202b6包装，底层负载UUID2ceb4d8f-e1c4-4741-b86f-9a5b8d63c252。19:34:08 +08:00 BUILD SUCCESS，参数17重复PASS、负载1PASS；预热16／测量19，测量阶段RPS9.098005、P95为526.3018ms。该SMOKE不是FORMAL性能报告，不和历史三档作容量对比。第一轮证据保留first-smoke；第二轮JSON、原始Maven日志／run.json及两份XML均归档。verify-dashboard.py独立比较看板测量值与原始MEASURED，并核对累计日志新成交等于预热加测量；真实Chromium再次桌面／窄屏PASS，查看了最终截图。

## L4：交付记录与检查

同日，新增docs/local-quickstart.md，说明初始账号来源、持久库、端口选择、启停、Key隐藏配置、MOCK／REAL、单档FORMAL参数及看板真实口径；.env.example只有占位说明。README、架构、运行、Roadmap和测试报告同步。当前网址：前端http://127.0.0.1:5174，后端http://127.0.0.1:8081/api/events，看板http://127.0.0.1:8090。

最终只读验证本次前后端PID及创建时间仍匹配、前端与公开API200、临时凭据文件移除、第二轮负载MySQL已自动清理，演示库仍203／1／2／0，未受压测影响，runtime-results.json PASS。本轮Python12项、两次SMOKE入口／参数及真实新看板浏览器验证均PASS；完整671／156／8系统回归、三档FORMAL重跑、真实在线模型本轮NOT RUN，未冒称重跑。历史M6审验保留当时文件快照范围，新追加脚本以本节和.local/evidence/local-scripts为准，未自动提交／推送。


## D1：用户配置 DeepSeek 后的实际失败诊断

2026-12-12，用户要求直接检查后端。只读核对当前REAL／deepseek-chat，管理员登录、公开目录及管理员本地诊断正常，服务／数据库UP、池可用。未读取或输出API Key，未重启或改写现有服务。首次触发在线Agent被自动审批拒绝，因可能向供应商发送本地诊断数据；请求明确授权后，用户回复“允许这一次在线健康查询”，仅实际执行一次健康问题。

实际响应FAILED／REAL／DETERMINISTIC，约10.063秒，限制明确模型等待超时，工具证据0。不能据此判定Key无效、额度不足或供应商HTTP错误，因为未取得该层返回。源码默认模型阶段10秒，真实适配器另有不可通过现有环境配置放宽的10秒上限；仅增加环境中的阶段预算不能解除适配器硬上限。此次只诊断，没有修改业务或宣称修复。

不含Key、HTTP问题或本地数据的公共域名检查：一次TCP／TLS握手成功（总21.188秒）；分段复查中DNS11.078秒，随后TCP连接超时，未进入TLS。这说明本机链路存在解析／连接延迟或不稳定，不能由此独断Java全部耗时的唯一原因。原始本地诊断、在线安全响应与网络结果保存在.local/evidence/deepseek-diagnosis，results.json标记DIAGNOSED_NOT_FIXED，Key有效性NOT DETERMINED。没有追加在线调用、修改DNS／代理、绕过TLS证书或放宽测试。业务代码、启动配置、完整回归本轮未改／NOT RUN。


## D2.1：关闭活动只读状态的可理解性

2026-12-13，PP-02、PP-10、F01/F03。用户报告管理活动控件全黑不可操作。只读访问当前管理员活动列表确认唯一活动id1已CLOSED，按README发布后冻结、关闭后不可重开规则，不能解除时间／票种编辑保护。先补组件测试：关闭状态原因可见、字段及添加票种禁用、新建活动仍可创建可编辑草稿。readonly-red.log实际1失败／5通过，失败因缺少只读解释；最小模板提示与控件亮色／禁用灰色样式后readonly-green.log6通过。保持后端状态规则、权限和锁序不变。

首次定向测试因前端工作目录下相对日志路径错误未执行，NOT RUN；修正根目录日志路径后才获得上述真实红灯。没有将环境错误当作TDD红灯。最初根目录格式器命令未执行目标文件／后续缓存查找被中止，NOT RUN；最终从frontend使用项目内Prettier检查通过。

## D2.2：草稿时间提示与原值验证

同日，PP-02、PP-10。用户提供北京时间2026-12-13 10:35开售、10:36停售、2026-12-14 10:35活动开始，满足现有规则。先补原值转换与结束等于活动开始两个补充用例（已有实现即通过，不追认为缺陷红灯），再补停售早于／等于开售、停售晚于活动三项提交前校验用例。schedule-red.log3失败／8通过，因非法时间仍进入API；仅在前端增加与后端一致的关系校验，分情况指出错误且表单保持可修改，schedule-green.log11通过。

字段按售票开始→售票结束→活动开始排列，说明北京时间与start<end<=event规则，后台错误映射显示完整约束。合法原值提交UTC为02:35／02:36／次日02:35，没有修改后端时间规则。原请求109d54ac-c001-4178-8f66-6eef9ac3557d的输入未保存在日志，不能据此断言原填错或已发现后端转换缺陷；当前原值的真实保存结果另见下一步。

## D2.3：真实浏览器、接口与相关回归

同日，npm --prefix frontend run test全量13文件／162项PASS；build含类型检查、lint、format:check均PASS，证据frontend-full.log／build.log／lint.log／format.log。新增e2e/admin.spec.ts在实际浏览器、Vite代理、真实认证及全新MySQL上输入原值，先验证非法关系不会发出创建请求，修正后创建HTTP201、持久化读取核对UTC字段，继续添加票种及编辑草稿成功。不是Mock网络响应，也未向用户现有数据库写入测试活动。

实际Maven browser-e2e verify先选择EventDraftHttpTest、EventScheduleTest、EventStatusTest，相关8＋12＋20共40PASS，原始XML已单独归档。首轮浏览器8通过／1失败，因新场景增加第二个草稿后旧票务测试的“管理此活动”选择器匹配两项；保留全部断言，改为按当前测试活动名定位，不用first绕过目标归属。首次失败日志／wrapper XML保留。

随后仅选择ApplicationSmokeTest重新browser-e2e verify，2026-12-13 10:44:38 +08:00 BUILD SUCCESS，真实Chromium9PASS，额外启动1及Java编排1各PASS，不重复加进40。原票务闭环增加关闭后解释／禁用及新建可编辑断言，全部通过。最终截图与JSON位于.local/evidence/m1.5/browser/admin-usability-final-2，相关日志、40项XML及results.json在.local/evidence/admin-usability。全量后端、压测及在线LLM本轮NOT RUN。

## D2.4：当前实例与交付记录

同日，只读打开用户当前5174前端，真实管理员登录后验证关闭提示和灰色禁用态、新建草稿可编辑，业务写入0；live-ui.json PASS，live-readonly.png和live-new-draft.png，已查看只读截图。Vite热更新已生效，不重启含用户Key的REAL后端，不读取Key，不改变既有活动／库存／订单。补充Roadmap、架构、运行与测试报告。原HEAD a6860293688eabd52d9e3fa5fde2e41528bb6d33，保留已有实施日志改动，不自动提交。


## D2 版本恢复（用户明确指定）

2026-12-13，按用户引用的162／40／9已验证版本恢复。先检查HEAD a6860293688eabd52d9e3fa5fde2e41528bb6d33及当前差异，完整备份23个源文件／文档和before.diff，再撤回D2之后的R1—R4重新开启接口、状态、前端按钮／请求／测试、契约修订及启动包装改动；保留D2只读说明、禁用样式、时间顺序／校验和原值真实浏览器用例。撤下的功能文件及测试保存在备份中，不为获得绿灯删除D2有效断言，也不制造新业务红灯。

在独立源码副本使用锁定依赖、Java21、Testcontainers私有MySQL及MOCK完成回归：前端162／13文件PASS，相关后端40／3类PASS，真实Chromium9及编排1各PASS；类型、构建、lint、格式通过。首次前端测试13个fork启动超时、实际0用例执行，保留原始日志；不变更测试／预算，以正常权限重跑162全部通过。当前217个产品文件SHA-256与验证副本一致，归档恢复后可执行JAR。

备份、原始日志、XML／浏览器JSON、217文件清单、恢复范围及results.json在.local/evidence/restore-d2/5ad6a958-38c9-4eb0-bbd5-1a65047b0158。没有修改用户开发库、活动状态、库存、会话凭据、DeepSeek Key或配置，没有重启REAL服务或调用在线模型；恢复前的运行后端仍为10:30启动的原版本。完整后端全量、压测、在线LLM本轮NOT RUN。未自动提交或推送。


## D3：初始化误用普通JAR的修复

2026-12-13，PP-11／PP-12。用户在scripts目录执行init-local.ps1失败，原始seed.log明确“没有主清单属性”。检查实际JAR仅含Maven普通清单且无BOOT-INF，mtime却新于main/pom；D2恢复后只看mtime的包装误将未完成重打包产物当成可执行包。这是恢复时遗漏的工程产物检查，不是数据库或账号错误，也不恢复R1—R4重新开启业务。

先补4项工程行为测试：较新普通包／损坏包必须重建，当前有效Boot包复用，Maven成功但未产出可执行包也拒绝。red.log实际7项中3失败／4通过，原因是坏包被跳过且无构建后检查。最小修复增加Boot布局及Main-Class／Start-Class验证，并在构建后复查；全部Python16项PASS，保留原12项断言。只改local_runtime.py与对应测试，无业务、迁移、锁序、权限或模型实现变化。

实际重跑初始化：触发Maven verify，真实MySQL ApplicationSmokeTest1 PASS，11:25:04重新打包有效JAR；原有开发库显式seed成功。随后在用户同样的scripts目录直接运行init-local.ps1再次成功、没有重复构建。账号密码只在本地初始化终端按原契约输出，证据日志脱敏。前后五张业务表完整有序查询摘要及合成密码摘要一致，账号、活动、票种、订单和幂等记录未重置。

证据.local/evidence/init-jar-repair：原始失败、red／green.log、构建／冒烟XML、两次初始化日志、before／after摘要及results.json。只读快照命令首次用了不存在列名，读取失败且没有数据副作用；按实际request_key列更正后才取得基线，未将此误记为业务红灯。没有清库、删卷、读取API Key或启动／调用在线模型；完整前后端回归／浏览器／压测本轮NOT RUN，既有D2功能保持。此工程补丁是对本次初始化故障的必要修复，不属于重新引入被撤回功能。


## D4.1：显式本地数据重置的目标保护

2026-12-13，PP-11／PP-12，用户要求新增数据库数据重置脚本。独立新增reset_local_data.py与reset-local-data.ps1，不把清空加入普通初始化／启动，也不实际重置当前用户库。先写归属规则：精确owner、容器名／ID、标签、MySQL8.4.7、数据库／账号、命名数据卷、loopback绑定和运行状态。首次拒绝测试仅断言RuntimeError会误接收NotImplementedError，强化为明确拒绝消息后重新运行真实红灯：9项全部失败（8断言、1缺失实现错误）；最小目标校验后9PASS。

## D4.2：确认、备份与清空流程

同日，先补5项预览／交互取消／错误确认／运行中应用拒绝／备份失败不删除的编排行为测试；workflow-red.log5失败、既有9通过。最小实现后14PASS，合并已有脚本共30PASS。测试不放宽已有断言，归属用例不重复累计。

只接受当前runtime.json所属本地实例，检查已知InnoDB表及无其他数据库连接；确认文本必须完整匹配RESET加容器名。只有明确确认后才检查JAR并生成mysqldump备份，备份失败不执行DELETE。按外键顺序单事务删除会话、Key、订单、seed标记、票种、活动、账号，不关闭外键、不删除卷／表或Flyway历史，也不重设自增值。再显式seed默认203账号、1活动、2票种和60张库存；复用保存的初始合成密码、刷新演示售票窗口，清除旧会话与历史。删除和seed是两阶段，seed失败会保存initialized=false、说明备份和重试入口，不伪报整体成功。

## D4.3：临时MySQL、真实订单及备份恢复验证

同日，单独创建随机UUID归属的MySQL／卷，确认不同于当前开发实例；使用打包JAR和真实USER登录、CSRF及HTTP制造取消1笔＋确认1笔、成功Key2条和会话。运行中reset拒绝；停止本次子进程后预览／错误确认不修改数据且不产生备份。用实际DELETE SQL在COMMIT前注入失败，真实MySQL回滚全部删除，数量不变、外键始终开启。

首轮真实重置和重新seed通过，但备份恢复验证夹具遗漏mysql无表头参数，解析COUNT(*)列标题时报错；保留integration-first.log和FAILED结果，未修改产品断言。修正夹具为-N -B，并加强到全部八张数据表完整有序行值比较，在另一全新私有实例重跑。最终integration-results.json PASS：203账号／1活动／2票种／库存60全可售、订单／Key／会话0；Flyway历史完全一致，初始合成密码配置保留；SQL备份恢复到同容器独立空schema后，全部原行及计数与重置前一致。两轮仅清理本次随机归属容器／卷，用户runtime状态文件哈希不变，没有清空或接管用户数据库。

## D4.4：使用入口与边界记录

同日，在用户当前环境仅执行PowerShell --preview，因当前应用仍在运行被安全拒绝，没有执行备份、DELETE或seed；actual-preview.log保留。全Python30项、PowerShell语法、独立真实MySQL重置／回滚／完整备份恢复通过。证据.local/evidence/reset-local-data；备份含账号摘要／会话，仅置Git忽略的本地目录，不打印实际凭据。原开发库未重置，服务未被此脚本自动停止，API Key与模型配置未改。完整前后端业务回归、浏览器、在线模型及压测本轮NOT RUN；此功能为用户手动确认的离线工程运维入口，不向只读Agent或产品HTTP API开放。


## D5.1：REAL Agent 失败分层定位与预算修复（PP-09／PP-12）

2026-12-13，使用用户明确授权的临时Key，只查询服务／数据库健康。Python最小请求HTTP200；Java默认HTTP/2为HTTP200／0.589秒，HTTP/1.1为HTTP200／0.462秒，DNS约0.01—0.02秒；这证明本次Key和访问链路可用，不证明所有历史网络时刻或IPv6专用链路。使用产品编码器、完整提示词和五个工具Schema的首轮真实请求HTTP200／tool_calls，decode通过，get_system_health，耗时11.7256172秒；原模型阶段及适配器10秒上限会提前取消该有效响应。原运行实例也曾1.782秒COMPLETE，故具有波动性，不能断言每次都失败或将所有历史MODEL_FAILED归同一原因。

先补超过10秒但仍在15秒调用预算内的HTTP夹具测试，保留原500毫秒超时与取消断言；同步描述60秒整体／30秒模型／3秒工具的默认配置。定向32项红灯为2失败＋1错误，原因是旧默认值和适配器10秒取消；最小修改后32PASS。适配器保护上限改60秒，始终服从调用方和共享剩余预算，连接3秒、大小限制、无重试／重定向不变。首次隔离相关回归215PASS。原始timeout-red.log、timeout-green.log、related-verify.log位于.local/evidence/deepseek-full。

## D5.2：模型字段格式不匹配的复现与修复（PP-09）

延长预算后的独立临时REAL健康请求仍INCOMPLETE／DETERMINISTIC，耗时12.328秒，已取得成功健康证据。仅记录响应结构及校验元数据的临时探针确认：JSON和证据ID合法，但field为status、service、database，缺少JSON Pointer所需的/前缀，事实校验拒绝按设计安全降级。未放宽FactVerifier、声明解析或成功状态条件。

先在AgentConversationTest的既有契约断言追加JSON Pointer、必须以/开头及禁止错误路径的要求；pointer-red.log为20项中1FAIL，明确缺少这些约束。最小修复系统指令与示例，pointer-green.log为20PASS。临时探针在线复验12.234秒，COMPLETE／REAL／VERIFIED_CLAIMS，1条SUCCESS健康证据，/status、/service、/database共3事实均匹配本次证据及时间。元数据final-format.json各factCheck均PASS；成功响应另存instrumented-fixed-real-response.json。本小步结束即停止所创建临时进程，原服务和Key未变。最终独立构建及无探针JAR复验另见后续记录。


## D5.3：最终隔离回归、可执行包与无探针在线验收

2026-12-13 12:18:20 +08:00，verification-final独立源码副本执行Maven verify（Java21，Docker Desktop，选择器Agent*Test,*ModelAdapterTest,ModelConfigurationTest,ReadOnlyTool*Test,ToolCatalogTest,EvidenceLedgerTest,FactVerifierTest,TrustedAnswer*Test）：18类215PASS，0失败／错误／跳过，Spotless／编译／可执行打包通过。217个源码文件SHA-256与当前工作区一致；JAR入口和四个修复类均核对通过，final-source-manifest.json、final-regression-results.json及final-verify.log保留证据。未覆盖正在使用的根目录JAR。

直接java -jar最终包启动随机本地端口，无诊断包装器，真实管理员Cookie＋CSRF调用官方DeepSeek，只允许健康查询。结果12.157秒COMPLETE／REAL／VERIFIED_CLAIMS，1条成功证据、3事实，逐项核对/status、/service、/database的值、当前证据ID和采集时间。fixed-real-response.json、fixed-real-results.json为安全结果。临时服务已按PID＋创建时间停止；原28328／42144进程仍匹配归属，前后端HTTP200，原Key未读取或替换。最后只读归属核对夹具首次将processes列表误当字典而退出，修正读取方式后核对通过，无服务写入或结果伪造。

设计、运行说明、预算样例和本地排查指南已同步；git diff --check通过（仅既有LF/CRLF提示）。前端未改，本轮浏览器／前端全量、完整后端全量、压力测试及其他在线问题类型均NOT RUN，215项是相关回归而非全部系统。已运行服务不自动加载源码或终端Key，正常stop-local／start-local后用自己的Key加载修复，不需init/reset。原数据未清空；在线只读取健康，认证产生正常会话。


## D6.1：压测状态发布与管理员只读接口（PP-08／PP-10／PP-12）

2026-12-13，确认原压测在独立进程和Testcontainers MySQL中运行，日常管理员监控只读本实例指标，因此不显示独立压测计数。用户追加管理员端观察需求，先更新Roadmap，再逐步实现。维持数据隔离，不将负载指向用户库。

Python发布先补骨架并运行测试，旧RUNNING快照未被替换为PASS，1FAIL；最小实现原子admin-state.json发布，原9项加发布1项共10PASS。后端LoadObservation先补空实现，4用例中出现预期失败：未配置、真实字段与过期行为缺失；最小实现有界64KiB读取／白名单投影、未知／损坏明确不可用、RUNNING十秒停更标记，4PASS。HTTP先测试管理员读取、匿名401／USER403及业务计数不变：原路由不存在404，2项中1FAIL；增加GET/no-store接口后连同原DiagnosticsHttpTest共9PASS，真实隔离MySQL、会话、CSRF与业务指标核对。状态目录的本地启动配置也先1FAIL，再最小补齐后通过。

证据.local/evidence/admin-load：python-red/green.log、backend-red/green.log、http-red/green.log、runtime-red.log；不通过匿名HTTP读取本地文件，不让用户传路径／URL，不输出日志、密码或Key。退出不执行压测或清库。

## D6.2：管理员监控区域与自动刷新（PP-10）

前端API先6FAIL，随后固定同源GET、no-store、取消和返回结构验证使6PASS；独立LoadPanel骨架先7FAIL／1PASS，实现2秒轮询、120次变化采样、跨runId趋势重置、正式指标未知值、停更／断连／失败、卸载取消、401/403清空停读后8PASS。MonitoringPanel集成先1FAIL／13PASS，加入子区域后前端全量177PASS；类型检查／生产构建、ESLint通过。Prettier检查最初因命令工作目录未应用frontend配置而1文件不合规范，使用frontend本地配置重排后全量格式通过。证据api-red/green.log、ui-red/green.log、monitor-red.log、frontend-all.log、frontend-build.log、lint.log、format.log。

## D6.3：运行中Windows JAR冲突与构建隔离

首次真实压测联调在重打包处FAIL：Unable to rename运行中的根目录JAR，未进入正式压测，管理员页面如实显示构建失败，保留run 6e1b43b9-93f7-4307-a95a-3c2c06ea7cf9的maven.log和首次核对失败证据。停止本次临时浏览器以触发自有服务清理，没有停止原服务。新增构建源复制测试，空实现仍使用根backend导致1FAIL；最小增加每次workspace/backend源码副本，排除target和私有配置，命令只向副本打包。Python全量33PASS。

第二次run b197e2e2-ce1f-4a99-a72d-de397b95677b短压测实际PASS：62笔累计新成交、MEASURED 32笔、15.72353 RPS、P95 677.2356ms；浏览器已经观察到运行和通过，但核对夹具遗漏APIRequestContext baseURL，抛Invalid URL，不冒称完整浏览器链路通过。修正夹具，不改产品断言；完整重跑验收另记。所有轮次只创建并清理临时进程，压测始终自己的MySQL，原Key未读取或修改。


## D6.4：完整真实链路、可视化与最终边界

第三轮run 6a7f1112-08f9-4640-b75c-aa66beee8bd7真实SMOKE 2VUs于2026-12-13 15:52:49 +08:00 BUILD SUCCESS，独立构建／MySQL／持久化门禁PASS。Chromium真实管理员登录，42次响应采样观察RUNNING→PASS，核对页面、管理员API、dashboard-result.json的runId、全部counts和MEASURED汇总一致：累计新成交82（含预热），MEASURED请求／新成交46、22.504669 RPS、P95 328.0023ms、系统失败0。日常实例诊断购票请求仍0，证明未向其灌入压测计数。integration-results.json、browser-results.json与独立run归档保留实际结果，不将短压测冒称正式性能验收。

桌面1280和手机390宽度均无横向溢出，截图已检查；最后仅修正标题与刷新按钮宽度，再以相同真实已结束快照复查两种尺寸，无需重复运行负载。visual-results.json／visual-integration.log和admin-desktop/mobile.png为最终样式证据；该次仅观察最终状态，不替代之前42次实时链路验证。所有本次临时前后端和看板已停止，final-integrity.json确认原进程仍在、前后端HTTP200，后端源码与成功隔离构建一致。原数据和DeepSeek配置未改。

最终Python33、后端相关9、前端全量177PASS；类型／构建、ESLint、Prettier和git diff --check通过。未重复运行全量后端、原全部浏览器用例、10／50／100正式压测、在线模型，均NOT RUN。当前旧后端须正常stop-local／start-local加载新接口和配置；刷新前端不能更新后端。新增状态文件只有新压测脚本才发布；旧看板需结束并停止后再启动新版本，不自动打断用户运行。正常启动不清库，压测不污染日常业务指标。


## D7.1：健康结论先于事实明细（PP-09／PP-10）

2026-12-13，检查AgentConversation→TrustedAnswerAssembler→AgentPanel链路：模型按设计仅允许claims，前端已正常展示answer；缺陷在组装器只输出render(fact)列表，缺少解释。先更新Roadmap，再补公开assemble行为的5项测试（正常、数据库访问异常、部分／未知、冲突快照、失败／恶意文案），先4FAIL／1PASS；最小引入应用基于已校验facts生成健康结论，连同原组装14项共19PASS。三健康字段齐全UP才正常，任一DOWN指出异常，缺失／未知／冲突明确不足，不推断根因。保持证据、时间、输出模式及降级状态；不显示模型原文，不改DeepSeek配置。

## D7.2：成功率、连接池和库存解释

追加5项（含综合健康前缀），首次因格式器先前移除未用List导入而编译失败，不记业务红灯；补齐导入和完整综合证据后10项中4FAIL，分别缺少成功率／零分母／池与库存说明。最小增加基于当前facts的比例和口径、连接等待／满额的边界、筛选库存的可售条件。首次绿灯尝试38项中1FAIL，排查为库存夹具缺少page／size／items，被既有EvidenceLedger正确拒绝；补全真实契约的分页与票种字段，不放宽证据验证或断言，最终38PASS（解释10＋组装14＋事实校验14）。原始health-red/green.log、other-red.log、other-green.log及other-green-final.log保留在.local/evidence/agent-explanation。

最终解释完全由已验证事实生成，追加在原明细之前；不增加外部调用，不修改协议或业务交易。HTTP正常／模拟数据库访问DOWN的直接结论与浏览器输入输出验证在后续独立副本进行；该层属于补充回归，不将其追认为此前TDD红灯。


## D7.3：真实HTTP、浏览器与最终回归

2026-12-13 16:18:23 +08:00，独立源码副本Maven verify完成：19类227PASS，0失败／错误／跳过。包括新增HTTP正常／访问DOWN两场景（正常来自真实MySQL健康探测，DOWN为明确的RuntimeDiagnostics依赖替身），以及原认证、CSRF、工具白名单、超时、注入、伪造证据及可信回答回归。格式／编译／可执行打包通过，228个源码文件SHA-256与当前工作区一致，未覆盖运行中的JAR。证据verification/backend/target/surefire-reports、verify.log、source-manifest.json及results.json。

同次browser-e2e仅选择既有administrator workbench场景并增加结论断言：真实隔离MySQL、HTTP、Cookie、CSRF及Chromium，模型为明确MOCK；管理员输入“系统现在正常吗”，响应与页面均以“结论：本次采集时系统状态正常”开头并说明服务／数据库访问正常，原事实、引用、限制、完整性状态继续保留。默认MOCK回退仍INCOMPLETE，不假冒在线成功；退出清除、USER拒绝、桌面／390窄屏亦沿用原有效断言，浏览器1PASS、编排1PASS。截图已目视检查。浏览器证据verification/.local/evidence/m1.5/browser/D7。

前端首次全量运行因fork runner启动超时，15个环境错误、无用例执行，保留frontend-test-first.log；未修改产品或断言，限制2个worker后全量177PASS。类型／生产构建、ESLint、Prettier及git diff --check通过。测试环境错误不追认为业务红灯。完整后端、其他浏览器场景、正式压测和在线DeepSeek本轮NOT RUN；新逻辑位于模型之后，不新增供应商调用，未读取／替换原Key或清库。原运行后端不会自动加载源码；正常stop-local／start-local后生效，无需重置数据。
