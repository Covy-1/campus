# Campus 架构

```mermaid
flowchart LR
    Web["React 前端"] --> API["Spring Boot API"]
    API --> MySQL["MySQL 业务数据与 Outbox"]
    API --> Redis["Redis 限流、占位与缓存"]
    API --> MQ["RabbitMQ"]
    Worker["后台 Worker"] --> MySQL
    Worker <--> MQ
    MQ --> API
```

## 发布与资金

发布请求携带 `X-Request-Id`。服务端按发单人和请求 ID 识别重复请求，同时校验内容指纹。相同内容的重试返回原订单，同一请求 ID 对应不同内容时返回冲突。发布、结算和退款通过 MySQL 事务提交状态与账务。悬赏在发单时转入模拟托管账户，后续分配和退回都会写入资金流水。

代码入口为 [PublishErrandUseCase](../campus-backend/campus-application/src/main/java/com/campus/application/usecase/PublishErrandUseCase.java) 和 [SettleErrandUseCase](../campus-backend/campus-application/src/main/java/com/campus/application/usecase/SettleErrandUseCase.java)。

## 竞争与任务轮次

Redis 负责请求限流和抢单占位，数据库条件更新和唯一约束确认结果。请求记录保存终态，客户端在响应丢失后可查询。确认接单时在事务中检查在途名额，任务送达后释放名额。超时流转校验任务轮次与状态，防止迟到的确认或消息改写新轮次的结果。

代码入口为 [GrabErrandUseCase](../campus-backend/campus-application/src/main/java/com/campus/application/usecase/GrabErrandUseCase.java) 和 [TimeoutTransferUseCase](../campus-backend/campus-application/src/main/java/com/campus/application/usecase/TimeoutTransferUseCase.java)。

## 消息投递与补偿

Worker 从 MySQL 的 `local_message` 在短事务中认领待发记录，再发送给 RabbitMQ。Broker 确认后才更新已发送状态。失败按退避间隔重试，过期租约可重新认领。Broker 已收消息而 Worker 尚未标记时可能重复投递，消费端靠业务状态、任务轮次或通知唯一键保证重复处理的安全性。确认超时和自动结算由数据库定期扫描兜底。

代码入口为 [RabbitOutboxFundEventAdapter](../campus-backend/campus-infrastructure/src/main/java/com/campus/infrastructure/messaging/rabbit/RabbitOutboxFundEventAdapter.java) 和 [LocalMessageRetryJob](../campus-backend/campus-worker/src/main/java/com/campus/worker/LocalMessageRetryJob.java)。
