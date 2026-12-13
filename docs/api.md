# PulsePass 接口契约

当前范围：认证、活动与票种管理、发布关闭、公开查询、原子购票、本人订单及取消重购，以及管理员运行诊断、持久化订单和库存聚合、只读 Agent chat API。票务、监控与管理员 Agent 工作台已接入正式接口；公开 A01—A07 完整矩阵仍待后续验收。机器可读契约见 [OpenAPI](openapi.json)，不将测试中的权限探针视为产品 API。

## 1. 认证与会话约定

使用服务端 Cookie 会话，无客户端角色或用户 ID 授权参数。SESSION Cookie 为 HttpOnly、SameSite=Lax，空闲超时 30 分钟；HTTPS 部署设置 SESSION_COOKIE_SECURE=true。会话及 CSRF 状态由 MySQL 持久化，结构由 Flyway 维护。

登录采用 Spring Security 表单认证，请求媒体类型为 application/x-www-form-urlencoded，响应为 JSON。用户名区分大小写，与数据库账号唯一约束一致。前端通过同源请求携带 Cookie，不自行拼接会话 ID。

## 2. 接口列表

| 方法 | 路径 | 权限 | 输入 | 成功输出 |
| --- | --- | --- | --- | --- |
| GET | /api/auth/csrf | 公开 | 无 | 200，headerName 与 token；浏览器保存会话 Cookie |
| POST | /api/auth/login | 公开，但须 CSRF 校验 | 表单 username、password；请求头携带当前 CSRF token | 200，当前用户 id、username、role |
| GET | /api/auth/me | 已登录 | 会话 Cookie | 200，当前用户 id、username、role |
| POST | /api/auth/logout | 已登录，须 CSRF 校验 | 会话 Cookie、当前 CSRF token；无需表单字段 | 200，status 为 LOGGED_OUT，持久化会话失效 |

响应仅返回允许公开的身份字段，不序列化完整认证主体、密码摘要或会话内部属性。额外提交 userId、role 不会改变认证结果。

## 3. 客户端调用顺序

1. 获取 CSRF 接口，保留 Cookie，将 token 作为 headerName 指定的请求头值发送。
2. 发送登录表单。成功后使用 GET /api/auth/me 确认当前身份；不得仅根据本地账号或角色判定权限。
3. 登录会更换会话 ID 并使登录前 CSRF token 失效；登录后重新获取 token，再执行退出或其他状态变更。
4. 退出后旧 Cookie 不再有效。收到 401 时恢复未登录状态；收到 CSRF_INVALID 时重新获取 token，并由调用场景决定是否重试。

登录、退出均只允许 POST 改变状态。GET 退出路径不会注销会话。CSRF 接口响应不可缓存；密码、会话 Cookie 和 token 不应写入日志。

登录页启动时先查询当前身份，401 表示未登录；其他失败显示状态未知并允许重新检查。登录与退出提交期间阻止重复提交，密码提交后立即清空；网络错误或无法验证的成功响应不展示操作成功，仅通过当前身份查询恢复状态，不自动重发凭据。前端不将身份、密码或令牌写入 localStorage／sessionStorage。

## 4. 认证错误

错误 JSON 包含 code、message、requestId；响应头 X-Request-Id 与正文一致。错误不包含密码、数据库连接信息或堆栈。

| HTTP | code | 场景 |
| --- | --- | --- |
| 401 | UNAUTHENTICATED | 未登录、会话失效、会话过期；包括无 CSRF token 的受保护写请求 |
| 401 | INVALID_CREDENTIALS | 账号或密码错误；不存在的账号使用相同提示 |
| 403 | CSRF_INVALID | 登录请求或已登录状态变更请求的 CSRF token 缺失、无效或属于登录前会话 |
| 403 | FORBIDDEN | 已登录但角色不允许访问目标接口 |
| 503 | AUTH_UNAVAILABLE | 认证依赖发生内部故障；使用通用提示，不将故障当作密码错误 |

AUTH_UNAVAILABLE 已用受控认证适配器故障验证，未用该结果代替真实数据库停机恢复测试。

## 5. 路由权限边界

| 路由 | 服务端规则 | 实现边界 |
| --- | --- | --- |
| GET /api/events 及子路径 | 游客、USER、ADMIN 可读 | 仅已发布及已关闭活动；草稿详情返回 404 |
| /api/orders 及子路径 | 仅 USER | ADMIN 不可购票；本人订单归属校验在 M2 实现 |
| /api/admin 及子路径 | 仅 ADMIN | 活动管理已实现；诊断与 Agent 后续实现 |
| 其他 /api 路径 | 默认要求登录 | 具体操作继续按各模块契约限制 |
| /actuator 路径 | 当前全部拒绝外部访问 | 不公开详细运行指标 |

权限测试以仅存在于测试源码的处理器验证拦截顺序和执行次数，不表示订单或 Agent 已经可用。业务与诊断控制器必须放在 /api 路径下，新增公开接口须明确评审其权限规则及测试。

## 6. 活动与票种接口

所有写接口为 ADMIN 专用，携带会话 Cookie 及当前 CSRF 请求头，JSON 媒体类型为 application/json。未登录 401、角色不足或 CSRF 校验失败 403，未找到资源 404；已处理的业务错误包含 code、message、requestId 及匹配的 X-Request-Id 响应头。

| 方法 | 路径 | 功能与成功结果 |
| --- | --- | --- |
| POST | /api/admin/events | 创建草稿，201；Location 指向管理员详情 |
| GET | /api/admin/events | 管理员分页查询全部状态，200 |
| GET | /api/admin/events/{eventId} | 管理员详情，可见草稿，200 |
| PATCH | /api/admin/events/{eventId} | 局部编辑草稿，200 |
| POST | /api/admin/events/{eventId}/ticket-types | 添加草稿票种，201 |
| PATCH | /api/admin/events/{eventId}/ticket-types/{ticketId} | 编辑匹配活动下的草稿票种，200 |
| POST | /api/admin/events/{eventId}/publish | 服务端确认真实票种存在后发布，200 |
| POST | /api/admin/events/{eventId}/close | 关闭活动，重复关闭返回既有关闭状态，200 |
| GET | /api/events | 公开分页查询已发布／已关闭活动，200 |
| GET | /api/events/{eventId} | 公开详情及票种；草稿和不存在资源均为 404 |

活动创建字段为 name、description、location、eventStartsAt、saleStartsAt、saleEndsAt，均须提供；描述可为空字符串。名称、描述、地点长度上限分别为 200、4000、255，名称和地点不能全为空白并会去除首尾空白。时间须带时区，按 UTC 微秒精度规范化；售票开始早于结束，结束不晚于活动开始。创建状态由服务端固定为 DRAFT。

票种创建字段为 name、priceCent、totalStock，均须提供；名称上限 100 且不能为空白，金额为非负整数分，允许免费票，总库存为正整数。可售库存由服务端赋为总库存，不接受客户端 availableStock。草稿总库存编辑同步调整可售库存，因为草稿不能产生购票订单。

PATCH 中缺省或显式 null 表示保留原字段，空字符串可用于清空描述；合并后的完整数据仍须通过校验。未知 JSON 字段、浮点整数及字符串数值均拒绝，不能提交 status 或伪造库存。发布和关闭操作没有可控制状态的请求字段；hasValidTicketType 等客户端声明不会替代真实票种查询。

分页使用 page（从 0 开始，默认 0）及 size（1—100，默认 20），按活动 ID 降序稳定排列；响应为 items、page、size、totalElements。公开查询始终在服务端过滤草稿，附加 status=DRAFT 不会改变可见范围。列表与票种详情使用同一数据库一致性快照。

详情包含活动字段、status、salesStatus、purchasable、observedAt 和 ticketTypes；票种包含 id、eventId、name、priceCent、totalStock、availableStock、purchasable。salesStatus 可为 DRAFT、CLOSED、NOT_STARTED、ENDED、SOLD_OUT、ON_SALE，按数据库当前时间和真实库存推导。purchasable 仅表示采集时条件，最终购买仍须交易接口判定。

| HTTP | 业务码 | 场景 |
| --- | --- | --- |
| 400 | INVALID_EVENT_FIELDS / INVALID_EVENT_SCHEDULE | 活动字段或时间关系不合法 |
| 400 | INVALID_TICKET_TYPE / INVALID_PAGINATION / INVALID_REQUEST | 票种、分页、未知字段或 JSON 类型不合法 |
| 404 | EVENT_NOT_FOUND / TICKET_TYPE_NOT_FOUND | 不存在、公开不可见或票种不属于目标活动 |
| 409 | NO_VALID_TICKET_TYPE / INVALID_EVENT_STATE | 缺少票种、重复发布、草稿直接关闭或关闭后重新发布 |
| 409 | EVENT_FIELDS_FROZEN | 发布或关闭后编辑活动、添加或编辑票种 |
| 503 | DEPENDENCY_UNAVAILABLE | 数据库异常，响应不暴露连接或 SQL 信息 |

## 6. 原子购票（M2.3）

POST /api/orders 仅允许已登录 USER；ADMIN 返回 403。使用现有会话及登录后的 CSRF token。请求头 Idempotency-Key 必填，格式为 1—128 位 ASCII 字母、数字或 ._:-，区分大小写且不修剪空白。JSON 仅允许 ticketTypeId，必须为正整数；不接受用户、角色、价格或数量，单次固定购买一张。

成功响应字段为 orderId、ticketTypeId、status（CONFIRMED）、amountCent（服务端票价整数分）。首次成功 201，Idempotency-Replayed 为 false；同用户同 Key 同票种重放 200，该响应头为 true，返回历史成功结果。响应金额、确认状态和订单 ID 的语义保持不变，不承诺 JSON 属性顺序或空白逐字节相同。

参数通过格式校验即按当前用户、PURCHASE 操作及 Key 独立绑定，票种不存在、活动不可售、售罄或限购也不解除绑定。相同 Key 换票种始终 409；业务失败不缓存结果，相同参数可在条件变化后重试。不同用户的相同 Key 互相隔离。成功响应与库存、订单原子提交并长期保留，当前无过期清理。

| HTTP | 业务码 | 行为 |
| --- | --- | --- |
| 400 | INVALID_IDEMPOTENCY_KEY | 缺少或不合法 Key，无绑定或交易副作用 |
| 400 | INVALID_PURCHASE_REQUEST / INVALID_REQUEST | 非正票种 ID、缺失字段、错误 JSON 类型或额外字段；无绑定 |
| 401 / 403 | UNAUTHENTICATED / FORBIDDEN / CSRF_INVALID | 身份、角色或 CSRF 被拒绝，无交易副作用 |
| 404 | TICKET_TYPE_NOT_FOUND / EVENT_NOT_FOUND | 资源不存在，合法参数绑定保留 |
| 409 | IDEMPOTENCY_CONFLICT | Key 已绑定其他票种，不覆盖原绑定 |
| 409 | EVENT_NOT_ON_SALE | 草稿、关闭、未开始或已结束售票，无订单及扣库存 |
| 409 | LIMIT_REACHED | 同用户同票种已有有效订单，换 Key 仍受限 |
| 409 | OUT_OF_STOCK | 当前票种已售罄 |
| 409 | REQUEST_IN_PROGRESS | 锁冲突或查询／事务超时；保留原 Key 及参数重试 |
| 500 / 503 | INTERNAL_ERROR / DEPENDENCY_UNAVAILABLE | 不泄露内部异常；结果未向客户端确认，保留原 Key 重试 |

绑定事务超时配置 5 秒，购票事务配置 8 秒，均非 HTTP 总耗时承诺。失败响应包含 code、message、requestId，X-Request-Id 与正文一致。不得因网络异常或未知提交结果自动换 Key。原订单取消后旧 Key 仍返回历史 CONFIRMED 响应，新意图才使用新 Key；实时订单状态使用下述本人查询接口确认。

M4.1 补充：进入已授权购票处理的成功与失败响应均带应用生成的 X-Request-Id，用于关联购票完成日志；错误正文 requestId 与响应头一致。每次 HTTP 重试有自己的请求 ID，历史购票正文及幂等 Key 语义保持不变。M4.2 起可通过下述管理员诊断接口读取运行指标，不开放匿名指标入口。

## 7. 本人订单与取消（M2.4）

以下入口仅 USER 可用；未认证 401，ADMIN 403，当前身份始终来自服务端会话。请求体或查询参数中的 userId、role 不能选择订单归属。他人订单与不存在订单均返回 404 ORDER_NOT_FOUND。

| 方法 | 路径 | 输入 | 成功响应 |
| --- | --- | --- | --- |
| GET | /api/orders | page 默认 0，须非负；size 默认 20，范围 1—100 | 200，items、page、size、totalElements |
| GET | /api/orders/{orderId} | 本人订单 ID | 200，当前订单视图 |
| POST | /api/orders/{orderId}/cancel | 本人订单 ID、当前 CSRF；无需请求体或 Idempotency-Key，附加请求体字段不参与决策 | 200，首次或既有取消结果 |

订单视图包含 orderId、userId、ticketTypeId、amountCent、status、createdAt、cancelledAt。金额为成交时服务端整数分；status 为 CONFIRMED 或 CANCELLED。时间为 UTC，确认订单 cancelledAt 为 null，取消后保存首次取消时间。分页包含确认与取消历史，按创建时间降序、订单 ID 降序排列，总数与当前页来自同一一致性快照；超出页返回空 items，历史不物理删除。

首次取消必须严格早于活动开始，采用获取活动、票种、订单锁后的数据库时间。活动已关闭或售票已结束不影响取消；首次取消与归还一张库存原子提交。已取消订单的重试直接返回既有取消结果，不再次归还库存，即使已越过活动开始时间。取消不改写历史购票成功响应；旧购票 Key 仍重放原 CONFIRMED 结果，实时状态使用本人订单查询确认。新购票意图用新 Key，仍须满足售票及库存条件。

| HTTP | 业务码 | 场景 |
| --- | --- | --- |
| 400 | INVALID_PAGINATION / INVALID_REQUEST | 非法分页范围、非整数或超出整数范围 |
| 404 | ORDER_NOT_FOUND | 订单不存在或属于他人，两者不区分 |
| 409 | CANCELLATION_DEADLINE_PASSED | 活动开始时及之后首次取消被拒绝，订单库存不变 |
| 409 | REQUEST_IN_PROGRESS | 取消锁冲突或查询／事务超时，保留原订单 ID 重试 |
| 500 / 503 | INTERNAL_ERROR / DEPENDENCY_UNAVAILABLE | 不泄露内部信息；查询当前状态或重试原操作 |

取消事务预算 8 秒，不等同 HTTP 总耗时上限。网络异常不能直接提示取消成功；使用原订单 ID 查询或重试取消，无须换 Key 或创建新订单。所有业务错误包含匹配的 requestId 与 X-Request-Id。

## 8. 管理员运行诊断（M4.2 首个小步）

GET /api/admin/diagnostics，仅 ADMIN；未认证 401，USER 403，在探测之前拦截。该只读 GET 无须 CSRF，不接收业务参数；客户端参数不能更改身份、数据源或统计窗口。响应 Cache-Control: no-store；详细 Actuator 仍不可访问。

| 字段 | 语义 |
| --- | --- |
| health | status 为 UP／DOWN／UNKNOWN，service 为应用实际存活状态，database 为实际连接校验的 UP／DOWN，observedAt 为 UTC 采集时间 |
| pool | available、observedAt、active、idle、max、waiting、unavailableReason；计数单位为连接数 |
| purchase | [购票指标](metrics.md)中的真实累计快照，包括 startedAt、observedAt、计数、有限拒绝原因、延迟累计及成功率 |
| purchaseWindow | 固定 SINCE_COLLECTOR_START，应用上下文重建后清零，不是历史查询窗口 |
| latencyUnit | 固定 MILLISECONDS；服务端处理计时，不含前置认证及网络往返 |
| successRateIncludesReplay | true；分母及零分母 null 规则见指标文档 |
| p95Available | false；尚无 P95 数据，留待 M5 实测，不以均值或最大值替代 |

池不支持、未启动、已关闭或采集失败时 available=false，active／idle／max／waiting 四项均显式为 null，原因分别为 POOL_NOT_SUPPORTED、POOL_NOT_STARTED、POOL_CLOSED、POOL_METRICS_UNAVAILABLE。池正常运行时 unavailableReason 为 null。数据库访问链路可能因为池耗尽而 DOWN，不能据此直接声称数据库服务器停止；池指标仍可 available=true。

200 表示快照已取得，不保证 health.status=UP。每个部分独立标注采集时间，不构成跨组件的数据库一致性快照。接口不返回数据源地址、凭据或原始异常；MySQL 会话认证自身不可用时可能先返回认证依赖错误，不能承诺在数据库故障时仍可通过该 HTTP 接口观察状态。持久化订单聚合使用下面的独立接口。

## 9. 持久化订单与库存聚合（M4.2 第二个小步）

GET /api/admin/order-statistics，仅 ADMIN；未认证 401，USER 403，在统计读取前拦截。只读 GET 无须 CSRF，200 响应 no-store。只允许以下四个参数，各最多一次；空值、符号、非整数、溢出、重复或未知参数均返回 400 INVALID_STATISTICS_QUERY，不执行统计读取。

| 参数 | 范围与语义 |
| --- | --- |
| eventId | 可选正 BIGINT；限制活动 |
| ticketTypeId | 可选正 BIGINT；限制票种；与 eventId 同时给出时取交集 |
| page | 默认 0，范围 0—2147483647；从零开始 |
| size | 默认 20，范围 1—100；偏移以 long 计算 |

返回 observedAt、page、size、totalElements、totals、items。observedAt 为 UTC 采集完成时间，不是数据库提交水位。totalElements 是符合筛选的票种数；totals 包含 totalStock、availableStock、confirmedOrders、cancelledOrders，覆盖全部筛选结果。items 是当前页票种明细，每行包含 eventId、eventName、eventStatus、ticketTypeId、ticketName 及上述四项数量；按活动 ID、票种 ID 升序排列，不返回用户、订单 ID、幂等 Key 或内部响应。

统计包含草稿、已发布及已关闭活动的现存票种，没有票种的活动不产生虚构明细。无匹配时 200、items 为空且汇总为真实空集合的零值；超出页范围 items 为空，但 totalElements 与 totals 仍为全部筛选结果。不存在的正 ID 或活动／票种不匹配均视为无匹配检索，不返回 404。

confirmedOrders 是当前 CONFIRMED 数，cancelledOrders 是保留的 CANCELLED 历史数；取消不占确认库存，旧 Key 重放不增加订单，重新购票保留另一笔记录。数据来自 MySQL 一致性快照，不随进程重启清零，不采用购票运行计数；不是按时间窗口累计的请求统计。库存与订单不符时原样报告，不写入修复或伪造确认订单。

汇总与明细使用同一只读 REPEATABLE READ 事务。任一读取失败则不返回部分结果：依赖或事务失败为 503 DIAGNOSTICS_UNAVAILABLE，非预期异常为 500 INTERNAL_ERROR，错误正文 code、message、requestId 与 X-Request-Id 对应且不泄漏底层信息。认证自身依赖失败仍可能由认证层先返回 503 AUTH_UNAVAILABLE。3 秒事务预算不包含整个 HTTP 处理或共享连接获取的硬截止，不改变交易数据源配置。

## 10. 管理员只读 Agent chat

POST /api/admin/agent/chat 是正式后端接口，要求可信 ADMIN 会话和当前 CSRF 请求头；游客 401、USER 403，缺少或无效 CSRF 403，在读取工具或调用模型之前拦截。入口不接受请求体中的角色、用户 ID、历史、工具、证据、供应商地址或预算覆盖。

| 输入约束 | 契约 |
| --- | --- |
| 媒体类型 | application/json，可带字符集参数，内容使用 UTF-8 |
| 请求对象 | 仅 question 一个字符串字段，例如问题文本“系统现在正常吗？” |
| 问题长度 | 非空白且至多 2000 个 UTF-16 代码单元；保留原文本，不自动改写 |
| 请求体上限 | 8192 字节，包括 JSON、转义和空白；声明长度和实际读取均受限 |
| 严格解析 | 拒绝重复键、未知字段、非对象、非字符串、尾随 JSON 与格式错误 |
| 查询参数 | 不允许；每次只开始一个新执行，不接受客户端对话历史 |

HTTP 200 表示已取得结构化执行结果，客户端必须读取 status，不能把 200 一律显示为诊断成功。响应字段如下；事实与证据结构详见 OpenAPI 的 AgentAnswer、AgentFact、AgentEvidence。

| 字段 | 含义 |
| --- | --- |
| executionId | 本次应用生成的 UUID |
| status | COMPLETE：模型正常结束、工具均成功且非空声明全部通过；INCOMPLETE：有事实但执行或声明校验不完整；FAILED：无可验证事实 |
| modelMode | MOCK 或 REAL；不伪装在线模型 |
| answerMode | VERIFIED_CLAIMS 或 DETERMINISTIC；后者说明模型声明未通过验证 |
| answer | 应用生成的标签、校验值、范围、采集时间与证据引用，不透传原始模型文案 |
| facts | 校验后的 evidenceId、字段、值、单位、采集时间、筛选参数及来源字段 |
| evidence | 本次最多 10 条应用证据，包含规范化参数、状态、观测／记录时间、脱敏数据及安全错误码 |
| limitations | 模型模式、回退、未知、失败、预算及不能证明持续因果的限制说明 |

失败工具的 data／observedAt 为 null，综合诊断保留组件独立时间；成功率、延迟等口径见架构和指标文档。模型不可用但应用能生成完整响应结构时仍为 HTTP 200、body.status=FAILED 或 INCOMPLETE，保留已获得证据，不伪造零值。

| HTTP | code | 场景 |
| --- | --- | --- |
| 400 | INVALID_AGENT_QUESTION | 问题、结构、重复／未知字段、尾随 JSON 或查询参数不合法 |
| 401 | UNAUTHENTICATED | 未登录或会话失效 |
| 403 | FORBIDDEN／CSRF_INVALID | 不是可信管理员或 CSRF 无效 |
| 413 | AGENT_REQUEST_TOO_LARGE | 请求体超过 8192 字节 |
| 415 | UNSUPPORTED_MEDIA_TYPE | 媒体类型不是 application/json |
| 500 | INTERNAL_ERROR | 应用未能生成结构化执行结果的未预期故障 |
| 503 | AGENT_UNAVAILABLE | 控制器链路依赖异常，尚未取得结构化执行结果 |

错误正文只含 code、固定 message 和 requestId，不回显问题、异常或供应商信息。成功及控制器错误响应均 no-store，并返回应用生成的 X-Request-Id；忽略客户端自报请求 ID，错误正文和响应头保持一致。安全过滤器仍使用现有认证错误契约。成功日志关联 requestId、executionId、状态、模型／答案模式和证据数；不记录问题、工具结果、凭据或原始模型输出。

默认 Mock 固定文案会被安全装配器识别为不可验证模型文案，返回标注 DETERMINISTIC／INCOMPLETE 的真实事实；不能将此状态改称完整在线推理成功。产品工作台已接入此契约，公开 A01—A07 完整验收仍待后续步骤。


## 本地隔离压测观察（D6）

GET /api/admin/load-test，ADMIN会话，Cache-Control: no-store；游客401、USER403。200返回available、reason、stale、snapshot；未配置NOT_CONFIGURED、未运行NO_RUN、非法／不可读STATUS_UNAVAILABLE均available=false、snapshot=null，不冒充零值。正常snapshot包含status(RUNNING/PASS/FAIL)、stage、mode、vus、runId、elapsedSeconds、observedAt、counts、measured、failureCode。counts含预热；measured仅MEASURED阶段，没有归档为null，单项未知为null。RUNNING超过10秒停更stale=true；已结束归档仍可查看，需结合runId与observedAt。不返回日志或路径，不提供写入或启动压测操作。


### D7 Agent回答说明

/api/admin/agent/chat的响应字段不变。answer现在在原事实明细前给出基于已校验facts的结论与解释，保留当前evidenceId引用；正常／异常结论只限本次采集，证据不足明确无法判断。status描述执行完整性，与健康状态不同：INCOMPLETE也可能包含已成功取得的健康结论。未验证模型自由文案仍不展示。
