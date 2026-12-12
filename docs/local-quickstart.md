# 本地初始化、启动与可视化压测

前提：Python 3.12+、Java 21、Maven、Node 22.12+／npm、Docker Desktop Linux。所有命令从仓库根的 PowerShell 执行。脚本不清库，不操作已有数据库；默认端口被占用时寻找后续空闲端口，最终以脚本输出为准。

## 1. 初始化数据库和初等数据

运行 scripts/init-local.ps1；JAVA_HOME 未指向 Java21 时，附加 --java-home 指向自己的 JDK21目录，可选 --maven-repository 指向自己的缓存。成功后会记住所选Java路径，供后续脚本使用。

脚本为本项目创建带归属标记的 MySQL8.4.7 容器及持久卷，仅绑定127.0.0.1随机端口；复用现有 Flyway 和显式 seed 入口，不维护第二套手工表结构／密码SQL。缺少或过期的JAR会重新构建，并执行真实MySQL启动冒烟。

| 初始账号 | 角色 | 密码 |
| --- | --- | --- |
| demo-admin | ADMIN | 初始化成功时终端输出的合成密码 |
| demo-user-1 | USER | 同一次初始化输出的合成密码 |
| demo-user-2 | USER | 同一次初始化输出的合成密码 |

新库中另有200个load-user账号、一个已发布活动、普通票199元／50张和VIP399元／10张。演示售票从初始化前开始，一天后结束、两天后活动开始。此处复用现有seed的共享合成初始密码方案，各账号仍有独立BCrypt盐；不用于真实用户。密码每个本地实例随机生成，不硬编码到源码。

可重复执行初始化，已有密码、状态、库存和售票时间不变；不会重置过期活动。私有数据库密码和合成账号密码位于Git忽略的 .local/dev/runtime.json，供本地重复启动使用，不应分享该文件。DeepSeek Key不会写入该文件。删除状态文件不会清理数据库／卷，也可能失去本地凭据；不要用删文件代替重置。

## 2. 启动前后端与 DeepSeek

运行 scripts/start-local.ps1，默认REAL模式，隐藏询问DeepSeek API Key。也可在当前终端事先配置 DEEPSEEK_API_KEY 或 PULSEPASS_LLM_API_KEY（后者优先）；模型默认deepseek-chat，可用 --model覆盖。Key仅传给后端进程，不通过命令行参数、前端构建变量或本地状态文件保存。脚本不会自动读取.env文件。

已运行时先用 scripts/stop-local.ps1 停止，再切换在线配置。离线演示运行 scripts/start-local.ps1 --model-mode MOCK，页面会明确标识MOCK。本次没有用户提供的真实Key，因此真实供应商调用为NOT RUN，当前运行实例为MOCK。

后端绑定127.0.0.1，首选8080；前端首选5173，使用Vite同源代理。可通过 --backend-port、--frontend-port指定搜索起点；不复用或停止被占用端口的原服务。脚本等待公开接口及真实代理就绪，输出可访问URL。普通启动不执行seed、不删除数据。日志分别位于 .local/dev/backend.log、frontend.log、npm-ci.log和必要的build.log。

启动REAL只表示配置并启动后端，不证明密钥有效或供应商调用成功。通过管理员登录，在“运营Agent”提交问题后才能观察真实调用结果；接口固定 https://api.deepseek.com/chat/completions，密钥无效／网络失败会明确失败或不完整，不能将其视为零值或在线验证通过。

## 3. 带可视化的压力测试

运行 scripts/run-load-dashboard.ps1，默认SMOKE：2 VUs、1秒预热、2秒测量。可加 --java-home、--maven-repository；初始化已记忆Java21时可以省略。脚本后台启动本地看板，首选 http://127.0.0.1:8090，端口占用时自动选择后续端口，命令返回实际网址。

正式负载使用 scripts/run-load-dashboard.ps1 --mode FORMAL --vus 10；也支持50、100，固定10秒预热＋30秒测量。每次一个档位；看板保持展示最终结果，下一档前先运行 scripts/stop-load-dashboard.ps1，再启动下一档。可选 --tickets-per-phase 控制每阶段票种数量（32—8192），默认正式2048、短模式128；--port指定看板端口搜索起点。

每次压测新建自己的Testcontainers MySQL，独立200账号和充足票种；不向当前前端／演示库施压，不需要演示管理员密码，不调用在线模型。应用、负载驱动和JVM采样共进程，不能作为独立压测机容量结论。

页面展示真实构建／数据库／准备／测量及核验状态、完成日志中的新成交／重放／拒绝／处理中／系统失败、累计新成交曲线，以及阶段归档后的总RPS、新订单率、P50／P95／P99和有效负载结果。顶部计数和曲线含预热；最终测量表只读MEASURED，不混用预热。若Maven失败、持久化门禁失败或最终证据丢失，页面明确FAIL；运行中的临时FAILED归档不提前解释为失败。未知指标显示“尚未取得”。

只在本机提供只读页面／状态接口；不提供任意命令、URL或SQL输入。阶段来自已发生日志和归档，不伪造精确百分比；“看板在线”含构建和准备，并非正式负载时长。曲线每秒采样、仅保留当前页面最近120点，刷新后重新观测，不伪造历史曲线。

归档位于 .local/evidence/load-dashboard/<UUID>/：maven.log、dashboard-result.json、runs/<负载UUID>/run.json，保留实际参数、样本、资源及库存账本。看板刷新失败保留旧值并明确连接中断；停止看板不会删除已完成证据。

## 4. 停止

scripts/stop-local.ps1 停止本次前后端；附加 --database 停止所属MySQL，数据卷仍保留。scripts/stop-load-dashboard.ps1 停止所属看板及尚在运行的压测进程树。进程终止同时核对PID及创建时间，避免PID复用误停；容器核对归属标签。没有自动删除数据库、卷或全局停止服务的动作。

## 本次验证

实际初始化两次并核验203账号／1活动／2票种／0订单；三个账号的真实Cookie＋CSRF登录、角色及当前身份通过；前后端停止重启通过。压测状态9项和停止归属保护3项共12项单元通过，保留先红后绿；真实SMOKE及Chromium桌面／窄屏验证结果见 .local/evidence/local-scripts。后端、前端业务和原交易测试未改；本轮不冒称重新执行完整671／156／8回归或在线模型。
