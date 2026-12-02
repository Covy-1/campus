# Campus 校园跑腿

Campus 是一个校园任务协作系统。发单人发布带悬赏的任务，跑腿同学抢单、确认、取件和送达，发单人确认结算。系统处理确认超时、取消退款与争议仲裁，并提供钱包流水、信用记录和站内通知。

![校园跑腿功能总览](docs/images/campus-app-overview.png)

## 核心设计

| 场景 | 实现 |
| --- | --- |
| 发布重试与资金一致性 | 用请求 ID 和内容指纹识别重复发布。订单创建、悬赏托管与钱包流水在同一个 MySQL 事务中提交。 |
| 并发抢单与超时流转 | Redis 处理限流和占位，MySQL 用条件更新和唯一约束确定结果。请求记录保留可恢复的处理结果，任务轮次用于拒绝迟到的请求与消息。 |
| 异步消息与恢复 | 业务事务内写入待发消息，Worker 领取后投递 RabbitMQ。消息确认、重试、租约回收与消费去重配合，确认超时和自动结算另有数据库扫描兜底。 |

## 源码入口

- [后端](campus-backend/README.md) 使用 Java 21 和 Spring Boot，包含 HTTP API、业务用例、领域模型、中间件适配器及后台 Worker。
- [前端](campus-frontend/README.md) 使用 React 和 TypeScript，包含任务广场、发布与履约、钱包、信用和消息页面。
- [架构说明](docs/architecture.md) 给出业务流程、事务边界和对应源码入口。

## 可选的本地复现

根目录的 [Compose](compose.yaml) 启动前端、API、Worker 和独立的 MySQL、Redis、RabbitMQ 容器。Flyway 初始化数据库，示例数据由独立脚本写入。复制 [.env.example](.env.example) 为 `.env`，填好开发密码后执行以下命令。

```sh
docker compose up -d --build --wait
```

浏览器打开 [127.0.0.1:5173](http://127.0.0.1:5173)，可以选择示例角色走完订单流程。容器使用自己的数据卷。当前钱包模拟托管、结算和退款，支付渠道尚未接入。测试和开发命令见 [开发说明](docs/development.md)。
