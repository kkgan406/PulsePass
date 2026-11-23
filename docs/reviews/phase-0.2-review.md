# Phase 0.2 审验记录

## 基本信息

- 审验日期：2026-11-23；环境：Windows、PowerShell、Git 2.45.2.windows.1，目录 `F:\job_project\PulsePass`。
- 分支：`main`；审验时 HEAD：`5ef4f5318a2fe285d1fc268d7675e924e3dde195`。
- 范围：数据库逻辑设计、订单约束、同步事务、已有模型一致性和仓库变更；目标是完成可审查的 Phase 0.2 文档，不执行 DDL 或业务开发。
- Phase 0.1 的现存文件和提交可核实；没有单独追溯审验文档。本记录不声称重新证明其历史命令或执行环境。

## 文件变更

新增 `docs/04-database-design.md`（五表、约束、索引和 ER）、`docs/05-order-constraints.md`（状态及一人一单方案）、`docs/06-transaction-boundary.md`（事务、锁和失败处理）、本审验文档。修改 `README.md`（进度及文档链接）和 `docs/01-business-model.md`（明确状态、取消与金额，链接新设计）。检查文件清单及已有文件 diff，未发现超范围变更。

## 需求检查矩阵

| 需求 | 位置 | 检查方法 | 结果 | 证据 |
| --- | --- | --- | --- | --- |
| 五表字段、类型、索引、ER 与约束 | 04 全文 | 人工对照字段表和 ER | PASS | 五表均有字段表；DECIMAL、整数库存、外键和 CHECK 已列出 |
| 活动与票种关联完整 | 04 关系、05 末段 | 人工检查组合键 | PASS | `(activity_id,ticket_type_id)` 引用票种 `(activity_id,id)` |
| 一人一单和取消历史 | 05 全文 | 比较 A/B/C 和并发语义 | PASS | B 的生成列唯一索引；取消映射 NULL |
| 状态含义 | 05 当前状态 | 核对业务模型 | PASS | CONFIRMED 有效且非支付；CANCELLED 无效 |
| 同步事务及并发风险 | 06 全文 | 检查流程、伪代码与失败路径 | PASS | 条件更新、回滚、共享锁协议和未知提交结果已列出 |
| README 真实简洁 | README 当前进度 | 阅读 diff | PASS | 说明仅设计及未在 MySQL 验证；规划栈仍标 Planned |
| 实际 MySQL 行为 | 04–06 | 未连接数据库 | NOT RUN | 本阶段禁止执行 DDL、启动 MySQL 和集成测试 |
| Spring 事务实现 | 06 | 无业务代码 | NOT RUN | 属于后续实现阶段 |

## 设计一致性审验

ER 图与五张字段表一致；订单到活动和票种的关系由组合外键保障。库存有整数、非负、上限和唯一外键约束，票种至少一条库存仍依赖事务性创建。有效订单仅 CONFIRMED，生成列唯一索引对应此定义；取消与库存返还共同事务。购票共享锁协议保护活动和票种状态及价格，库存更新和订单插入共同提交或回滚。预查询不能保障唯一性，死锁和提交结果未知仍需实现处理。上述是设计审查，并非数据库运行证明。

## 实际执行检查

| 命令 | 退出状态 | 结果摘要与证据 |
| --- | --- | --- |
| `git status --short --branch` | 0 | 检查起点为干净 `main`；变更后为两项修改和新设计文档。 |
| `git log -5 --oneline`、`git branch -avv`、`git rev-parse --verify HEAD` | 0 | `main` 指向 `5ef4f53 docs: initialize PulsePass business design`。 |
| `git diff -- README.md docs/01-business-model.md` | 0 | 仅进度、链接和业务规则的必要更新。 |
| `git diff --stat` | 0 | 审验文档创建前：2 files changed, 6 insertions(+), 5 deletions(-)；未跟踪文件不计入。 |
| `git diff --check` | 0（修正后） | 初次发现两处文件末尾多余空行，修正后无输出。该命令不检查未跟踪文件。 |
| `git ls-files --others --exclude-standard` | 0 | 审验文档创建前列出三份新增设计文档。 |
| `rg` 常见私钥头、password 和 api key 赋值模式扫描 README 与 docs | 1 | 无匹配；模式扫描不等于完整凭证审计。 |

## NOT RUN 与限制

未运行 MySQL DDL、数据库集成测试、并发测试、应用测试、Docker 或性能测试：本阶段仅设计，且不存在业务应用。生成列、CHECK、外键、锁行为和异常处理均待 MySQL 8.0.16+ 实测；Mermaid 图仅人工对照，未进行渲染验证。

## 风险和遗留问题

| 风险 | 影响 | 严重程度 | 建议阶段 |
| --- | --- | --- | --- |
| 数据库约束和锁协议尚未实测 | 超卖、一人一单和活动变更一致性 | 高 | Phase 1 实现及并发集成测试 |
| 可信身份来源未确定 | 用户冒用身份 | 高 | Phase 1 接口实现前 |
| 取消权限、截止时间和调整库存规则未定 | 取消和库存管理 | 中 | 相应功能实现前 |
| 死锁、未知提交结果与幂等处理尚无实现 | 失败恢复及重复请求 | 高 | Phase 1 实现及故障测试 |
| 金额范围、时区及字符排序约定需落地 | 数据精度、售票边界和票种重名 | 中 | DDL 与应用配置设计时 |

## Git 审查与结论

起点工作区干净；审验期间的状态和 diff 摘要见上。新文件在未暂存时不会出现在 `git diff --stat` 或 `git diff --check`，必须结合未跟踪文件列表及内容检查。敏感信息模式扫描未发现匹配，不能证明不存在所有敏感信息；未发现预期外修改。无 commit、push 或 tag。

**PASS WITH LIMITATIONS**：设计文档覆盖本阶段要求，人工一致性审查通过；所有数据库和并发行为仍为未经执行验证的设计，见 NOT RUN 和风险表。

复核快照：最终 `git status --short --branch` 显示 `main`，修改 README 和 01，未跟踪 04、05、06 与 `docs/reviews/`；`git ls-files --others --exclude-standard` 确认 reviews 中仅本审验文件。最终 `git diff --stat` 仍为 2 个已跟踪文件、6 行新增及 5 行删除；`git diff --check` 退出 0。另用 Python 检查上述全部六个本轮文件的行尾空白和末尾换行，退出 0，输出 `Whitespace check: PASS`；再次执行相同敏感信息模式扫描退出 1（无匹配）。这些检查在记录本段之前执行，未暂存文件仍不计入 Git diff。
