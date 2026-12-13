# PulsePass 阶段测试报告

日期：2026-12-12（Asia/Shanghai）  
范围：M1—M6 完成；最终后端全量 671／前端 156／真实浏览器 8 PASS，P0 基本验收通过，在线模型等未验证项见 [审验报告](audit.md)。下文旧阶段数字保留各次实际执行范围。
环境与执行过程：[实施日志](development-log.md) · [运行说明](running.md)

## M1.1 工程基础

| 检查 | 结果 | 实际证据 |
| --- | --- | --- |
| Java 21 格式、编译、可执行 JAR | PASS | Maven verify BUILD SUCCESS |
| 后端随机端口 HTTP 启动冒烟 | PASS | ApplicationSmokeTest：1 项通过，未知路由返回 404 |
| Vue 入口组件挂载 | PASS | App.test.ts：1 项通过 |
| 前端严格类型及生产构建 | PASS | npm run build，vue-tsc 与 Vite 成功 |
| 前端静态检查 | PASS | npm run lint，0 警告 |
| 前端格式检查 | PASS | npm run format:check，全部匹配文件通过 |

这是工程验证，不包含登录、交易或真实浏览器链路证明。

## M1.2 MySQL 迁移

先运行迁移测试，观察到用户表不存在导致失败，再增加 V1 用户表迁移。Docker API 环境错误与中间断言类型错误均保留在实施日志中，不宣称首次即通过。

| 测试 | 结果 | 验证内容 |
| --- | --- | --- |
| emptyDatabaseMigratesAndRepeatedMigrationPreservesExistingUser | PASS | 新临时库通过启动迁移；再迁移执行数为零，已有用户角色保留 |
| usernameMustBeUnique | PASS | 重复账号被数据库拒绝 |
| roleOutsideUserAndAdminIsRejectedByDatabase | PASS | 非法角色触发 MySQL CHECK 错误码 3819，非法记录数为零 |
| ApplicationSmokeTest 回归 | PASS | 连接真实 MySQL 并完成迁移后，HTTP 入口仍能启动和响应 |

最终后端共 4 项通过，0 失败、0 错误、0 跳过；编译、格式及打包通过。测试使用 mysql:8.4.7，临时独立数据库，不复用已有容器。原始报告位于 backend/target/surefire-reports/；红灯与最终文本快照位于 .local/evidence/m1.2-red/、.local/evidence/m1.2-green/。这些输出为本机可再生证据，未作为源码提交。

## M1.3 测试账号与可重复初始化

| 测试组 | 数量 | 结果 | 验证内容 |
| --- | --- | --- | --- |
| SeedOptionsTest | 9 | PASS | 空值、空白、短密码、BCrypt 字节上限、压测数量上下界、有效边界及描述不暴露密码 |
| DemoAccountSeederTest | 4 | PASS | ADMIN／两个 USER、独立可验证 BCrypt 摘要、200 个独立压测用户、重复及增减数量保留数据、角色冲突事务回滚 |
| SeedConfigurationTest | 3 | PASS | 普通模式无初始化入口、seed 默认 200 个压测用户、缺少密码不调用写入服务 |
| SeedStartupTest | 2 | PASS | 普通真实启动不自动生成账号；显式真实启动生成指定账号，第二次启动数据不变 |

三个行为小步均先运行测试观察预期失败，再实现并运行通过，详见实施日志。最终 mvn verify 完成 22 项后端测试，0 失败、0 错误、0 跳过，包含 M1.1／M1.2 四项回归；格式、编译、打包 PASS。初始化数据库验证均使用独立 mysql:8.4.7 临时容器，不操作已有数据库。

原始执行日志位于 .local/evidence/m1.3/，最终 JUnit 文本快照位于 .local/evidence/m1.3/reports/。前端未修改，本次不重复运行前端检查，M1.1 表格保留当时的实际结果。初始化 JAR 的独立终端进程验证为 NOT RUN，已执行真实 Spring Boot 非 Web 上下文初始化集成测试；完整浏览器链路尚未建立。

## M1.4 后端认证与授权

| 测试组 | 数量 | 结果 | 验证内容 |
| --- | --- | --- | --- |
| AuthenticationHttpTest | 7 | PASS | 未认证 JSON 401、真实账号登录及当前身份、错误凭据／不存在账号／注入式用户名、伪造身份无效、内部依赖错误 503 且无泄漏 |
| SessionPersistenceHttpTest | 3 | PASS | 登录换会话 ID、MySQL 持久化身份、30 分钟空闲超时配置、退出及旧 Cookie 失效、持久化过期拒绝 |
| SessionRestartTest | 2 | PASS | 关闭并重建真实 HTTP 应用上下文后恢复会话；Secure／HttpOnly／SameSite Cookie 配置 |
| CsrfHttpTest | 9 | PASS | 令牌获取与不可缓存、缺失／伪造／登录前令牌拒绝、GET 不注销、匿名写请求与退出的 401 |
| RoleAuthorizationHttpTest | 10 | PASS | USER 拒绝管理员及 Agent 入口且处理器不执行、ADMIN 不可购票、合法角色放行、游客公开读取、详细 Actuator 不开放 |

认证、会话、CSRF 状态分类、角色规则及依赖错误分类均先记录预期失败再实现，过程见实施日志。最终 mvn verify：53 项后端测试通过，0 失败、0 错误、0 跳过；含 M1.1—M1.3 的 22 项回归，格式、编译、打包通过。真实 HTTP 测试均使用独立 MySQL 临时容器，不跳过安全过滤器。

S01 的当前认证入口及保护路由验证通过；S02 的服务端角色拦截验证通过。订单与 Agent 权限探针仅为测试处理器，不是实际业务实现，因此真实 Agent 工具执行链仍在 A 系列验收范围内。订单归属 S03 未执行。

会话重启验证覆盖同一 JVM 内真实 HTTP 应用上下文的关闭和新建，不宣称独立 JVM 崩溃恢复或 I04 交易幂等重放已验证。Secure 标记测试不是实际 TLS 部署；内部错误测试为受控认证适配器故障，不是数据库停机恢复压测。

原始红绿与构建日志位于 .local/evidence/m1.4/，最终 JUnit 文本快照位于 .local/evidence/m1.4/reports/。原有阶段记录保留为当时结果。前端未修改，本次未重跑前端检查。

## M1.5 登录页面与浏览器端到端

| 检查 | 结果 | 数量或证据 |
| --- | --- | --- |
| 认证传输独立测试 | PASS | 18 项，先观察全部失败，再实现通过 |
| 登录页面组件测试 | PASS | 15 项，先在占位页观察全部失败，再实现通过 |
| 前端完整测试 | PASS | 合计 33 项，0 失败 |
| 类型、生产构建、静态与格式检查 | PASS | vue-tsc、Vite、ESLint、Prettier |
| 后端完整回归 | PASS | Surefire 53 项，0 失败／错误／跳过 |
| 浏览器编排 | PASS | Failsafe 一项，内部执行下列五项浏览器用例，不重复计数 |
| Chromium 端到端 | PASS | 5 项，0 跳过、0 不稳定重试；141.0.7390.37／Playwright 1.56.1 |
| OpenAPI 静态检查 | PASS | 四个认证路径的 JSON 语法与内部引用完整 |

浏览器用例覆盖：USER 登录、真实 Cookie、刷新恢复、退出及再次刷新；错误凭据与密码清空；ADMIN 身份；重复提交只产生一次登录请求；390 像素窄屏无横向溢出。普通用户登录链路在页面实现前已运行并因缺少账号输入框失败；五项用例全部预先编写，最终在真实后端与独立空 MySQL 上通过，没有模拟接口响应。

网络异常、不可信响应、401／403／409／503、结果未知后的身份复查及卸载取消，通过前端独立／组件测试验证；不将这些替身测试冒充真实服务故障的浏览器验收。桌面和窄屏登录后截图已查看。

证据见 .local/evidence/m1.5/，浏览器 JSON 与截图在 browser/green/，最初红灯在 browser/red/；完整命令见实施日志。M1 里程碑通过，尚未实现的交易、库存、诊断与 Agent 不因此通过。

## M2.1 活动纯领域规则

| 测试组 | 数量 | 结果 | 验证内容 |
| --- | --- | --- | --- |
| EventScheduleTest | 12 | PASS | 三类缺失时间、相等或倒置售票窗口、售票结束越过活动开始、合法结束等于开始、窗口前后及精确边界 |
| EventStatusTest | 20 | PASS | 草稿发布与票种条件、非法重复发布、关闭和重复关闭、草稿编辑限制、公开可见性、状态及售票窗口组合 |

实现前 32 项中 23 项因规则缺失失败，最小实现后 32 项全部通过，格式与编译通过；原始证据位于 .local/evidence/m2.1/。这是不依赖数据库与时钟的单元测试，不代表活动接口、数据库事务或并发已完成。本步未改动 M1 链路，不重跑其完整回归，也不把此前的 53 项记录合并为本次单轮 85 项。

## M2.2 活动管理与公开查询

| 测试组 | 数量 | 结果 | 验证内容 |
| --- | --- | --- | --- |
| EventInputTest | 20 | PASS | 必填、长度、整数金额、合法库存、局部合并、UTC 微秒规范化 |
| EventReadRulesTest | 13 | PASS | 销售状态与左闭右开窗口、分页范围及长整数偏移 |
| EventDraftHttpTest | 8 | PASS | 真实持久化草稿、公开隐藏、部分编辑、拒绝非法输入与越权／CSRF |
| TicketConfigurationHttpTest | 10 | PASS | 独立票种、准确金额、库存同步、JSON 类型与字段限制、数据库约束及外键 |
| EventPublicationHttpTest | 15 | PASS | 真实票种发布前置条件、关闭与重放、配置冻结、公开分页及可见性、销售时间、父活动绑定及权限 |
| DemoEventSeedTest | 3 | PASS | 相对数据库时间的可售演示数据、重复保留、失败全部回滚后重试 |
| SeedConfigurationTest / SeedStartupTest 回归 | 5 | PASS | 普通启动不初始化，显式模式生成完整合成数据，密码与重复行为仍正确 |

每组先运行对应测试观察缺失行为，再实现通过；原始失败数量与执行命令见实施日志。最终完整回归为 154 项后端测试，0 失败／错误／跳过，包含 M1 与 M2.1 的 85 项；新增 69 项。另有一项 Failsafe 编排测试通过，其中五项真实 Chromium 登录回归全部通过、无重试或跳过。Java 格式、编译、打包及 OpenAPI JSON／引用检查通过。

F01 的公开接口语义已验证：草稿隐藏，已发布与已关闭可查询；活动页面尚待 M2.5。F03 的活动前置规则已验证，但拒绝购票及交易无副作用的完整场景仍待 M2.3。没有用这些结果宣称并发购票、订单归属或幂等已经通过。

数据库测试全部使用隔离 MySQL；种子失败测试采用受控服务异常，并用真实数据库确认无部分提交。关闭与购票竞争、库存与订单不变量须等交易链路建立后验证。证据位于 .local/evidence/m2.2/，浏览器回归在 .local/evidence/m1.5/browser/m22-green/。

## M2.3 持久化幂等与原子购票

| 测试 | 项数 | 已执行结果 | 覆盖 |
| --- | --- | --- | --- |
| PurchaseInputTest | 14 | PASS | Key 格式、长度、大小写、日志脱敏、正整数票种 ID |
| IdempotencyBindingTest | 4 | PASS | 真实 MySQL 参数持久化、重复绑定、冲突、用户隔离、独立事务提交 |
| PurchaseHttpTest | 10 | PASS | 服务端身份和金额、首次成交及历史重放、限购售罄、失败保留绑定、可售前置条件、非法字段及认证权限／CSRF |
| PurchaseConsistencyTest | 12 | PASS | 三处真实写入后失败全部回滚、并发同 Key／不同 Key／最后一张票、取消夹具后历史重放及新 Key 重购、数据库约束、关闭完成后拒绝、实际锁等待超时及重试、依赖失败安全响应、失败后发布再用原 Key 成交 |
| PurchaseRestartTest | 1 | PASS | 关闭旧应用并重建上下文后，原会话与 Key 经真实 HTTP 恢复历史成交，并拒绝换参数 |

前三组业务测试先观察缺失行为，再实现通过；故障、并发和重启测试为已有原子实现的补充验证，未虚构其业务红灯。参数绑定第一次试跑暴露缺表，补齐迁移后取得四项业务断言红灯；故障补充测试首次有一项异常类型断言不匹配，后核对实际 SQL 错误码 3819，确认数据库 CHECK 拒绝负库存。

丢失响应验证仅主动丢弃已完成首次响应，再以原 Key 重试；未注入网络断连。取消由隔离事务夹具完成，不代表取消接口及期限规则通过。重启发生在同一 JVM 的不同应用上下文，不代表独立进程崩溃或提交时网络中断已通过。基础竞争检查不替代 M3 的完整 C/I 多轮验收，也不是压测结果。当前浏览器仅覆盖登录链路，完整票务交互待 M2.5。

证据位于 .local/evidence/m2.3/：input-red／green.log、binding-red／green.log、purchase-red／green.log、consistency.log、recovery-green.log；后续全量门禁结果单独记录，不将各次测试报告累加为同一轮。

最终全量门禁：mvn -B -ntp -f backend/pom.xml spotless:apply -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=m23-green，沿用已确认的 JDK 21、缓存与 Docker 设置。2026-12-11 22:01（Asia/Shanghai）完成，Surefire **195 项 PASS**，0 失败／错误／跳过；本步新增 41 项。Java 格式检查、编译与打包通过。Failsafe 1 项编排 PASS，内部 **5 项真实 Chromium 登录回归 PASS**，不重复计数。该浏览器结果不是购票页面验收，前端未变更，未重复组件检查。

全量证据：.local/evidence/m2.3/full-verify.log、reports/surefire/、reports/failsafe/；本轮浏览器明细在 .local/evidence/m1.5/browser/m23-green/。OpenAPI 当前为 13 个路径、15 个操作，JSON 与内部引用检查 PASS。

## M2.4 本人订单、取消及重购

| 测试 | 项数 | 定向结果 | 覆盖 |
| --- | --- | --- | --- |
| OrderRulesTest | 11 | PASS | 活动开始前最后一纳秒、恰好开始及开始后首次取消、已取消重试、分页范围与 long 偏移 |
| OrderQueryHttpTest | 10 | PASS | 本人详情字段与 UTC 时间、他人及不存在订单统一 404、全部状态历史分页、仅当前身份、空页及非法分页、USER 权限 |
| OrderCancellationHttpTest | 6 | PASS | 取消和一次库存归还、越过期限后重复结果、关闭及停售后取消、首次取消期限、他人归属、角色／会话／CSRF、真实接口多次取消重购与旧 Key 历史响应 |
| OrderCancellationConsistencyTest | 5 | PASS | 两处真实写入后故障回滚、并发取消只归还一次、取消与重购竞争收敛、真实活动锁等待后重查期限 |

规则、查询和取消接口分别经历有效红灯再实现绿灯；首轮规则 11 项中 8 项失败，查询 10 项中 9 项失败，取消 6 项中 5 项失败，其余为骨架已满足的重复状态及已有安全拦截。补充事务与竞争检查使用已经建立的真实实现，未虚构新增红灯。定向规则／查询共 21 项通过，规则／查询／取消共 27 项通过，补充事务 5 项单独通过，不累加成同一轮测试总数。

故障检查在真实更新订单后、真实归还库存后抛异常，经 HTTP 验证 500 及安全错误；持久化订单仍确认、取消时间仍空、库存无变化，购票成功 Key 仍可重放，去除故障后原订单可取消。并发检查使用闩锁起跑、等待所有请求结束后以单条 SQL 核验库存／确认订单不变量。取消与重购先后次序均可接受，若首次重购因限购被拒绝，原新 Key 后续重试收敛为一笔新确认订单。

锁等待期限检查通过隔离事务持有活动行锁，并在读取订单引用后推进测试活动时间，验证取消获锁后拒绝已开始活动；未开放客户端时钟或故障入口。真实 HTTP 验证取消闭环，不代表浏览器页面已完成，也不替代 M3 的三轮 C/I 完整验收。

S03 本人订单 HTTP 归属检查 PASS：查询与取消均验证他人订单 404、当前身份不可伪造，无越权副作用。

证据位于 .local/evidence/m2.4/：rules-red.log、query-red／green.log、cancel-red／green.log、cancel-consistency.log。OpenAPI 已扩展到 15 个路径、18 个操作，JSON 及内部引用检查通过。

最终全量门禁：mvn -B -ntp -f backend/pom.xml -Pbrowser-e2e verify，整体引用 -Dbrowser.run-id=m24-green，沿用已确认的 JDK 21、缓存及 Docker 配置。2026-12-11 22:21（Asia/Shanghai）完成，Surefire **227 项 PASS**，0 失败／错误／跳过，本步新增 32 项；Java 格式、编译和打包通过。Failsafe 编排 1 项 PASS，内部 **5 项真实 Chromium 登录回归 PASS**，无跳过、失败或不稳定重试，不重复计数。前端未修改，组件检查不重复执行；登录结果不代表票务页面通过。

最终证据：.local/evidence/m2.4/full-verify.log、reports/surefire/、reports/failsafe/；浏览器明细与安全截图位于 .local/evidence/m1.5/browser/m24-green/。M2.4 完成，M2 整体里程碑仍需 M2.5 票务页面及完整输入输出验证。

## M2.5 票务页面与完整输入输出

| 检查 | 数量 | 结果 | 覆盖 |
| --- | --- | --- | --- |
| 前端请求层、组件与既有登录测试 | 65 | PASS | 新增 32 项：票务传输 12、管理传输 3、票务交互 10、管理交互 5、应用组合及账号隔离 2；原 33 项仍通过 |
| 类型与生产构建 | — | PASS | vue-tsc 严格检查、Vite 生产包 |
| ESLint / Prettier | — | PASS | 零警告，全部匹配文件格式通过 |
| ApplicationSmokeTest | 1 | PASS | 本轮后端真实启动冒烟、Java 格式／编译／打包 |
| 真实 Chromium | 6 | PASS | 原登录 5 项及完整票务链路 1 项，0 失败／跳过／不稳定重试 |
| 浏览器结束后的真实 MySQL 不变量 | 2 类 | PASS | 每票种库存边界与库存加确认订单等于总量、每用户票种至多一笔有效订单 |

API、票务组件、管理传输及组合、管理组件分别先观察 12、10、4、5 项缺失行为红灯，再实现绿灯；管理挂载单独补一项红灯。真实浏览器首轮确认管理入口缺失；接入后五项登录通过，但发现购票结果容器无区域语义，新增组件断言先复现，再改为具名 section，同时修正订单详情用例对 article 的角色定位。最终前端 65 项全部通过。

浏览器完整用例实际经过：管理员创建草稿、真实公开接口不可见、配置整数分票种、发布与配置冻结、USER 浏览详情并购票、本人订单详情与取消、明确新意图重新购买且两次请求 Key 不同、另一 USER 空订单及访问原订单 404、管理员关闭、关闭活动不可新购票、原 USER 在关闭后仍能取消。最终两笔取消历史保留，库存全部归还。无页面网络拦截或模拟业务响应。

本轮最终命令为 mvn -B -ntp -f backend/pom.xml spotless:apply -Pbrowser-e2e verify，整体引用 -Dtest=ApplicationSmokeTest 和 -Dbrowser.run-id=m25-final，2026-12-11 22:48（Asia/Shanghai）完成。Surefire 本轮只运行启动冒烟 **1 项**，Failsafe **1 项**编排包含上述六项浏览器测试，不能重复计数。后端业务代码未改动，M2.4 全量 227 项结果保留历史记录，本轮未重新执行，不能合并声称本轮 227 项通过。

结果未知重试、REQUEST_IN_PROGRESS、非法响应、401／403／409、取消网络失败、管理员写入未知以及卸载取消由请求替身和组件测试验证；真实浏览器仅验证正常及上述拒绝闭环，不宣称浏览器网络故障注入已通过。意图只在当前页面组件内保存，不跨刷新或账号切换自动重发；恢复边界已写入运行说明。

证据：.local/evidence/m2.5/ 下各 red／green、frontend-green.log、build.log、lint.log、format-check.log、browser-red／green／final.log、receipt-region-red.log 及 reports/。浏览器明细在 .local/evidence/m1.5/browser/m25-final/，其中 results.json 为 expected=6、skipped=0、unexpected=0、flaky=0。票务桌面截图与窄屏登录截图已实际目视检查，无横向溢出或主要内容遮挡；窄屏完整票务操作未单独跑一轮。

M2 退出检查 F01—F04、S03 在现有后端、组件与真实浏览器分层证据下通过，M2 业务闭环完成；不替代 M3 多轮竞争／恢复或全项目验收。运营监控与 Agent 仍未实现。

## M3.1 独立并发夹具与不变量检查

| 测试 | 项数 | 结果 | 覆盖 |
| --- | --- | --- | --- |
| ConcurrentBatchTest | 6 | PASS | 实际重叠执行且结果按提交顺序、工作异常传播及中断收尾、共享截止时间、主线程中断保留、空批次／零预算拒绝 |
| LedgerProbeRulesTest | 7 | PASS | 售罄及取消历史的有效快照、库存上下界、库存与订单不符、重复有效持有、空账本拒绝 |
| ConcurrentInfrastructureTest | 4 | PASS | 新活动／票种相互独立、真实登录及 CSRF 预准备、真实业务 HTTP、账本真实读数、扣库存无订单及取消未归还库存的反例、缺失预期票种拒绝 |
| PurchaseConsistencyTest 回归 | 12 | PASS | 原购票原子性、基础竞争、锁等待及历史重放仍通过 |
| OrderCancellationConsistencyTest 回归 | 5 | PASS | 原取消原子性、竞争及锁后期限仍通过 |

测试工具规则先观察 13 项中的 12 项因空骨架行为缺失而失败，再实现 13 项全部通过。数据库读取骨架首轮 4 项中 3 项断言失败、1 项因预期账本行不存在而错误，未把此结果描述为生产交易缺陷；实现真实快照读取及缺失票种断言后全部通过。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=ConcurrentBatchTest,LedgerProbeRulesTest,ConcurrentInfrastructureTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest，沿用已确认的 JDK 21、缓存及 Docker 上下文。2026-12-11 23:10（Asia/Shanghai）完成，**34 项 PASS**，0 失败／错误／跳过；本步新增 17 项。Java 格式、编译和打包通过；仅改动测试源及文档，没有新增生产故障接口、修改迁移或交易锁序。

两个库存不一致负例仅在 Testcontainers 私有数据库中显式修改，验证检查器不会只数 HTTP 成功而漏报。重复有效持有负例是人工快照，不曾删除数据库唯一约束；真实库仍保留既有保护。正常 HTTP 验证只有两个已认证用户对不同票种的基础动作，不代表 C01 的 200 用户或 C02—C04 的 20 请求条件通过。

证据：.local/evidence/m3.1/support-red.log、support-green.log、database-red.log、verify-green.log 及 reports/。本轮未重新执行后端全量、前端或浏览器；M2.4 的 227 项后端、M2.5 的 65 项前端及 6 项浏览器保留各自历史结果，不与本轮合并计数。M3.1 完成，完整 M3 尚待 M3.2—M3.5。

## M3.2 C01—C03 购票竞争

| 场景 | 首轮实测请求结果 | 首轮持久化核验 |
| --- | --- | --- |
| C01：50 库存、200 个不同用户各一次 | 50 个 201，150 个 409 OUT_OF_STOCK，无系统错误 | 50 笔确认、库存 0；200 条绑定中 50 条成功；另一票种无占用 |
| C02：50 库存、同用户 20 个不同 Key | 1 个 201，19 个 409 LIMIT_REACHED，无系统错误 | 一笔本人确认订单、库存 49；20 条绑定中仅一条成功 |
| C03：50 库存、同用户同 Key 20 请求 | 1 个 201、19 个 200，处理中 0；额外原 Key 重试 1 次返回 200 | 一笔订单、一条成功绑定、库存 49；响应与持久化历史 JSON 结构一致 |

三项分别先新增验收测试再运行，现有生产实现直接满足首轮断言，没有生产缺陷红灯，不修改或删弱业务断言以制造通过。C01 每个用户先经过真实登录、身份确认及登录后 CSRF 准备，再统一起跑；不是拿 200 个前端计数冒充独立用户。所有场景均等待完整响应后读取真实数据库账本，验证库存上下界、库存加有效订单等于总量、无重复有效持有及第二票种库存独立。

C03 接受明确的 REQUEST_IN_PROGRESS 后原 Key 重试收敛，但首轮实际未触发该分支，不宣称本轮强制覆盖了处理超时；原锁等待行为已有 M2.3 证据。业务批次计数不包含预先登录／CSRF 请求，C03 额外重试单独列示；本报告不将这些计数称为 M4 运行指标或 M5 三档性能结果。

证据初轮位于 .local/evidence/m3.2/c01-first.log、c02-first.log、c03-first.log。联合回归结果单独记录，不将分次测试数相加声称为一次执行；完整三轮检查仍待 M3.5。

最终联合命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=PurchaseCompetitionTest,ConcurrentInfrastructureTest,ConcurrentBatchTest,LedgerProbeRulesTest，沿用已确认 JDK 21、缓存及 Docker 配置。2026-12-11 23:59（Asia/Shanghai）完成，**20 项 PASS**，0 失败／错误／跳过：新增场景 3 项，加夹具集成 4 项、批次工具 6 项、不变量规则 7 项。Java 格式、编译、打包通过。

联合执行中 C01、C02、C03 的数量与上表首轮相同；C01 额外逐笔核对实际订单所属用户与请求参与者、全库恰好 50 笔订单且无取消历史。所有测试结束后显式关闭已准备的 HTTP 客户端，减少跨场景连接与后台线程积累。该回归没有改变生产代码、事务预算、锁序、迁移、API 或前端，不重新执行无关前端／浏览器及全量后端检查。

完整证据为 .local/evidence/m3.2/verify-green.log、results.json 及 reports/ 中本轮四个 JUnit 文本报告。results.json 从实际通过日志提取每次执行的场景计数，初轮与联合结果分开保存。当前每个场景各有一次初轮和一次联合验证，不能据此声称已完成 M3.5 的统一三轮 C01—C05。M3.2 完成，下一步 M3.3。

## M3.3 C04—C05 取消竞争

| 场景 | 首轮实际结果 | 持久化核验 |
| --- | --- | --- |
| C04：同一确认订单并发取消 20 次 | 20 个 200，取消响应和首次取消时间相同 | 确认数 1→0，取消历史 1 笔，库存 49→50，仅归还 1 张 |
| C05：原订单取消与新 Key 购票并发 | 取消 200，新购票 201；原新 Key 后续重试 200 | 重试前已是一笔取消加一笔确认、库存 49；收敛后两笔历史保留、仅一笔有效订单 |

两项先分别新增验收测试并运行，已有业务实现直接满足首轮断言；没有伪造生产缺陷红灯或变更生产逻辑。真实 HTTP、Cookie 会话、CSRF 及 MySQL 均启用。请求准备在竞争前完成，统一闩锁放行，全部响应结束后才读取账本。

C04 对每个完整取消视图逐一比对，并核对数据库首次取消时间；第二票种仍无占用。批次后的重复取消以及旧购票 Key 重放，账本与批次结束快照完全一致。C05 在原新 Key 重试前核验竞争结束状态，区分“新购票已成交”和“先限购拒绝”两种合法结果，再要求重试分别返回 200 重放或 201 首次成交。新订单的 ID、所属用户、票种、金额和当前状态均对应真实持久化行。

C05 随后再次取消旧订单、重放旧购票 Key，取消时间及历史购票结果保持不变，不能归还新订单占用的库存，也不能创建第三笔订单。首轮实际观察为取消先完成的业务顺序，没有强制触发“先限购拒绝”的分支；接受分支与实际观察范围分别记录。

初轮证据为 .local/evidence/m3.3/c04-first.log、c05-first.log。表中请求数只描述竞态批次，前置购票和批次后核验／重试动作另行执行；它们不是 M4 运行指标或 M5 压测结果，完整三轮仍待 M3.5。

最终联合命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=CancellationCompetitionTest,OrderCancellationConsistencyTest,ConcurrentBatchTest,LedgerProbeRulesTest，沿用已确认 JDK 21、缓存及 Docker 配置。2026-12-12 00:26（Asia/Shanghai）完成，**20 项 PASS**，0 失败／错误／跳过：新场景 2 项、原取消原子性回归 5 项、执行工具 6 项、不变量规则 7 项。Java 格式、编译、打包通过。

联合执行的 C04、C05 与上表首轮结果一致；C05 两次均观察到取消后新购票直接成功，未声称强制覆盖另一顺序。仅增加测试源和文档，没有修改生产代码、锁序、事务预算、迁移、接口或前端。本轮未重跑全量后端、前端和浏览器，历史结果不合并计数。

完整证据为 .local/evidence/m3.3/verify-green.log、results.json 和 reports/ 中本轮四个 JUnit 文本报告。results.json 从实际通过日志提取首轮与联合运行，分开保存各场景的响应、竞争结束状态及最终收敛数量。两个场景各两次执行不能冒充 M3.5 的统一三轮 C01—C05。M3.3 完成，下一步 M3.4 故障与幂等恢复验收。

## M3.4 C06 与 I01—I04 故障和恢复

| 场景 | 首轮检查 | 结果 |
| --- | --- | --- |
| C06 | 真实库存更新后、订单创建前注入异常；无订单、库存恢复 50，绑定 BOUND；换参数 409，原参数恢复 201 再重放 200 | PASS |
| I01（2 项） | 首次成功或不存在票种的业务失败后，同 Key 换票种都返回 409，原绑定、订单及库存不变 | PASS |
| I02 | 真实取消后旧 Key 仍重放历史成交、库存不变；新 Key 重购，保留取消历史与新确认订单 | PASS |
| I03 | 主动丢弃已完成 HTTP 响应，原 Key 重试返回实际持久化订单及历史响应，不再次扣库存 | PASS |
| I04 | 成交后强制结束首个 JVM，在同一私有 MySQL 上启动不同 JVM，原会话及 Key 恢复；库存 49、订单一笔且 ID 不变 | PASS |

验收测试先添加再执行，现有生产实现直接满足断言，没有伪造业务红灯；C06 的注入异常是期望失败响应，不是 JUnit 红灯。未新增生产故障开关、改写迁移、修改锁序或弱化断言。

I03 的边界是丢弃已经完整收到的响应，不是 TCP 故障。I04 为正式主类的独立进程，两个 PID 不同，首个测试子进程已强制结束后才启动第二个；没有以同 JVM 上下文重建冒充进程重启。第二个进程不重复初始化，复用原会话后恢复身份和角色、原成交和参数绑定。该检查没有模拟提交期间断网或故障。

初轮证据：.local/evidence/m3.4/c06-first.log、recovery-first.log、process-first.log；前两组分别 1 项、5 项通过，进程恢复 1 项通过，分次结果不合并成一轮。子进程输出在 backend/target/m3.4-process/ 各独立运行目录，归档时仅保留脱敏日志与不含凭据的结果元数据。

最终联合命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=IdempotencyRecoveryTest,PurchaseProcessRestartTest,PurchaseConsistencyTest,PurchaseRestartTest,LedgerProbeRulesTest，沿用已确认 JDK 21、缓存及 Docker 配置。2026-12-12 02:05（Asia/Shanghai）完成，**26 项 PASS**，0 失败／错误／跳过：新增恢复场景 6 项、已有购票一致性 12 项、原上下文重启 1 项、不变量规则 7 项。Java 格式、编译和打包通过。

联合检查再次确认 I04 的旧进程已结束、新进程 PID 不同，原 Cookie 恢复同一用户、USER 角色和订单归属，原 Key 返回 200 历史重放，换票种仍 409；前后账本一致、只保留原订单一笔。此处独立进程证据与原 PurchaseRestartTest 的上下文证据分开列示，不混淆两者。

完整证据为 .local/evidence/m3.4/verify-green.log、results.json、reports/ 中本轮五个 JUnit 文本报告，以及 process/ 中匹配初轮和联合运行 PID 的已脱敏子进程日志和结果元数据。未归档 Java 参数文件或凭据，未重跑全量后端、前端或浏览器，历史结果不与本轮相加。M3.4 完成时统一三轮 C01—C05 尚未执行；后续结果见下节 M3.5。

## M3.5 三轮核验与 M3 退出检查

2026-12-12（Asia/Shanghai）新执行三轮 Maven verify，整体引用 -Dtest=PurchaseCompetitionTest,CancellationCompetitionTest；完成时间依次为 02:11:12、02:13:55、02:17:03。每轮 **5 项 PASS**，0 失败／错误／跳过，三轮共 **15 次场景执行 PASS**；Java 格式、编译及打包通过。

三轮 C01 均为 50 成交／150 售罄，C02 均为 1 成交／19 限购，C03 均为 1 成交／19 重放及额外原 Key 重试一次。C04 每轮 20 个相同取消结果、库存只归还一次；C05 均为取消 200、新购票 201、原新 Key 重试 200，最终确认及取消历史各一笔、库存 49。每次均核验真实持久化账本及对照票种，未发现系统错误、超卖、重复有效持有或部分提交。

日志与 JUnit XML 联合核对为六个不同 MySQL 容器、每轮恰好五个预期方法；竞态批次共 786 个业务请求，不含准备与后续重试，不代表性能结果。C03 未观察到处理中，C05 未强制触发先限购的另一合法顺序。详细结果、复现及证据见 [并发验收报告](concurrency-report.md)与 .local/evidence/m3.5/results.json、round-1—round-3/verify.log 及各轮 reports/。

本步为既有行为的补充验收，不制造业务红灯；生产代码未修改。C06、I01—I04 引用 M3.4 的 26 项联合结果，本步未重跑，不合并为本次测试总数。全量后端、前端及浏览器本步 NOT RUN，历史结果保持原范围。M3 阶段门禁完成，下一步 M4.1。

## M4.1 购票运行指标与关联日志

关联 PP-08、PP-12。本步逐行为实现真实 HTTP 购票采集，采用等效轻量计数器，不引入公开指标端点；口径见 [指标文档](metrics.md)与[架构 7.1](architecture.md#71-m41-购票采集实现与边界)。

| 测试 | 最终项数 | 结果与覆盖 |
| --- | --- | --- |
| PurchaseMetricsTest | 7 | PASS；零分母、重放不算新订单、处理中／在途排除、单调耗时与重复完成、采集器重建、200 次并发计数及有限原因类别 |
| PurchaseMetricsHttpTest | 7 | PASS；真实成交／重放／拒绝与账本对照、非法输入计入而安全拒绝排除、真实库存写入后异常回滚、处理中与 503 分类、状态与解析错误原因、日志 ID 一致且不含秘密、闩锁控制在途状态 |
| PurchaseRestartTest | 1 | PASS；补充两次应用上下文的运行计数清零、原订单和会话保留、重放计入新窗口而不计新订单 |
| 其余相关交易与账本回归 | 44 | PASS；购票 HTTP 10、购票一致性 12、取消一致性 5、购票竞争 3、取消竞争 2、幂等恢复 5、账本规则 7 |

有效红灯依次为：计数骨架 6／6 失败；HTTP 未接入 5／5 失败；原因分类 13 项中新增两项失败；关联日志 1 项因成功响应没有请求 ID 失败。计数、HTTP、原因分类分别最小实现后通过 6、11、13 项。首次日志接入的 15 项检查中 6 项因响应头与错误正文生成不同 ID 而失败；复用服务端请求 ID 后 15 项全部通过，未放宽既有断言。重启测试增加的是现有采集行为的补充验收，不追认为新增业务红灯。

最终命令：mvn -B -ntp -f backend/pom.xml verify，整体引用 -Dtest=PurchaseMetricsTest,PurchaseMetricsHttpTest,PurchaseHttpTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,PurchaseRestartTest,PurchaseCompetitionTest,CancellationCompetitionTest,IdempotencyRecoveryTest,LedgerProbeRulesTest，沿用已确认 Java 21、Maven 缓存及 Docker 设置。2026-12-12 **03:20:31 +08:00** 完成，**59 项 PASS**，0 失败／错误／跳过；新增测试 14 项，其余为已有回归及重启断言扩充。Java 格式检查、编译和打包通过，不将此前各次红绿执行累加为本轮总数。

本轮 C01 为 50 成交／150 售罄，C02 为 1 成交／19 限购，C03 为 1 成交／19 重放；C04 库存只归还一张，C05 取消 200、重购 201 后原 Key 重放 200，账本保持一笔确认加一笔取消、库存 49。C06、I01—I03 通过；这是一轮受影响回归，不重写 M3.5 的三轮历史证据。I04 独立 JVM 本轮 NOT RUN；运行计数重置仅在两个应用上下文中补充验证，不声称本轮执行了两个独立进程。

依赖失败和处理中分类使用测试专属异常，回滚测试先执行真实库存更新再抛异常；不是主动关闭数据库或真实网络故障。日志测试验证实际成功和错误请求的响应 ID 与固定键值日志对应，不记录密码、Cookie、CSRF 或 Key。成功和历史重放新增 X-Request-Id，OpenAPI JSON、内部引用及相应响应头定义检查 PASS。

证据：.local/evidence/m4.1/ 的 counters-red／green.log、http-red／green.log、reasons-red／green.log、logging-red.log、logging-green.log（首次接入失败）、logging-fixed-green.log、verify-green.log；reports/ 保存本轮十个类的 TXT/XML。实际执行证据提取器核对上述红绿记录及归档 XML，生成 results.json，59 项与报告数一致。

本步没有修改数据库迁移、交易锁序或幂等策略。全量后端、前端、浏览器及 P95 性能本步 NOT RUN；未开放诊断 API、采集健康／连接池或实现 Agent，不将这些缺项描述为零值或通过。M4.1 完成，下一步 M4.2；M4 整体未完成。

## M4.2 真实运行诊断与管理员读取（首个小步）

关联 PP-08、PP-12，验证既有 PP-01 权限约束。本步新增测试 19 项，订单聚合、监控页面与 Agent 尚未实现。

| 测试 | 项数 | 修正后定向结果与边界 |
| --- | --- | --- |
| RuntimeDiagnosticsTest | 11 | PASS；实际存活状态映射、连接校验、失败脱敏、不可用 null 值、Hikari 来源、独立截止及忽略中断时有界执行 |
| RuntimeDiagnosticsIntegrationTest | 5 | PASS；真实 MySQL、真实活动／等待连接、私有池耗尽及关闭、保留共享池原 30000／5000 毫秒预算、长获取等待不延长诊断截止 |
| DiagnosticsHttpTest | 3 | PASS；实际 ADMIN 读取健康／池／购票数据及 no-store，库存订单不变；401／403 在探测前拒绝；明确替身验证 DOWN 与 null 序列化 |
| PurchaseCompetitionTest | 3 | PASS；C01 50 成交／150 售罄、系统错误零，C02 1 成交／19 限购，C03 1 成交／19 重放，均核验持久化账本 |

TDD 记录：初始规则 9 项全失败；原池配置方案在 4 项集成中失败一项，最初实现后 13 项通过；HTTP 接口缺失使 3 项中两项返回 404，接入后 16 项通过。原有权限拦截直接通过，不虚构新增安全红灯。

首轮完整后端执行在 2026-12-12 07:47:41 +08:00 得到 **285 项、1 FAIL、0 错误／跳过**：C01 客户端读到截断 JSON，批次日志出现系统失败，不能认定通过。该轮采用最初的共享池 2000／1000 毫秒配置，随后撤回此配置以避免缩短交易等待能力；失败日志保存为 .local/evidence/m4.2/full-first-fail.log，C01 报告在 first-full-reports/。没有修改 50／150、无系统错误或持久化不变量断言。

修正前先补独立探测测试：probe-budget-red.log 的 11 项中两项失败，慢驱动未按预算返回；shared-pool-budget-red.log 的 5 项中两项失败，共享池预算被缩短且探测实际等满私有池的 5 秒。最终恢复共享池原默认值，用独立 1500 毫秒等待、一个执行线程及一个队列位置限制探测，不创建无界任务。驱动忽略中断时允许底层任务继续占用唯一线程，后续请求仍有界失败，连接在驱动返回后关闭；不宣称可强杀任意 JDBC 调用。

修正后联合命令为 Maven spotless:apply verify，整体引用 -Dtest=RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,DiagnosticsHttpTest,PurchaseCompetitionTest，沿用既有 Java 21、Maven 缓存及 Docker。2026-12-12 **07:52:51 +08:00** 完成 **22 PASS**，0 失败／错误／跳过，Java 格式、编译、打包通过。

最终执行不带 -Dtest 或浏览器 profile 的 mvn -B -ntp -f backend/pom.xml verify，实际附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。2026-12-12 **08:03:23 +08:00** BUILD SUCCESS，**40 组、288 项 PASS**，0 失败／错误／跳过；这是本轮完整后端结果，不包含浏览器，不与前面的 22 项或首轮 285 项相加。Java 格式、编译和打包通过。

最终全量中 C01—C06、I01—I04 再次通过，C01 仍为 50 成交／150 售罄、系统错误零。I04 首个正式 JVM PID 38036 已结束，第二 JVM PID 33432 恢复原身份、会话及 Key，库存 49、订单一笔、参数冲突 409；其原始脱敏日志与元数据单独归档。C05 本轮仍观察到取消先完成，未强制触发另一顺序；本轮不重写 M3.5 的三轮历史验收。

证据位于 .local/evidence/m4.2/：所有 red／green 日志分开保存，最终 full-verify.log、reports/ 中本轮 40 个类的 TXT/XML、process/ 中本轮独立 JVM 的脱敏 first.log／second.log／result.json，以及结构化 results.json。实际执行 extract-results.py，核对各次失败数、最终 JUnit 及 288 总数、C/I 标记、匹配当前 PID 的进程证据；未复制 Java 参数文件。first-full-reports/ 与 full-first-fail.log 保留原失败，不伪装为通过。

真实失败边界：耗尽、等待及关闭仅作用于测试私有 Hikari 池，未停止数据库服务器或操作个人库；HTTP 退化返回由采集边界替身验证，不冒称真实服务器停机。健康 DOWN 表示数据库访问链路探测失败，可能为池耗尽或探测繁忙；池自身读数仍可能可用。接口不返回连接地址、凭据或底层异常，详细 Actuator 仍拒绝访问。

契约已同步 [API](api.md)、[OpenAPI](openapi.json)、[指标口径](metrics.md)与[架构](architecture.md)。JSON、内部引用与 nullable 可用性定义检查通过；未声称执行了完整 OpenAPI Schema 验证器。前端、浏览器、P95、三档压测本步 NOT RUN，后续仍按 Roadmap 推进。

M4.2 首个小步完成，接下来先测试并实现持久化订单／库存聚合，再接入监控页；M4.2 整体及 M4 尚未完成。共享数据源最终保留原配置，未更改交易锁序、幂等策略、数据库迁移或既有业务断言。

## M4.2 持久化订单与库存聚合（第二个小步）

关联 PP-08、PP-12，以及 PP-05 的历史记录语义。新增 GET /api/admin/order-statistics，按可选活动／票种交集筛选，票种稳定分页，并汇总全部筛选结果；未引入收入统计、时间窗口或用户维度。详情见 [API 第 9 节](api.md)与[架构](architecture.md)。

| 测试 | 项数 | 本轮结果与覆盖 |
| --- | --- | --- |
| StatisticsQueryTest | 8 | PASS；可选正 BIGINT、分页边界、最大页 long 偏移不溢出 |
| OrderStatisticsIntegrationTest | 5 | PASS；真实空库、真实购票／重放／取消／重购历史、全筛选汇总与跨页一致、草稿／关闭及交集过滤、真实不一致库存原样呈现、并发提交下同一只读 RR 快照 |
| OrderStatisticsHttpTest | 21 | PASS；ADMIN 真实聚合、无匹配 200 空集合、401／403 先拦截、16 类非法或未知查询在 SQL 前拒绝、依赖 503、明细失败 500 且不返回部分汇总 |
| 已有受影响回归 | 46 | PASS；运行诊断 HTTP 3、运行规则 11、真实池集成 5、购票一致性 12、取消一致性 5、本人订单 HTTP 10 |

Red／Green：筛选骨架 8 项中 6 FAIL，校验与偏移实现后 8 PASS；数据库骨架 5 项中 4 FAIL（空库断言在骨架下已满足），实现真实 SQL 及只读 RR 事务后与规则共 13 PASS；HTTP 首轮 21 项中 20 FAIL，原权限拦截直接通过，接入接口、参数白名单及安全失败映射后新增三类测试共 34 PASS。没有修改既有业务断言或以编译、环境失败冒充业务红灯。

快照测试在真实汇总查询后用 Spy 暂停，另一请求通过正常 HTTP 成交提交，再继续读取分页。断言旧汇总与旧明细均为库存 3／确认 0，下一次读取为库存 2／确认 1；同时核验只读及 REPEATABLE READ 事务属性。没有 Mock 核心库存、订单或提交逻辑。账实不符负例仅在私有测试库直接改库存，用于证明统计不伪造修复；API 依赖／异常失败使用边界注入，不声称停止了数据库服务器。

最终命令：mvn -B -ntp -f backend/pom.xml verify，整体引用 -Dtest=StatisticsQueryTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,DiagnosticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,PurchaseConsistencyTest,OrderCancellationConsistencyTest,OrderQueryHttpTest，沿用既有 Java 21、Maven 缓存和 Docker。2026-12-12 **08:22:03 +08:00** BUILD SUCCESS，**9 组、80 PASS**，0 失败／错误／跳过；Java 格式、编译与打包通过。本步新增 34 项，与初轮或上一步完整后端 288 项不合并计数。

证据：.local/evidence/m4.2-statistics/ 的 query-red／green.log、database-red／green.log、http-red／green.log、verify-green.log；reports/ 只归档本轮九个类的 TXT/XML。实际执行 extract-results.py，核对每次红绿失败数、最终 80 项和快照测试存在性，生成 results.json。API／OpenAPI 已同步，静态检查范围为 JSON、内部引用、统计字段与文档链接，不冒称完整 Schema 验证或端到端页面测试。

本步新建只读事务，不改已有交易事务、锁序、幂等、共享池配置、迁移或前端。全量后端、前端及浏览器本步 NOT RUN：当前为受影响定向回归，上一步 288 项保留历史范围。后端聚合完成，下一小步监控页与真实浏览器验证；M4.2 整体及 Agent 门禁仍未完成。

## M4.2 管理员监控页与浏览器闭环（第三个小步）

关联 PP-08、PP-10、PP-12。新增 monitoring 请求层、MonitoringPanel 和按可信管理员身份挂载的应用组合；接入两个真实只读接口，不改后端业务、事务、迁移或权限规则。

| 检查 | 数量 | 最终结果与范围 |
| --- | --- | --- |
| 完整前端单元／组件 | 105 | PASS，10 个文件；新增请求层 22、监控组件 13、应用组合 5，共 40；原 65 项全部保留 |
| 类型及生产构建 | — | PASS，vue-tsc 与 Vite；生产包不导入测试夹具 |
| ESLint／Prettier | — | PASS，零警告；新增窄屏浏览器断言亦通过定向 lint，全部匹配文件格式通过 |
| 后端启动冒烟 | 1 | PASS，ApplicationSmokeTest；本轮没有重新跑后端全量或上一轮 80 项 |
| Failsafe 浏览器编排 | 1 | PASS，内含下列七项浏览器场景，不额外重复计数 |
| 真实 Chromium | 7 | PASS，0 失败／跳过／不稳定重试；五项登录、一项只读监控、扩展后的完整票务链路一项 |

TDD：请求骨架 22／22 FAIL；实现安全同源 GET、取消、响应及错误校验后 22 PASS。组件骨架 12／12 FAIL；实现分区读数、加载／失败／空状态、筛选分页、401／403、取消及异常库存提示后 12 PASS。随后补已应用筛选说明与应用组合测试，18 项中 4 FAIL（筛选标识一项、管理员挂载／退出／身份重查三项）；最小接入后完整前端 105 PASS。原登录和票务测试对新监控子组件使用边界替身保持各自测试范围，未删除既有断言。

最终前端命令为 npx --no-install vitest run --maxWorkers=2 --reporter=verbose --reporter=json，outputFile 指向 .local/evidence/m4.2-monitoring/vitest-results.json。2026-12-12 09:02（Asia/Shanghai）完整 105 PASS、0 失败／待执行；JSON 与逐项结果核对通过。曾在并行构建、lint 和浏览器启动时遇到两个 Vitest fork 启动超时，报告不完整，属于基础设施错误；frontend-concurrent-fail.log 和 vitest-concurrent-fail.json 保留，不记为业务红灯或成功。降低工作进程数后重跑所有测试，没有放宽断言、跳过用例或修改业务等待预算。

最终浏览器命令为 mvn -B -ntp -f backend/pom.xml verify -Pbrowser-e2e，整体引用 -Dtest=ApplicationSmokeTest 与 -Dbrowser.run-id=m42-monitor-complete，沿用已确认 Java 21、Maven 缓存及 Docker。2026-12-12 **09:08:37 +08:00** BUILD SUCCESS，七项真实 Chromium 全部通过；Surefire／Failsafe 各一项的包装层结果单列如上，不将 1+1+7 作为九项业务浏览器用例。

新只读浏览器场景使用页面实际返回的诊断／统计响应核对显示值，验证无匹配筛选、手工刷新、采集时间、退出后清除监控、USER 隐藏入口且真实 API 403。既有票务浏览器用例保留原断言，在真实创建、购票、取消、重购、关闭及再次取消后，管理员监控显示确认 0、取消历史 2、库存 3、新订单成功 2，并与实际聚合响应对照。没有拦截或伪造监控、购票及取消响应；新增只读场景不创建交易数据，保持原票务夹具条件。

桌面及空状态窄屏截图已目视检查，最终还在实际有订单数据的 390 像素窄屏中验证页面无横向溢出、票种表在内部滚动，并目视检查 monitoring-mobile-with-orders.png。不可用池、异常响应、网络失败、部分失败、零分母、迟到响应与取消由请求替身／组件测试覆盖；不声称浏览器注入了数据库停机或强制覆盖所有失败路径。UI 平均速率和延迟不是 M5 压测结果，P95 仍明确未采集。

证据：.local/evidence/m4.2-monitoring/ 下 api-red／green.log、component-red／green.log、composition-red.log、frontend-green／final.log、vitest-results.json、build-final.log、lint-final.log、browser-lint.log、format-check.log、browser-first／final／complete.log、reports/ 和 results.json。最终浏览器 JSON 与截图在 .local/evidence/m1.5/browser/m42-monitor-complete/。实际执行 extract-results.py，核对 105 前端、40 新增、7 浏览器及本轮 Java 冒烟／编排报告；不混入旧后端测试报告。接口、架构、指标、运行与 Roadmap 已同步。

M4.2 完成，下一小步 M4.3 五类只读工具与模型适配器契约。Agent、A01—A07、真实模型在线、P95、性能三档及完整交付审验仍为 NOT RUN；前步后端全量 288 和定向 80 项继续保留其原执行范围，不声称本轮重跑。

## M4.3 工具目录与受控执行（2026-12-12）

关联 PP-09、PP-08、PP-12。本轮完成工具目录和授权执行器，M4.3 仍进行中。

| 范围 | 实际结果与证据 |
| --- | --- |
| 目录与参数单元 | 27 项先全部断言失败，再 27 PASS；catalog-red.log／catalog-green.log |
| 执行器单元 | 骨架红灯 13 项：6 断言失败、7 未实现异常；首次实现有 1 项时间序列化错误，修正后最终 13 PASS；executor-red.log／executor-first-fail.log／verify-green.log |
| 真实会话与 MySQL | 2 PASS；USER 伪造身份仍为 403 且零服务调用，匿名 401，ADMIN 五类工具读取真实健康／池／成交统计，库存及账本不变；测试专用探针，非产品 API |
| 受影响诊断统计回归 | 45 PASS；真实 MySQL 事务快照、HTTP 权限／统计及运行诊断，无业务写路径变更 |
| 最终定向验证 | 2026-12-12 09:27:04 +08:00，8 组 **87 PASS**，0 失败／错误／跳过，格式、编译、打包通过；新增 42、已有 45，不累加重复运行 |
| 报告核验 | .local/evidence/m4.3-tools/extract-results.py：PASS，八份最终 XML 已归档 reports/，汇总 results.json |

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,DiagnosticsHttpTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，JDK 21 和 Testcontainers MySQL 8.4.7。证据路径为 .local/evidence/m4.3-tools/。HTTP 验证为实现后的补充集成检查，不冒称独立红灯或浏览器端到端；失败、池不可用与 DOWN 的输出边界由单元替身验证。

全量后端、前端、浏览器及真实模型在线调用本轮 NOT RUN。模型协议、Mock、编排、预算、证据引用和工作台仍待对应小步；不能把 87 项通过当作 M4 阶段或 A01—A07 验收通过。

## M4.3 模型适配器与模式配置（2026-12-12）

关联 PP-09、PP-12；M4.3 契约步骤完成，完整 Agent 验收尚未执行。

| 范围 | 实际结果 |
| --- | --- |
| Mock 协议单元 | 3 PASS；先红灯 1 断言失败／2 未实现异常，再实现不可变脚本、按当前历史选轮次、明确 MOCK 和预算失败 |
| 真实适配器 HTTP 契约 | 21 PASS；先红灯 19 断言失败／2 未实现异常；真实 HTTP 连接本地供应商夹具，核验五类工具声明、多工具选择、后续结果回传、非法协议、重复 ID、供应商失败／重定向、截断／过滤、超限、读取响应体超时及中断 |
| 模式配置 | 9 PASS；隔离主机环境后红灯 5 断言失败／0 ERROR，其余 4 项为既有配置边界补充回归；默认 MOCK，合法 REAL 创建真实适配器，错误模式／缺少配置启动失败 |
| 已有相关回归 | 98 PASS，包含工具目录／执行器、真实会话与 MySQL 工具读取、统计事务与诊断、角色授权及应用启动 |
| 最终验证 | **2026-12-12 09:45:52 +08:00：13 组、131 PASS**，0 失败／错误／跳过；本轮新增 33，格式、编译与打包通过 |
| 证据核验 | .local/evidence/m4.3-model/extract-results.py 实际 PASS；三组有效红灯日志及十三份最终 XML 已核对，归档 reports/ 和 results.json |

最终命令为 mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,DiagnosticsHttpTest,OrderStatisticsIntegrationTest,OrderStatisticsHttpTest,RuntimeDiagnosticsTest,RuntimeDiagnosticsIntegrationTest,ApplicationSmokeTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。显式 JDK 21、Docker Desktop Linux；MySQL 8.4.7 仅为 Testcontainers 私有数据库，供应商夹具仅绑定 127.0.0.1 并使用合成密钥。

证据目录 .local/evidence/m4.3-model/ 包含 mock-red／green.log、http-red／green.log、config-red.log、config-isolated-red.log、config-green.log、verify-green.log。配置测试初次 Environment 隔离方式可能覆盖测试属性，已修正并在业务实现前重新观察 5 个预期失败，不把夹具差异作为实现证据。33 项是本轮新增数；不与 24／33 项中间绿灯或上一轮 87 项累加。

本轮全量后端、前端、浏览器、在线 DeepSeek、A01—A07 和性能为 NOT RUN。离线协议测试不证明在线模型推理、完整 Agent 调度或事实可信性；原始模型文本还需 M4.4 的引用与事实校验。M4.4／M4.5 尚未完成。Git commit：NOT AVAILABLE（无 .git）。

## M4.4 首个小步：内部多轮调度（2026-12-12）

关联 PP-09、PP-12。完成内部模型驱动多轮、多工具执行与结果回传；M4.4 整体仍进行中。

| 范围 | 实际结果 |
| --- | --- |
| 调度单元 TDD | conversation-red.log：19 项，9 断言失败、10 未实现异常，均因骨架缺少行为；conversation-green.log：新增 19 加执行器 13，共 32 PASS |
| 真实认证 HTTP／MySQL | 新增 2 PASS；匿名 401、USER 伪 ADMIN／userId 403、ADMIN 无 CSRF 403，均不调用模型／工具；合法 ADMIN 三轮模型与实际统计／健康／连接池交互，模型调用时没有活动事务 |
| 真实结果与输出边界 | 真实购票后订单 1、可售 2，工具结果回传与数据库一致，调度后账本不变；模型伪造 E999 与原文不进入 JSON。模型边界为测试替身，HTTP 探针只存在 src/test |
| 相关旧回归 | 90 PASS：真实适配器离线 HTTP／模式／Mock、目录／工具执行、MySQL 统计快照与会话、角色授权 |
| 最终验证 | **2026-12-12 09:57:58 +08:00，10 组、111 PASS**，0 失败／错误／跳过；本轮新增 21，格式、编译与打包通过 |
| 证据核验 | .local/evidence/m4.4-conversation/extract-results.py 实际 PASS，核对红灯和最终十份 XML 并归档 reports/、results.json |

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21、Docker Desktop Linux、Testcontainers 私有 MySQL 8.4.7。日志为 .local/evidence/m4.4-conversation/ 下 conversation-red.log、conversation-green.log 和 verify-green.log；中间 32 项不与最终 111 项累加。

单元覆盖 6 轮与累计 10 次限制、重复调用 ID、跨执行隔离、可信身份、事务拒绝、问题边界、非法工具／参数、工具失败回传、模型失败保留已有结果和原文 JSON 隔离。HTTP 为实现后的补充集成验证，不追认为红灯，不替代浏览器端到端。

该小步当时未执行共享整体截止、单工具硬等待、证据及事实／引用校验；后续预算进展见下一节，原记录不追认为已执行。MODEL_FINISHED 不是已验证答案或完整完成状态。全量后端、前端、浏览器、在线模型、A01—A07、性能该轮 NOT RUN。无产品 chat 路由，Git commit 为 NOT AVAILABLE（无 .git）。

## M4.4 第二个小步：共享截止与有界执行（2026-12-12）

关联 PP-09、PP-12。落实整体／模型／工具等待、取消、执行容量上限、可信身份传播及服务端预算配置；M4.4 仍进行中。

| 范围 | 实际 Red | 最终 Green |
| --- | --- | --- |
| 隔离执行层 | gate-red.log：7 项，6 断言失败、1 未实现异常；骨架不执行有界等待或传递身份 | 7 PASS；任务结束才回收槽、忽略中断不扩容、过期不提交、闭池拒绝、线程身份／事务隔离、超时取消及中断标记 |
| 调度预算 | budget-red.log：7 项，4 断言失败、3 测试调用上界 TimeoutException；原调度未实现截止，阻塞未能有界返回 | 7 PASS；整体剩余时间递减、模型及工具等待截止、之前结果保留、迟到数据丢弃、停止后续调用、忙碌与中断分类 |
| 服务端预算配置 | limits-red.log：9 项中 8 断言失败，1 默认值补充检查通过 | 9 PASS；三个独立毫秒配置、默认值、零／负数／非整数／超限启动失败，构造边界拒绝非法时长 |
| 既有相关回归 | 无新增业务红灯要求 | 111 PASS；调度、真实会话／CSRF、异步可信 ADMIN、MySQL 统计事务、模型协议、工具边界及角色授权 |
| 最终定向验证 | 不累加中间 7／33 项运行 | **2026-12-12 12:38:30 +08:00，13 组、134 PASS**，0 失败／错误／跳过；新增 23，格式、编译与打包通过 |
| 证据检查 | 三组业务红灯独立保留 | .local/evidence/m4.4-budget/extract-results.py 实际 PASS，最终十三份 XML 归档 reports/，汇总 results.json |

最终命令为 mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，沿用 JDK 21、Docker Desktop Linux 和 Testcontainers 私有 MySQL 8.4.7。中间 gate-green.log 为 7 PASS，budget-green.log 为新预算 7、隔离 7、既有调度 19，共 33 PASS。

证据目录 .local/evidence/m4.4-budget/ 包含 gate-red／green.log、budget-red／green.log、limits-red.log、verify-green.log、reports/、results.json。预算红灯首次命令因自动审批服务额度限制未执行，记 NOT RUN；用户继续后通过原审批路径重试成功，再观察真实红灯，没有更换权限绕过审批或提前实现预算逻辑。

超时场景使用明确的可中断／忽略中断依赖替身，整体时间递减另用可控单调时钟验证；不声称强制终止了 JDBC 驱动。既有真实 HTTP／MySQL 测试验证任务线程有可信 ADMIN、模型调用不持有事务、统计代理在新线程正常读取并结束事务，库存与订单未改变；不替代浏览器或在线模型验证。

该小步时证据生成及事实／引用校验为 NOT RUN；后续证据进展见下一节，内部 Draft 仍不作为可信答案。全量后端、前端、浏览器、在线供应商、A01—A07 和性能该轮 NOT RUN，M4.4／M4 整体未完成。Git commit：NOT AVAILABLE（已确认无 .git）。

## M4.4 第三个小步：当前执行证据（2026-12-12）

关联 PP-09、PP-12。仅完成证据生成、作用域索引、脱敏、采集／失败语义与调度回传，模型答案的事实／引用匹配仍未完成。

| 范围 | 实际 Red | Green 与证据 |
| --- | --- | --- |
| 证据账本 | ledger-red.log：18 项，1 断言失败、17 未实现异常；缺少生成与查找行为 | ledger-green.log：18 PASS；应用唯一 ID、本执行／外部引用区分、不可变、失败 null、真实采集时间、五类字段白名单及非法结果明确失败 |
| 调度接线 | wiring-red.log：6 项均断言失败，证据未回传且旧 steps 带原始数据 | wiring-green.log：新证据 24 加既有调度／预算 26，共 50 PASS；模型与内部记录使用同一脱敏证据，失败／模型异常保留记录，不接受模型提交证据 ID |
| 真实会话／MySQL | 实现后补充证据断言，无新增用例计数 | 原 HTTP 2 项通过，保留原断言并核对三个证据 ID 唯一、executionId 一致、真实观测时间、筛选／成交汇总、去除名称及账本不变；模型边界为明确替身 |
| 最终回归 | 不累加中间结果 | **2026-12-12 12:50:17 +08:00：15 组、158 PASS**，0 失败／错误／跳过，新增 24、已有相关回归 134；格式、编译与打包通过 |
| 证据核验 | 两份真实红灯保留 | .local/evidence/m4.4-evidence/extract-results.py 实际 PASS，最终十五份 XML 归档 reports/，汇总 results.json |

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。沿用 JDK 21、Docker Desktop Linux、Testcontainers 私有 MySQL 8.4.7；所有票务写入仅来自原隔离测试夹具，证据模块只读。

证据目录 .local/evidence/m4.4-evidence/ 包含 ledger-red／green.log、wiring-red／green.log、verify-green.log、reports/、results.json。18 和 50 项中间绿灯不与最终 158 累加。HTTP 及真实数据库证明采集结果进入本次证据，不能证明在线模型、答案正确性或浏览器工作台。账实不符测试数据在投影单元中原样保留，不伪造修复。

该小步时事实匹配、可信输出和产品路由为 NOT RUN，后续内部匹配进展见下一节。EvidenceLedger.require 本身只是作用域能力，不单独代表 A06 验收。全量后端、前端、浏览器、在线供应商、A01—A07 和性能该轮 NOT RUN。Git commit：NOT AVAILABLE（无 .git）。

## M4.4 第四个小步：事实匹配与内部可信答案（2026-12-12）

关联 PP-09、PP-12。M4.4 内部链路完成；产品 HTTP、工作台和公开 A01—A07 完整验收仍属 M4.5。

| 范围 | 实际 Red | Green |
| --- | --- | --- |
| FactVerifier | facts-red.log：14 项，7 断言失败、7 未实现异常；不能匹配字段／值或派生指标 | facts-green.log：14 PASS；当前执行／唯一 ID／SUCCESS／受支持字段／精确值共同校验；无分母、不可用池不变零，拒绝 P95 与因果字段，派生值含舍入及大整数边界 |
| TrustedAnswerAssembler | answer-red.log：14 项均因骨架未实现而 ERROR，不是环境错误 | answer-green.log：联合事实 28 PASS；结构化整批校验、重复键／额外文案／伪造 ID／错误值／空声明拒绝、确定性回退、失败及超时保留证据、应用标签／值／范围／时间生成文本 |
| 模型最终协议指令 | contract-red.log：1 断言失败，原指令未声明 claims 及舍入契约 | 最终 AgentConversationTest 20 PASS（原 19 加新契约 1），既有断言保留 |
| 真实会话与 MySQL | 实现后的补充集成验证，不追认为业务红灯 | 新 TrustedAnswerHttpTest 3 PASS：401／403／CSRF 前置拒绝与零模型／工具调用；正确声明生成 COMPLETE，故意将实际成交 1 改为错误数时 INCOMPLETE／DETERMINISTIC，仍展示真实库存 2／确认 1，账本不变 |
| 最终相关回归 | 不累加中间 14／28 项运行 | **2026-12-12 13:04:43 +08:00，18 组、190 PASS**，0 失败／错误／跳过；本轮新 32、旧相关 158，格式、编译及打包通过 |
| 证据核验 | 三份业务红灯保留 | .local/evidence/m4.4-answer/extract-results.py 实际 PASS，最终十八份 XML 归档 reports/，汇总 results.json |

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=FactVerifierTest,TrustedAnswerAssemblerTest,TrustedAnswerHttpTest,EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。沿用 JDK 21、Docker Desktop Linux、Testcontainers 私有 MySQL 8.4.7，无个人数据库清理或在线模型请求。

证据目录 .local/evidence/m4.4-answer/：facts-red／green.log、answer-red／green.log、contract-red.log、verify-green.log、reports/、results.json。32 项为事实 14、答案 14、原调度类新增契约 1、HTTP 3；HTTP 模型是明确替身，真实适配器离线协议另由原测试回归。无证据时 FAILED，有事实但执行或校验不完整时 INCOMPLETE，全部声明通过且执行正常才 COMPLETE；Mock 和确定性模式均明确标记，未验证自由文案不进入答案。

内部测试不能代替产品入口、工作台或公开 A01—A07 场景审验。产品 chat 路由、完整后端全量、前端、浏览器、在线供应商、公开 A01—A07 和性能本轮 NOT RUN。M4 整体未完成；M4.4 退出后按 M4.5 逐行为推进。Git commit：NOT AVAILABLE（已确认无 .git）。

## M4.5 第一个小步：产品管理员 chat API（2026-12-12）

关联 PP-09、PP-11、PP-12。正式 POST /api/admin/agent/chat 已实现，工作台与完整公开验收继续后续小步。

| 范围 | 实际结果 |
| --- | --- |
| 产品 HTTP TDD | http-red.log：15 项中 14 断言失败，0 ERROR，权限基础 1 项已通过；骨架没有请求校验、可信响应或关联日志 |
| 首轮 Green | http-green.log：新接口 15 加原角色授权 10，共 25 PASS；原探针仅改到专用路径避免路由冲突，权限与零调用断言不变 |
| 补充边界检查 | 新增 2 项已实现后的补充回归：2000 中文字符及正好 8192 字节合法输入保留原问题，控制器链路依赖注入安全 503；不追认为独立红灯 |
| 真实来源／日志 | 真实会话、CSRF、Testcontainers MySQL、健康服务及实际工具链；模型为明确替身。关联 requestId／executionId，不接受客户端伪 ID、不记录问题；模型故障返回 200＋FAILED／无虚构事实，主机异常为安全错误 |
| 最终回归 | **2026-12-12 13:16:23 +08:00：19 组、207 PASS**，0 失败／错误／跳过；新 17、旧相关 190，格式、编译与打包通过 |
| 证据核验 | .local/evidence/m4.5-api/extract-results.py 实际 PASS，十九份最终 XML 已归档 reports/，汇总 results.json |
| 文档检查 | API／OpenAPI 0.7.0 已更新；update-contract.py 实际检查 JSON 与所有内部引用，contract-check.log：PASS；未运行完整 OpenAPI Schema 验证器 |

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentChatHttpTest,FactVerifierTest,TrustedAnswerAssemblerTest,TrustedAnswerHttpTest,EvidenceLedgerTest,AgentEvidenceConversationTest,AgentExecutionGateTest,AgentConversationBudgetTest,AgentExecutionLimitsTest,AgentConversationTest,AgentConversationHttpTest,DeepSeekModelAdapterTest,ModelConfigurationTest,ScriptedMockModelAdapterTest,ToolCatalogTest,ReadOnlyToolExecutorTest,ReadOnlyToolHttpTest,OrderStatisticsIntegrationTest,RoleAuthorizationHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository。显式 JDK 21、Docker Desktop Linux、Testcontainers 私有 MySQL 8.4.7；证据位于 .local/evidence/m4.5-api/。中间 25 项不与最终 207 累加。

本轮不改变交易事务、锁序、幂等、迁移、共享池或前端。依赖 503／主机 500 为边界注入，不是实际关闭数据库；正式路由健康采集使用真实数据库连接。全量后端、前端、浏览器、在线供应商、公开 A01—A07 完整验收、性能本轮 NOT RUN。M4.5 进行中，M4 尚未完成。Git commit：NOT AVAILABLE（已确认无 .git）。

## M4.5 第二个小步：Agent 前端请求与响应校验（2026-12-12）

关联 PP-09、PP-10、PP-12。仅请求层与验证器，工作台尚未挂载。

| 范围 | 实际 Red | Green |
| --- | --- | --- |
| 请求层 TDD | 首次日志路径错位，命令未执行，NOT RUN；修正路径后 api-red.log：31／31 FAIL，骨架尚未实现 | api-green.log：31 PASS；固定同源、问题／编码长度、CSRF、75 秒总信号、取消、HTTP 状态／本地错误、五类证据与事实值／范围／时间校验 |
| 答案引用补充缺陷 | citation-red.log：32 项中 1 FAIL、31 PASS，结构化事实有效但答案额外 E999 被错误接受 | 增加答案引用集合检查，api-final.log：33 PASS；另 1 项为已实现派生值与零样本边界补充回归，不追认为独立红灯 |
| 最终完整前端 | 不累加中间运行 | 2026-12-12 13:27:55 +08:00：**11 个文件、138 PASS**，0 失败／跳过／待执行；本轮新 33、原 105 |
| 类型与构建 | build.log | vue-tsc 与 Vite 构建 PASS |
| 静态检查 | lint.log | ESLint PASS；首次格式检查有 1 个测试文件需格式化，原输出保留 format-check.log；仅格式化后 format-final.log PASS，没有改业务断言 |
| 证据核验 | extract-results.py 实际运行 | PASS，核对两份红灯、Vitest 全量逐项 JSON、构建／lint／最终格式结果，生成 results.json |

命令在 frontend 执行 npm run test，筛选 src/api/agent.test.ts，限制 --maxWorkers=2；全量为 npm run test -- --maxWorkers=2 --reporter=json，outputFile 指向 ../.local/evidence/m4.5-client/vitest-results.json。执行 npm run build、npm run lint、npm run format:check，格式修正只涉及本步测试文件。证据目录 .local/evidence/m4.5-client/，日志含 api-red／green／final.log、citation-red.log、frontend-green.log、build.log、lint.log、format-check.log、format-final.log 和 vitest-results.json。首次失败日志与原格式告警均保留，不改记通过。

前端验证是 fetch 边界替身，不证明真实网络、后端事务或浏览器操作；后端上一轮 207 项仅保留历史结果，本轮 NOT RUN。工作台、真实浏览器、在线模型、公开 A01—A07 完整验收和性能本轮 NOT RUN。当前已存在 Git 仓库但没有任何提交，HEAD／commit 为 NOT AVAILABLE，不再用“无 .git”描述当前状态；既有历史记录保留原时点事实。

## M4.5 第三个小步：工作台、账号隔离与浏览器闭环（2026-12-12）

关联 PP-09、PP-10、PP-12。工作台已接入正式 API；M4.5 的公开 A01—A07 完整矩阵仍待下一小步。

| 范围 | 实际 Red | Green／验证 |
| --- | --- | --- |
| AgentPanel 组件 | component-red.log：12／12 FAIL，骨架无输入／加载／结果／证据／取消 | component-green.log：12 PASS；首次实现 11 PASS、1 失败另存 component-first-fail.log，原因是负向断言误把新结果中相同的真实事实当作旧回答；改为精确回答区域并同时断言新回答完全匹配，保留旧回答不得出现断言，业务取消规则未放宽 |
| App 挂载／账号 | composition-red.log：6 项中 4 FAIL、2 PASS，缺少 ADMIN 挂载与生命周期 | composition-green.log：组件＋组合共 18 PASS；游客／USER 不挂载、退出取消、401 重查角色及不同管理员实例隔离 |
| 完整前端 | 不累加中间运行 | **13 个文件、156 PASS**，0 失败／跳过／待执行；新 18、原 138。类型／构建／lint／格式通过，最终样式整理另用 build-final.log、lint-final.log、format-final.log 验证 |
| 真实 Chromium | 实现后的补充端到端，不追认为红灯 | 首轮 m45-workbench 8 PASS；目视后为长回答／JSON 增加有限高度可聚焦滚动，仅样式与属性改变；最终 **m45-workbench-final：8 PASS**，新 Agent 场景 1、旧登录／监控／票务 7，无跳过或重试 |
| 最终 Java 编排 | 单独计数 | 2026-12-12 **13:49:59 +08:00 BUILD SUCCESS**；Surefire ApplicationSmokeTest 1 PASS、Failsafe LoginBrowserIT 1 PASS，其内部浏览器 8 项不重复算成 Java 用例 |
| 证据核验 | extract-results.py 实际 PASS | 核对两份红灯、156 逐项 Vitest JSON、最终八项 Playwright 与两份单独 Java XML，生成 results.json 并归档 reports/ |

前端命令在 frontend 执行 npm run test -- --maxWorkers=2 --reporter=json，outputFile 指向 ../.local/evidence/m4.5-workbench/vitest-results.json，另执行 npm run build、npm run lint、npm run format:check。最终有限高度滚动仅 CSS／tabindex，无业务逻辑或断言变更；保留此前完整单元结果，不无因重复，复跑最终构建／静态检查及真实浏览器。

最终浏览器命令为 mvn -B -ntp -f backend/pom.xml verify -Pbrowser-e2e，整体引用 -Dtest=ApplicationSmokeTest、-Dbrowser.run-id=m45-workbench-final，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository，显式 JDK 21、Docker Desktop Linux、Testcontainers 私有 MySQL。LoginBrowserIT 显式固定服务端 MOCK，避免依赖个人密钥或在线供应商，不改变普通启动模式。没有拦截 chat／诊断／交易网络。

浏览器验证 ADMIN 实际提交问题、HTTP 与页面同一答案／请求／执行 ID、MOCK 和 INCOMPLETE／DETERMINISTIC 真实标记、展开 JSON 与本次综合诊断完全一致、390 像素无整页横向溢出、退出清除及 USER 真实 API 403。原票务流和包装器的持久化库存／唯一有效持有不变量继续通过。截图已目视检查首轮桌面／窄屏及最终窄屏；不把截图当作异常或在线模型证明。

证据 .local/evidence/m4.5-workbench/；最终浏览器 JSON／图片在 .local/evidence/m1.5/browser/m45-workbench-final/。原认证 App 单元仅增加 Agent 子组件桩，与已有业务组件隔离方式一致，原断言不删除；真实 AppAgent 和浏览器另外验证实际工作台。全量后端、在线模型、公开 A01—A07 完整矩阵、性能本轮 NOT RUN；后端历史 207 项不冒称重新运行。当前 Git 已初始化但无提交，commit 为 NOT AVAILABLE。

## M4.5 第四个小步：A01—A07 正式接口验收（2026-12-12）

完整矩阵见 [Agent 验收报告](agent-acceptance.md)。21 个场景经正式产品路由、真实 Cookie／CSRF、私有 MySQL 与实际工具执行，模型明确为受控 Mock；没有替换交易或证据校验。它们是对既有行为的验收补充测试，不伪造业务红灯。

| 组 | 数量 | 实际结果 |
| --- | --- | --- |
| A01 | 1 | 正常健康、真实数据库和本次观测时间一致 |
| A02 | 2 | 三轮三工具实际数据；另有本地 HTTP 供应商经过真实适配器与工具／证据的两轮往返 |
| A03 | 2 | 统计依赖失败与不配合中断的池读取；保留先前证据，失败 null，不补零 |
| A04 | 7 | 未知工具、负数／浮点／字符串／重复 ID 参数、任意 URL／SQL 参数被拒绝，零工具读取／写入 |
| A05 | 3 | 越权零模型调用、写入注入零业务变化、恶意业务名称／秘密字段不泄漏 |
| A06 | 3 | 不存在／前次真实引用及合法 ID 下错误值不作为可信声明 |
| A07 | 3 | 6 轮、10 次工具和整体截止均停止并说明原因，保留证据 |

首次 acceptance-first.log：20 PASS；补充实际模型 HTTP 协议串接后 verify-initial.log：21 PASS。归档原始问题字段修正后完整重跑，最终 verify-green.log：**2026-12-12 14:26:50 +08:00，21 PASS**，0 失败／错误／跳过，Java 格式、编译及打包通过。artifact-red.log 记录场景描述误填 question 的校验失败，artifact-green.log 确认修正后原始问题与请求一致。仅修正测试导出元数据，业务断言未削弱，没有生产业务代码变化；各轮不重复累加。

最终命令：mvn -B -ntp -f backend/pom.xml spotless:apply verify，整体引用 -Dtest=AgentAcceptanceHttpTest，附加 -Dmaven.repo.local=C:\Users\gank\.m2\repository 以及 -Dagent.acceptance.evidence=F:\job_project\PulsePass_V2\.local\evidence\m4.5-acceptance\cases。使用 JDK 21、Docker Desktop Linux、Testcontainers MySQL 8.4.7；测试上下文整体／模型／工具预算 1800／2500／500 毫秒，产品默认不变。

证据 .local/evidence/m4.5-acceptance/：21 份 cases/ 输入及安全响应、reports/ 本轮 XML、results.json；extract-results.py 实际 PASS，核对分组数量、响应状态、引用作用域、失败 null 和账本不变标记。每场景比较五张业务表并核验库存与唯一有效持有；故障和不配合中断是明确边界替身，不冒称真实停库或真实模型推理。

本轮未改生产逻辑或前端，未无因重跑旧检查；前步后端 207、前端 156、Chromium 8 均保留各自历史范围。模型自然语言理解质量、在线供应商、全量后端、前端／浏览器重跑、性能本轮 NOT RUN。README 允许无额度完成离线协议和 Mock 基本验收；默认演示 Mock 只运行固定综合诊断脚本，不能冒称已在线理解所有问题。M4.5／M4 离线门禁完成，后续为 M5。Git 尚无提交，commit 为 NOT AVAILABLE。

## 未执行范围

| 范围 | 状态 | 原因及计划 |
| --- | --- | --- |
| 真实模型在线验证／自然语言理解质量 | NOT RUN | A01—A07 正式接口离线矩阵与本地模型协议已通过；未使用真实供应商额度或个人密钥，不将受控模型响应冒称在线推理 |
| 干净环境完整复现与独立审验 | NOT RUN | M6 |
| 最终全量后端／前端／浏览器回归 | NOT RUN | M5 保留相关回归与三档真实负载范围，完整交付回归在 M6 执行 |

当前 HEAD 为 c8698354c24881e5d7edf476f8a408b318da1ae1，本轮改动未提交；早期“无 .git”或 NOT AVAILABLE 保留各自历史时点。M5 正式三档已通过，见后续阶段记录与 [性能报告](performance.md)；本报告不宣称 M6 或完整项目已通过。

## M5.1 首个小步：负载数据分配（2026-12-12）

关联 PP-06、PP-07、PP-11、PP-12。PurchaseLoadPlan 的 9 项单元先运行最小抛错骨架，plan-red.log：9 项未通过（2 个断言失败、7 个运行错误），均来自分配行为尚未实现；非编译、依赖或环境失败。最小实现后分配 9、真实 HTTP／MySQL 1、原账本回归 7，data-green.log：2026-12-12 14:33:04 +08:00，共 17 PASS，0 失败／错误／跳过，格式、编译、打包通过。

单元验证 10／50／100 槽位唯一账号与用户票种组合、阶段隔离、库存容量、稳定 Key／不同运行隔离、数据耗尽停止、非法配置拒绝和防御性复制。真实集成使用两个认证用户、预热和正式各两个票种，通过生产购票接口新增 8 笔持久化订单，再重放原意图；分阶段核验正式票种未被预热消耗、账本不变量、订单归属和最终 8 条成功幂等记录。该集成是已有交易行为的补充验证，不伪造业务红灯。

命令与证据见 [运行说明](running.md) 和 .local/evidence/m5.1-data/，extract-results.py 实际 PASS，核对红灯与最终三份 XML 并生成汇总。10 项新测试与 7 项回归不与历史结果累加。仅 src/test 新增支撑及测试，没有生产交易、安全、迁移或前端改动。

持续计时脚本、资源采集、三档负载、全量后端、前端／浏览器、在线模型与 M6 本轮均 NOT RUN。M5.1 仍进行中，不能把单元槽位检查或两用户数据验证当作性能结论。性能表见 [性能验证记录](performance.md)。

## M5.1 第二个小步：负载响应分类（2026-12-12）

关联 PP-06、PP-07、PP-08、PP-12。PurchaseLoadResponseTest 先运行最小可编译抛错骨架，response-red.log：46 项运行错误，均为 Load response classification not implemented，BUILD FAILURE；非依赖、环境、编译或未发现用例造成失败。

最小实现仅在 src/test：新成交、历史重放、业务拒绝、处理中、系统失败、认证授权失败、协议异常和传输未知分别归类。成功需状态码、唯一重放头、四字段正文、票种、CONFIRMED 和整数金额全部一致；未知响应不默认归为成功或普通拒绝。5xx、处理中、协议／传输未知保留交易待核对标记，错误原文不进入分类结果。

补充真实 PurchaseLoadResponseHttpTest，经生产接口、Cookie／CSRF、Testcontainers MySQL 实际验证 1 次新成交、1 次原 Key 重放、限购／售罄／幂等冲突／资源不存在及匿名／ADMIN 拒绝。最后仍仅一笔订单和一条成功幂等记录，两票种库存及有效持有不变量正确。未注入实际断网或停库，5xx／无传输结果只在单元验证，不追认集成红灯。

response-green.log：2026-12-12 14:39:30 +08:00，64 PASS（新 46 单元＋1 集成，旧相关 17），0 失败／错误／跳过，格式、编译和打包通过。复现命令见 [运行说明](running.md)；.local/evidence/m5.1-response/extract-results.py 实际 PASS，归档五份最终 XML和 results.json。各轮不累加成新全量测试。

未改生产业务、锁序、安全、幂等、迁移或前端。持续 VU、计时、资源采集、三档性能、全量后端、前端／浏览器、在线模型与 M6 本轮 NOT RUN。M5.1 仍进行中，下一行为为有界持续 VU 执行及其计时验证；分类通过不表示已得到吞吐或分位延迟。

## M5.1 第三个小步：有界持续 VU 与计时（2026-12-12）

关联 PP-06、PP-07、PP-08、PP-12。新增 ClosedVuLoad，仅在 src/test，统一就绪／单调起点、闭环串行迭代、截止后不再准入；保留截止前发出但之后完成的样本。名义窗口与实际收齐时长分别记录，每个 VU／迭代的偏移、回调耗时及响应类别均保留。未确认或认证失败停止对应 VU，数据容量用尽不冒称完整。回调异常／中断／完成超时／底层无法收尾时拒绝有效结果，不能继续做稳定数据库验收。

vu-red.log：13 项未通过（4 断言失败、9 运行错误），原因均是可编译的最小骨架未实现执行。最小实现后 vu-green.log：13 PASS。随后先添加错过整段窗口的复现测试，missed-window-red.log：14 项中 1 FAIL、13 PASS，完全没有发送请求的 VU 被错误标完整。仅增加 START_MISSED 判定修复，不删减断言。

最终 verify-green.log：2026-12-12 14:54:20 +08:00，79 PASS（新 14 执行单元＋1 集成、旧相关 64），0 失败／错误／跳过，Java 格式、编译及打包通过。相关命令见 [运行说明](running.md)，.local/evidence/m5.1-vu/extract-results.py 实际 PASS，归档七份 XML、short-run.json 与 results.json。

真实短链路采用同一活动的 128 个预热／正式互斥票种、每种库存 2，两个真实账号完成 Cookie 登录及 CSRF 后进入两个 100ms 窗口；预热 2、正式 4 个新成交，无其他响应类别。全部线程正常结束后，逐样本核对持久化用户、票种与金额，六笔订单 ID 唯一；阶段间正式库存不受预热影响，全库库存／唯一有效持有断言通过。该真实链路为补充验证，不冒称独立业务红灯或正式性能。

单元模拟时钟验证截止及迟到样本，故障回调验证忽略中断、有界失败与主线程中断保留；不是实际断网或停库。回调耗时包含意图查找、HTTP 编码／往返／读取及分类，非纯服务端延迟。全量后端、前端／浏览器、在线模型、速率／分位报告、资源采集、正式三档负载和 M6 本轮 NOT RUN。M5.1 仍进行中，下一行为为速率／分位与完整性判定，再补正式入口和资源采集。

## M5.1 第四个小步：速率／分位及完整性（2026-12-12）

关联 PP-06、PP-07、PP-08、PP-12。新增 PurchaseLoadSummary 及 13 项单元，先运行可编译抛错骨架：summary-red.log 为 13 项未通过（1 断言失败、12 运行错误），原因均为 Load summary not implemented，不以环境或编译失败充当红灯。最小实现后 summary-green.log：13 PASS。

统计用全部客户端尝试作总量与失败比例分母，分类不混合；速率分母为包含收尾的观测时长。唯一新订单 ID 须与数据库阶段增量相同，重复新成交、账本不匹配、认证／未确认结果、空样本或窗口未完成均不输出有效速率。分位基于全部样本（含失败与迟到），采用 nearest-rank，零样本为 null；坏时间、重叠及身份／迭代结构不生成数字。另明确提示非新增请求不少于新成交的负载，不能将快速拒绝或重放当成交能力。

已有 ClosedVuLoadHttpTest 加强每阶段真实数据库 ID 差集及汇总断言，不增加测试用例数量，不追认独立红灯。最终 verify-green.log：2026-12-12 15:02:42 +08:00，92 PASS（新增统计单元 13、旧相关 79），0 失败／错误／跳过，格式、编译和打包通过。两用户每阶段 100ms，预热 2、正式 3 个新成交，账本与统计一致。

.local/evidence/m5.1-summary/extract-results.py 实际 PASS，核对八份 XML，并用 Python Decimal 从原始安全样本独立重算速率与三个分位；证据含 short-run.json、reports/、results.json。该结果仅验证统计计算，不以几笔短样本宣称稳态性能，三档仍 NOT RUN。没有生产业务、事务、安全、迁移或前端变化。

全量后端、前端／浏览器、在线模型、资源／连接池采集、独立正式运行入口、三档负载及 M6 本轮 NOT RUN。M5.1 仍进行中，下一行为为资源／连接池采集与正式入口，完成后进入 M5.2。

## M5.1 第五个小步：资源与连接池单次采集（2026-12-12）

关联 PP-08、PP-12。LoadResourceProbeTest 11 项先运行可编译抛错骨架，resources-red.log：11 个运行错误，原因均为 Load resource sampling not implemented，非编译、依赖或环境失败。最小实现后 resources-green.log：2026-12-12 17:36:18 +08:00，11 PASS。

验证真实零值保留、不支持／非法 CPU 比例及负内存为 null、各来源异常独立且不泄漏原文、关闭池保留未知计数。JVM 适配器用 ManagementFactory 读取当前进程 CPU／堆／非堆与 OS 内存及环境，复用 RuntimeDiagnostics.pool，未修改生产接口或共享池。

已有 ClosedVuLoadHttpTest 增加计时回调外的每阶段前后快照，原订单／统计／账本断言保留。最终 verify-green.log：2026-12-12 17:38:25 +08:00，103 PASS（新单元 11、旧相关 92），0 失败／错误／跳过，格式、编译及打包通过。本轮预热 2、正式 4 个新成交，账本正确；四份真实资源快照包含 Windows 11／amd64、JVM 可用处理器 16、Java 21.0.13.1，池 max=10、瞬时 active=0／idle=10／waiting=0。

.local/evidence/m5.1-resources/extract-results.py 实际 PASS，归档九份 XML、short-run.json 与 results.json。采集是顺次前后快照，非原子或峰值；CPU 比例不是业务窗口均值，堆／非堆不是 RSS，OS 内存不是 MySQL 容器资源。真实短链路是补充验证，不追认为独立红灯或新集成用例。

生产业务、事务、安全、迁移和前端未修改。周期／峰值采样、数据库容器 CPU／内存、正式运行入口、三档性能、全量后端、前端／浏览器、在线模型和 M6 本轮 NOT RUN。M5.1 仍进行中，下一行为为有界周期采样与正式入口。

## M5.1 第六个小步：有界周期资源记录（2026-12-12）

关联 PP-08、PP-12。LoadResourceRecorderTest 8 项先运行可编译抛错骨架，recorder-red.log：1 断言失败、7 运行错误，均因 Periodic resource recording not implemented，非编译、环境或依赖失败。最小实现后 recorder-green.log：2026-12-12 17:46:59 +08:00，8 PASS。

覆盖容量上限、串行不重叠、异常后继续且不泄密、停止时中断／丢弃迟到结果、忽略中断的底层读导致有界失败、调用线程中断保留、运行中不得发布结果及非法参数。最大 10000 次采集尝试，1ms—10s fixed-delay 间隔，最大 10s 收尾；错误消耗容量，不为慢读增开线程。

已有 ClosedVuLoadHttpTest 加强周期采样接入，原前后快照、订单、统计及账本断言全部保留，不重复计作新增集成或红灯。最终 verify-green.log：2026-12-12 17:49:43 +08:00，111 PASS（新单元 8、旧相关 103），0 失败／错误／跳过，格式、编译和打包通过。真实两用户短链路每阶段 100ms，周期配置 25ms 延迟／32 次容量／2s 收尾，预热／正式保留 2／1 条读数，成交 2／4 与持久化账本一致。

.local/evidence/m5.1-recorder/extract-results.py 实际 PASS，归档十份 XML、short-run.json 与 results.json，核对周期时序、容量、资源数据、停止丢弃数和交易数。初读准备在购票计时前，采样生命周期覆盖窗口前后；不保证每个窗口区间命中或取得峰值，资源覆盖须独立于交易完整性判断。运行中的结果不发布，停止失败后永久拒绝有效记录。

未改生产业务、事务、安全、迁移或前端。数据库容器资源、正式入口、三档性能、全量后端、前端／浏览器、在线模型和 M6 本轮 NOT RUN。M5.1 仍进行中，下一行为为正式运行入口及隔离部署的资源记录。

## M5.1 第七个小步：可复现负载入口（2026-12-12）

关联 PP-06、PP-07、PP-08、PP-11、PP-12。新增 PurchaseLoadOptions 17 项规则测试，最小骨架先红：options-red.log 为 13 断言失败、4 运行错误，均由 Load run options not implemented 引起。最小实现后 options-green.log 17 PASS。默认 SMOKE，FORMAL 只接受规定三档及固定时长，容量非法或模式未知拒绝，输出不包含无关属性。

新增 purchase-load profile、scripts/run-purchase-load.ps1 与 PurchaseLoadIT，以既有支撑建立可执行入口；工程连接不制造业务红灯。相关验证 related-green.log：2026-12-12 18:02:01 +08:00，128 PASS（新单元 17、旧相关 111），0 失败／错误／跳过，格式、编译、打包通过。十一份 XML 在脚本运行前归档，防止被后次测试覆盖。

实际执行脚本默认 SMOKE：smoke-green.log，2026-12-12 18:04:26 +08:00 BUILD SUCCESS，Failsafe 入口 1 PASS，Surefire 参数 17 PASS（重复，不再累加）。运行 7a3b1185-33b1-42a4-b2f8-c2cce7b4f6a3：私有 MySQL、200 合成账号、256 票种、2 VUs、1s 预热＋2s 正式计时，分别成交 30／55，85 个订单 ID 唯一，数据库归属／金额／票种、库存、确认订单和唯一有效持有通过，周期资源记录 2／3 条。

.local/evidence/m5.1-entry/extract-results.py 实际 PASS，保留两类 XML、脚本日志及 run.json 副本，独立重算速率和分位、核对阶段账本计数。原始 run.json 在 .local/evidence/purchase-load/<运行 UUID>/；正常阶段先落盘再判门禁，未通过保持 FAILED，但故障触发／强制终止归档本轮未单独执行。

SMOKE 不计作三档 FORMAL。数据库容器 CPU／内存、10／50／100 VUs、入口故障归档、全量后端、前端／浏览器、在线模型和 M6 本轮 NOT RUN。没有生产业务、安全、迁移或前端改动。M5.1 仍进行中，下一行为为数据库容器资源记录及入口证据核对，再进入 M5.2。

## M5.1 第八个小步：数据库容器资源与阶段完成（2026-12-12）

关联 PP-08、PP-12。ContainerResourceProbeTest 15 项先运行最小骨架，container-red.log：4 断言失败、11 运行错误，均由未实现采集引起；container-green.log：2026-12-12 18:12:59 +08:00，15 PASS。验证 Docker CPU 差分／多核百分比、真实零值、缺失／重置／零分母／未知 CPU 数、原始异常／时间不泄漏、超时、中断保留及容器 ID 格式。

适配器只读本次容器的 no-stream stats，保留原始累计量与两次时间，3 秒等待；未知字段为 null，错误固定码。已有周期记录器只作必要的载荷泛型化，原调度／收尾断言全部保留。related-green.log：2026-12-12 18:15:39 +08:00，143 PASS（新 15、旧 128），0 失败／错误／跳过，格式、编译及打包通过。

真实入口 SMOKE：18:17:34 +08:00 BUILD SUCCESS，独立入口 1 PASS，参数 17 重复 PASS 不累加；运行 42d1ac9d-6f66-47af-921d-6b8327e60548，成交 25／41，容器周期样本 1／2；实际 CPU／内存、归属容器、配置限制与 66 笔订单账本通过。extract-results.py 实际 PASS，独立从原始计数复算 CPU，归档十二份相关 XML、两份脚本 XML和原始结果副本。

M5.1 门禁完成。Docker 故障注入、全量后端、前端／浏览器、在线模型和 M6 本步 NOT RUN；三档 FORMAL 随后在 M5.2 顺序执行，未预填结果。容器 usage 含缓存、stats limit 不等于配置限制，CPU 百分比非配额归一化，采样不保证峰值。

## M5.2—M5.4：正式三档、分析与真实性检查（2026-12-12）

关联 PP-06、PP-07、PP-08、PP-11、PP-12。在 M5.1 门禁通过后，严格依次实际执行 10／50／100 VUs FORMAL；每档 10s 预热、30s 测量，新建不同 Testcontainers MySQL、200 账号、4096 票种与一个热点活动。使用已通过 TDD 的入口及支撑，不人为制造性能业务红灯，不修改交易逻辑或放宽一致性约束。

| VUs | 结束时间（+08:00） | 预热／测量新成交 | 入口结果 |
| --- | --- | --- | --- |
| 10 | 18:22:29 | 208／654 | 1 PASS |
| 50 | 18:26:46 | 259／786 | 1 PASS |
| 100 | 18:30:37 | 306／820 | 1 PASS |

三份 Maven 日志均 BUILD SUCCESS，0 失败／错误／跳过，构建与格式检查通过。各命令另重复参数 17 项通过，不累计为新增 51 项；此前相关 143 项于 18:15:39 通过，之后实现未改，保留该范围，不冒称重跑全量后端。

测量阶段共 2260 个独立新成交，预热含入后独立三库共 3033 个，均验证订单 ID、数据库用户／票种／金额、库存边界、库存＋确认订单＝总库存与唯一有效持有。重放、业务拒绝、系统失败、处理中、认证／协议／传输未知全部为零；任何负载或资源容量未耗尽，采样收尾正常。

完整速率／P50／P95／P99、资源口径、部署环境与证据见 [性能报告](performance.md)。新订单/s 为 21.17／24.11／25.60，P95 为 1.42／3.14／5.12s；池活跃观测最大均为 10，等待为 0／40／90。M5.3 确认排队现象，与设计串行入口及池边界一致；未采 SQL 锁／I/O 剖析，不虚构单因归因。未复现业务缺陷，故无业务修复或额外修复红灯。

M5.4 的 archive-run.py 分别实际 PASS：从每个样本独立重算速率、nearest-rank 分位和 Docker CPU，核对持续窗口、类别、账本与资源。每档在下一档执行前保存 XML，summarize.py 实际 PASS，验证三容器及运行 ID 不重复、容器与启动日志一致、原始 SHA-256 匹配；汇总 CSV／JSON 在 .local/evidence/m5.2/。没有以采样最大值宣称真实峰值，没有将共进程环境外推生产容量。

M5 里程碑完成。完整后端、前端／浏览器重跑、在线模型、独立压测机、性能多轮置信区间、SQL 专项剖析和 M6 本轮 NOT RUN。下一步 M6.1 干净环境启动及后续交付审验。


## M6.1 干净源码与空库启动

2026-12-12，PP-01、PP-11、PP-12：scripts/verify-clean-startup.py 实际运行 c2990f74-1cee-4737-b996-d861fb59680b，十项工程检查 PASS，清理错误零。独立源码目录重新后端构建（ApplicationSmokeTest 1 PASS）、前端 npm ci／类型检查／构建通过；私有空 MySQL 上普通可执行 JAR 迁移七次、不自动 seed，显式 seed 两次及普通重启保留203账号／1活动／2票种／0订单。真实 Vite 代理及未认证401通过，本次进程与容器已清理。

证据 .local/evidence/m6.1/c2990f74-1cee-4737-b996-d861fb59680b/results.json、backend-build.log、reports、verified-app.jar；结果落盘18:46:35 +08:00。工程配置与启动任务不伪造业务红灯；复用工具链和依赖缓存，不代表全新机器、Compose或生产部署。M6.2 完整回归另行记录。


## M6.2 最终回归与 M6.3 审验

2026-12-12，真实新源码副本执行：后端完整verify于19:08:08 +08:00 BUILD SUCCESS，671项／72类，0失败／错误／跳过；前端156项／13文件、lint／格式PASS，M6.1类型检查及构建PASS后产品未改。真实Chromium8项于19:10:16的Maven验收中全部通过，额外启动冒烟1及浏览器编排1单列，不重复累计。

覆盖F01—F04、S01—S03、C01—C06、I01—I04、A01—A07及真实诊断／聚合；本轮A01—A07导出21份业务不变证据，独立JVM恢复包含原会话／原订单／冲突及账本。浏览器直接操作真实后端、Vite代理、私有MySQL，编排末尾库存与唯一有效订单检查PASS。截图已查看。前端首次错误日志路径导致未执行，保留NOT RUN记录；随后修正路径的实际结果如上。

证据.local/evidence/m6.2：backend-full.log、backend-reports、backend-results.json、frontend-results.json、agent-cases、process-restart、browser、browser-reports和results.json。verify-evidence.py --archive-backend及--final实际PASS，复核671项XML、8项浏览器JSON、156项前端、21场景事实引用、216产品文件一致及原始启动JAR哈希。M3三轮和M5三档历史证据再次复核PASS，未声称重新施加负载。只读确认41个本次日志／启动记录所属MySQL容器全部清理，详见cleanup-results.json。

M6.3需求与证据映射、实际环境／命令、版本和未提交状态、遗留边界见 [最终审验报告](audit.md)。P0基本验收PASS，未发现本轮可复现关键缺陷；在线LLM、生产／Compose等NOT RUN不在此结论内。原始证据为本机忽略归档，分享时按索引另行附带，不提交大体积缓存、产物或凭据。


## L1—L4 本地使用脚本追加验证

2026-12-12，PP-01、PP-08—PP-12，新增工程包装，不修改产品业务或负载支撑。初始化／重复初始化／停止数据库恢复，真实203账号／1活动／2票种／0订单通过；ADMIN及两个USER的真实Cookie＋CSRF登录、角色、当前身份、公开代理和匿名401通过；前后端停止与重启通过，最终保持运行。

状态投影9项从缺失行为红灯转绿；进程创建时间未知的停止保护先复现1失败再修正，含PID复用及所属树共3项。最终Python12项PASS，0失败／跳过。证据.local/evidence/local-scripts/dashboard-red.log、dashboard-green.log、process-guard-red.log、python-green.log。

可视化入口两次实际SMOKE均BUILD SUCCESS，每次负载入口1与参数17分别PASS，不累计为新增34项。首轮预热32／测量40；最终轮16／19，RPS9.098005、P95 526.3018ms，持久化门禁／独立库清理PASS。底层最终UUID2ceb4d8f-e1c4-4741-b86f-9a5b8d63c252；原始日志／run在.local/evidence/load-dashboard/af28b906-493e-4033-8c63-811e3d8202b6，XML另存local-scripts/load-reports。verify-dashboard.py独立核对最终阶段与UI状态，真实Chromium桌面／窄屏、无页级脚本错误、显示实际测量数据PASS，截图已查看。

最终服务与库只读结果runtime-results.json PASS：前端5174、后端8081、看板8090，演示订单仍0；原8080／5173服务未动。真实DeepSeek在线调用NOT RUN，当前MOCK；真实启动入口默认REAL并隐藏读Key。完整系统671／156／8及FORMAL三档本轮NOT RUN，保留M6/M5历史范围。说明见 [本地脚本指南](local-quickstart.md)。


## D2 管理活动只读说明与草稿时间交互修复

2026-12-13，PP-02、PP-10。当前演示活动CLOSED的冻结是原需求，补上原因／新建指引和可辨认禁用态，不解除后端保护。只读提示组件红灯1失败→6通过；时间关系前端校验红灯3失败→11通过。用户原值开售13日10:35、停售10:36、活动14日10:35满足规则，转换补充测试和真实浏览器创建HTTP201及持久化读取均通过，继续编辑／添加票种成功；原请求本身未复现，不虚构根因。

最终前端162项／13文件、类型／构建／lint／格式PASS；相关后端40项（EventDraftHttpTest8、EventScheduleTest12、EventStatusTest20）PASS；真实Chromium9项PASS，另启动1、Java浏览器编排1单列。首轮浏览器曾因旧选择器默认列表仅一项而8通过／1失败，改按测试活动名定位后重跑全9项通过，未删除或放宽断言。最终Maven完成10:44:38 +08:00。

证据.local/evidence/admin-usability：红绿日志、frontend-full.log、backend-reports、browser-first-failed.xml、browser-second.log、browser-results.json、live-ui.json、results.json。最终浏览器截图在.local/evidence/m1.5/browser/admin-usability-final-2。当前实际5174页面只读检查PASS、业务写入0；未读取模型Key或重启REAL实例。完整后端、压测、在线模型本轮NOT RUN。


## D3 初始化可执行包检查

2026-12-13：复现日志为JAR缺少主清单入口，包比源码新但不是Boot可执行包。新增4项先红后绿，最终Python16 PASS；实际重新构建／MySQL启动冒烟1 PASS、普通初始化及scripts工作目录下重复初始化两次成功。前后完整业务表及密码摘要相同，没有重置账号或交易数据。证据.local/evidence/init-jar-repair/results.json及原始日志／XML。未修改D2业务，不恢复reopen；完整系统／浏览器／在线模型／压测本轮NOT RUN。


## D4 显式开发库数据重置

2026-12-13：目标归属9项、确认／预览／备份保护5项先红后绿，全部Python30 PASS。新建临时MySQL与真实Java HTTP购票／取消／会话夹具验证：运行中拒绝、预览取消无变化、COMMIT前失败整体回滚、正常重置保留表及Flyway、重建203账号／1活动／2票种／60可售库存，历史订单／Key／会话清空。备份导入另一个空schema后八张数据表所有原行和数量一致，fixture清理通过，用户runtime文件哈希未变。

首轮恢复核验脚本因列标题解析错误FAIL，修正无表头输出并加强全行比较后，在另一全新实例完整PASS，证据integration-first.log与integration.log均保留。PowerShell语法PASS；对当前实际用户环境只做--preview，应用仍运行时如预期拒绝，不执行当前开发库重置。证据.local/evidence/reset-local-data，包括红绿、真实MySQL及备份恢复结果。完整业务回归／浏览器／在线模型／压测本轮NOT RUN。操作说明见本地指南第5节。


## D5：真实 DeepSeek 诊断失败定位与修复

日期2026-12-13，需求PP-09／PP-12；证据目录.local/evidence/deepseek-full。用户授权临时Key仅用于只读健康查询，不保存Key或模型推理原文。

| 检查 | 结果与边界 |
| --- | --- |
| 最小真实调用 | Python HTTP200；Java默认HTTP/2 0.589秒、HTTP/1.1 0.462秒均HTTP200；临时Key有效，不证明历史所有网络情况或单独IPv6线路 |
| 真实产品首轮工具请求 | HTTP200、tool_calls、get_system_health、解码PASS，11.7256172秒；原10秒适配器和阶段上限过短 |
| 预算TDD | 32项先2失败＋1错误，修复默认60／30／3秒和适配器60秒保护上限后32PASS；旧短预算超时／取消断言保留 |
| 字段路径缺陷 | 延长预算后仍INCOMPLETE；安全结构探针确认返回status／service／database，缺少/前缀；校验按设计拒绝 |
| 路径契约TDD | 20项先1FAIL，提示词明确JSON Pointer、必须以/开头及错误示例后20PASS；FactVerifier和声明解析未放宽 |
| 提示词修复在线复验 | 12.234秒COMPLETE／REAL／VERIFIED_CLAIMS，1证据3事实；临时结构探针仅观察元数据 |
| 最终相关回归 | 18类215PASS，0失败／错误／跳过；真实MySQL、会话、CSRF、HTTP与工具／证据／安全回归；模型除明确在线项外为受控替身或本地供应商夹具 |
| 最终包在线验收 | 无探针java -jar，12.157秒COMPLETE／REAL／VERIFIED_CLAIMS，1条get_system_health成功证据，3字段值、证据引用和采集时间全部匹配；临时进程已停止 |
| 构建与来源 | Maven verify成功，217源码哈希与工作区一致，最终可执行入口及修复类校验PASS；final-regression-results.json保存包SHA-256 |
| 原运行环境 | 原前后端PID及创建时间仍一致，HTTP200；未替换Key、重启原服务或清库。当前服务须正常停止／重新启动后加载新包 |
| 本轮NOT RUN | 前端全量、浏览器、后端全量、压测、其他在线问题类型；不以本次健康查询冒称所有在线诊断已验收 |

历史MODEL_FAILED采用安全通用原因，不能全部追认为本次两项根因；原实例也出现过1.782秒完整成功。本次确认的两个独立问题均保留失败证据，并通过修复后最终包在线验证。模型以后仍可能超预算或偏离格式，须如实返回失败／不完整，不能伪报成功。当前预算及启动方式见本地指南第6节。


## D6：管理员观察隔离压测

2026-12-13，PP-08／PP-10／PP-12，证据.local/evidence/admin-load。

| 层次 | 实际结果 |
| --- | --- |
| Python状态发布／本地配置／构建隔离 | 各缺失行为先红后绿；最终全量33PASS；源码复制排除target及私有配置 |
| 状态读取单元 | 4项先3FAIL后4PASS，真实值、白名单投影、过期、未知／损坏／超限读取 |
| 真实MySQL／HTTP | 管理员接口先404红灯；修复后连同读取及原诊断共9PASS，ADMIN200/no-store、匿名401、USER403、业务计数不变 |
| 前端 | API先6FAIL后6PASS；子区域先7FAIL后8PASS；父监控集成先1FAIL后通过；最终全量177PASS，类型／构建、lint及格式通过 |
| 首次联调 | 运行中Windows JAR无法rename，构建FAIL；页面正确显示失败。新增独立构建回归先失败后通过，未停止原服务 |
| 第二次联调 | 隔离短压测PASS，浏览器后续数值核对因夹具baseURL遗漏FAIL，保留证据，未修改产品断言 |
| 最终联调 | run 6a7f1112-08f9-4640-b75c-aa66beee8bd7，独立SMOKE真实MySQL／持久化核验PASS；Chromium管理员42次实时观测RUNNING→PASS，页面／API／阶段归档一致 |
| 最终数值 | 累计成交82含预热；MEASURED成交46、22.504669 RPS、P95 328.0023ms、系统失败0；当前业务请求计数0 |
| 最终可视化 | 桌面1280与手机390无横向溢出，样式截图已核查；最终只改按钮宽度后读取同一真实归档复查，不再施压 |
| 清理／来源 | 本次临时进程停止、原服务仍HTTP200；源码与成功隔离构建一致；数据及Key未重置或替换 |
| NOT RUN | 全后端、原全部浏览器用例、正式10／50／100VUs、真实模型；不以相关回归或SMOKE冒称全系统验收 |

启用需正常重启本地前后端一次并使用新压测脚本；原看板已运行时先等其结束再停止／重启。使用入口见本地指南第7节。原根目录JAR重打包失败的中间产物由正常重启时既有可执行包校验／重建处理，不为压测停止用户服务。


## D7：Agent直接结论与解释

2026-12-13，PP-09／PP-10；证据.local/evidence/agent-explanation。

| 检查 | 实际结果 |
| --- | --- |
| 健康结论TDD | 5项先4FAIL／1PASS；补正常／异常／不足／冲突说明后连同原组装19PASS |
| 其他说明TDD | 补成功率口径、零分母、池现象与库存筛选解释；修正夹具完整性后解释／原组装／事实共38PASS，失败日志保留 |
| 最终相关后端 | 19类227PASS，真实MySQL／HTTP／会话／安全与证据回归；正常健康为实际探测，DOWN场景为受控依赖替身 |
| 浏览器 | Chromium 1场景PASS，Java编排1PASS；真实前后端／私有MySQL，MOCK模型，健康问题直接显示正常结论；保留原事实、时间、引用、限制、退出与越权断言 |
| 前端 | 首次fork启动环境错误未执行用例，限制2worker后177PASS；类型／构建／lint／格式通过，未跳过断言 |
| 来源及构建 | 228源码文件哈希与独立验证副本一致，可执行包构建通过；原运行JAR和Key未替换 |
| NOT RUN | 全量后端、其他浏览器场景、正式压测、在线DeepSeek；本次不冒称完成所有在线问答验收 |

结论由当前已校验facts生成，继续拒绝未验证模型文案。完整健康字段才可判定快照正常；未知／不足／冲突明确无法判断，工具失败不判为健康。连接等待不直接归因持续瓶颈，库存非零不承诺购票成功。answerMode与status语义不变，健康正常与Agent执行完整性分开；重启后端加载修复，无需改Key或清库。
