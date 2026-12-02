# 开发与验证

## 构建和单元测试

后端需要 JDK 21 与 Maven 3.9.9。前端使用 Node.js 22 与 npm。

```sh
mvn -B -ntp -f campus-backend/pom.xml '-Dtest=*Test,*Tests' -Dsurefire.failIfNoSpecifiedTests=false clean test
npm --prefix campus-frontend ci --no-audit --no-fund
npm --prefix campus-frontend test
npm --prefix campus-frontend run build
```

## 中间件集成测试

在有 Bash、Python 3 与 Docker Compose 的终端运行下列命令。用当前 Shell 设置独立测试用的 `SPRING_DATASOURCE_PASSWORD`。

```bash
export COMPOSE_PROJECT_NAME=campus-ci-local
export COMPOSE_FILE=compose.yaml:campus-backend/docker/compose.test.yaml
docker compose up -d --wait mysql redis rabbitmq
export MYSQL_CONTAINER="$(docker compose ps -q mysql)"
bash campus-backend/scripts/verify-critical-it.sh
export CAMPUS_RABBITMQ_TEST_PASSWORD="${CAMPUS_RABBITMQ_PASSWORD:-$SPRING_DATASOURCE_PASSWORD}"
mvn -B -ntp -f campus-backend/pom.xml -pl campus-worker -am \
  -Dtest=RabbitMqDelayIT -Dsurefire.failIfNoSpecifiedTests=false \
  -Drabbitmq.integration=true -Dit.rabbitmq.port=5673 -Dit.rabbitmq.username=campus test
docker compose down
```

关键集成套件在独立测试库执行。Surefire 报告缺失、跳过或失败会使验收失败。API 与 Worker 连接同一环境时使用同一 RabbitMQ 虚拟主机与队列前缀，并使用不同的 Worker ID。

## 订单流程和容器重启

按 [项目首页](../README.md) 启动 Compose。将端到端测试状态文件写到临时目录，两次运行使用同一路径。

```sh
python tests/e2e/verify-order-flow.py --state-file /tmp/campus-flow.json
docker compose down
docker compose up -d --wait
python tests/e2e/verify-order-flow.py --state-file /tmp/campus-flow.json --check-after-restart
```

脚本检查发布、抢单、确认、取件、送达、结算及钱包余额，重启后核对业务终态。Windows 可以换用本机临时目录中的路径。
