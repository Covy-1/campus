#!/usr/bin/env bash
# 使用独立测试数据库运行中间件集成测试。
set +x
set -euo pipefail
: "${SPRING_DATASOURCE_PASSWORD:?必须先设置非空环境变量 SPRING_DATASOURCE_PASSWORD}"
if [[ -z "${SPRING_DATASOURCE_PASSWORD//[[:space:]]/}" ]]; then
  printf '%s\n' 'SPRING_DATASOURCE_PASSWORD 不能只包含空白字符' >&2
  exit 1
fi
export MYSQL_PWD="$SPRING_DATASOURCE_PASSWORD"
# 仅本轮验收缺少 JWT 密钥时生成随机密钥；保留调用者已有配置，不写入文件或回显。
# 生产启动入口不会自动生成密钥，仍须由部署环境显式提供。
if [[ -z "${CAMPUS_JWT_SECRET:-}" ]]; then
  CAMPUS_JWT_SECRET="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
fi
export CAMPUS_JWT_SECRET
cd "$(dirname "$0")/.."
TASK_DB="campus_it_$(date +%Y%m%d_%H%M%S)_$$"
: "${MYSQL_CONTAINER:?Set MYSQL_CONTAINER to the isolated MySQL container}"
TASK_CONTAINER="$MYSQL_CONTAINER"
TASK_MVN="${MVN_BIN:-mvn}"
docker exec -e MYSQL_PWD "$TASK_CONTAINER" mysql -uroot -e "CREATE DATABASE \`$TASK_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
cat docker/migrations/B004__campus_schema.sql docker/seeds/system.sql docker/seeds/demo.sql | docker exec -i -e MYSQL_PWD "$TASK_CONTAINER" mysql -uroot --default-character-set=utf8mb4 "$TASK_DB"
mkdir -p verification/middleware
printf 'database=%s\n' "$TASK_DB" > verification/middleware/latest-run.txt
"$TASK_MVN" -DrequireMiddleware=true \
  "-Dspring.datasource.url=jdbc:mysql://127.0.0.1:3307/$TASK_DB?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai" \
  clean install "$@" 2>&1 | tee "verification/middleware/$TASK_DB.log"
printf '\n验收数据库保留：%s；逐项结果见各模块 target/surefire-reports。\n' "$TASK_DB"
