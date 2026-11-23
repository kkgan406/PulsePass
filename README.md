# PulsePass

面向大型活动抢票的高并发交易与智能运营实践项目。

- **高并发**：先建立正确的交易链路，再根据实际瓶颈优化。
- **一致性**：以 MySQL 事务和数据库约束保护核心业务规则。
- **Agent**：规划用于辅助运营分析和建议，不参与库存扣减决策。

## 当前进度

Phase 0.2：已完成数据库逻辑设计、订单约束和同步事务边界文档。当前仅有设计文档，尚无业务代码，数据库设计尚未在 MySQL 验证。

- [业务模型](docs/01-business-model.md)
- [购票流程](docs/02-purchase-flow.md)
- [系统边界](docs/03-system-boundary.md)
- [初始架构 ADR](docs/adr/0001-initial-architecture.md)
- [数据库设计](docs/04-database-design.md) · [订单约束](docs/05-order-constraints.md) · [事务边界](docs/06-transaction-boundary.md)

## 规划技术栈（Planned）

Java 21、Spring Boot 3、MyBatis-Plus、MySQL 8；后续按需引入 Redis、RocketMQ、Docker Compose、k6、Prometheus、Grafana，以及 Python、FastAPI、LangGraph。上述选型均为规划，并不表示已经安装或实现。

## 系统架构（Planned）

待核心交易系统实现后补充架构图。

## 启动方法（Planned）

待应用实现后补充。

## 性能测试（Planned）

待交易链路正确实现后，补充测试环境、方法和实测结果。

## 分支约定

`main` 保存稳定的阶段成果；`feat/*` 用于功能开发，`docs/*` 用于较大的文档变更，`fix/*` 用于错误修复。
