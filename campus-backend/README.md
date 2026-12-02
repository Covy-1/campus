# Campus 后端

| 模块 | 职责 |
| --- | --- |
| `campus-bootstrap` | HTTP API 进程入口和 Spring 配置 |
| `campus-presentation` | REST 控制器、身份拦截和 WebSocket 接入 |
| `campus-application` | 发布、抢单、履约、结算及补偿用例 |
| `campus-domain` | 状态、领域规则、持久化及消息端口 |
| `campus-infrastructure` | MySQL、Redis、RabbitMQ 和身份认证适配器 |
| `campus-worker` | 延迟消息消费、Outbox 投递和定时扫描 |
| `campus-gateway` | 独立网关进程源码 |
| `campus-shared` | ID 生成和共享基础类型 |
| `campus-bench` | 独立测试环境使用的压测客户端 |

业务链路和代码入口见 [架构说明](../docs/architecture.md)。构建和测试命令见 [开发说明](../docs/development.md)。
