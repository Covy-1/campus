#!/usr/bin/env bash
# 按轮次清理测试/压测数据。
#
# 仅处理 bench_run_item 登记的任务。
# 依据是 bench_run_item 里登记的 run_id -> errand_id 关联。
#
# 用法：
#   ./cleanup.sh                          # 默认保留最近 10 轮
#   ./cleanup.sh --keep-last=3            # 只保留最近 3 轮
#   ./cleanup.sh --run=<run_id>    # 只清指定轮次
#   ./cleanup.sh --before=<YYYY-MM-DD>      # 清掉该日期之前开始的轮次
#   ./cleanup.sh --scope=it               # 只清集成测试轮次（kind=IT）
#   ./cleanup.sh --all --force            # 清掉全部轮次数据（保留 seed 账户）
set +x
set -euo pipefail

KEEP_LAST=10
RUN_ID=""
BEFORE=""
SCOPE="all"
CLEAN_ALL=false
FORCE=false

for arg in "$@"; do
  case "$arg" in
    --keep-last=*) KEEP_LAST="${arg#*=}" ;;
    --run=*)       RUN_ID="${arg#*=}" ;;
    --before=*)    BEFORE="${arg#*=}" ;;
    --scope=*)     SCOPE="${arg#*=}" ;;
    --all)         CLEAN_ALL=true ;;
    --force)       FORCE=true ;;
    -h|--help)     sed -n '2,/^set +x/{ /^set +x/!p; }' "$0"; exit 0 ;;
    *) echo "未知参数: $arg（用 --help 查看用法）" >&2; exit 1 ;;
  esac
done

: "${SPRING_DATASOURCE_PASSWORD:?必须先设置非空环境变量 SPRING_DATASOURCE_PASSWORD}"
if [[ -z "${SPRING_DATASOURCE_PASSWORD//[[:space:]]/}" ]]; then
  printf '%s\n' 'SPRING_DATASOURCE_PASSWORD 不能只包含空白字符' >&2
  exit 1
fi
export MYSQL_PWD="$SPRING_DATASOURCE_PASSWORD"

: "${MYSQL_CONTAINER:?Set MYSQL_CONTAINER to the benchmark MySQL container}"
: "${REDIS_CONTAINER:?Set REDIS_CONTAINER to the benchmark Redis container}"
DB="${DB:-campus}"
PROJECTION_KEY_PREFIX="${CAMPUS_GRAB_PROJECTION_KEY_PREFIX:-campus:grab:v2}"
# 只传环境变量名；口令不进入命令行参数或 shell 调试输出。
TASK_MYSQL_COMMAND=(docker exec -i -e MYSQL_PWD "$MYSQL_CONTAINER" mysql -uroot -D "$DB" -N -B)

# 组装待清理轮次的筛选条件
KIND_FILTER=""
case "$SCOPE" in
  it)    KIND_FILTER="AND kind = 'IT'" ;;
  bench) KIND_FILTER="AND kind = 'BENCH'" ;;
  all)   KIND_FILTER="" ;;
  *) echo "--scope 只支持 it|bench|all" >&2; exit 1 ;;
esac

if [ -n "$RUN_ID" ]; then
  TARGET_SQL="SELECT run_id FROM bench_run WHERE run_id = '$RUN_ID'"
elif [ -n "$BEFORE" ]; then
  TARGET_SQL="SELECT run_id FROM bench_run WHERE started_at < '$BEFORE 00:00:00' $KIND_FILTER"
elif [ "$CLEAN_ALL" = true ]; then
  if [ "$FORCE" != true ]; then
    echo "--all 会清掉全部轮次数据，请加 --force 确认" >&2; exit 1
  fi
  TARGET_SQL="SELECT run_id FROM bench_run WHERE 1=1 $KIND_FILTER"
else
  # 默认策略：保留最近 KEEP_LAST 轮，其余清理
  TARGET_SQL="SELECT run_id FROM bench_run WHERE 1=1 $KIND_FILTER
                AND run_id NOT IN (
                  SELECT run_id FROM (
                    SELECT run_id FROM bench_run WHERE 1=1 $KIND_FILTER
                     ORDER BY started_at DESC LIMIT $KEEP_LAST
                  ) keep
                )"
fi

TARGETS=$("${TASK_MYSQL_COMMAND[@]}" -e "$TARGET_SQL" | tr '\n' ' ' | xargs || true)
if [ -z "$TARGETS" ]; then
  echo "没有需要清理的轮次（scope=$SCOPE keep-last=$KEEP_LAST）"
  exit 0
fi

RUN_LIST=$(echo "$TARGETS" | tr ' ' '\n' | sed "s/^/'/;s/$/'/" | paste -sd, -)
echo "待清理轮次: $TARGETS"

# 先取出这些轮次关联的任务 id，用于 Redis 侧精确删 key
ERRAND_IDS=$("${TASK_MYSQL_COMMAND[@]}" -e "SELECT entity_id FROM bench_run_item
                         WHERE entity_type='ERRAND' AND run_id IN ($RUN_LIST)" | tr '\n' ' ' | xargs || true)
ERRAND_COUNT=$(echo "$ERRAND_IDS" | wc -w | xargs)
echo "关联任务数: $ERRAND_COUNT"

# Redis：按任务 id 精确删除名额、候选及其令牌元数据、投影，不影响其他轮次。
if [ "$ERRAND_COUNT" -gt 0 ]; then
  # 批量删除：每个 id 一次 docker exec 的话，1 万条要跑 5 分钟（实测超时过）。
  # 把所有 key 拼成一条 DEL 命令通过 stdin 喂给 redis-cli，一次往返搞定。
  echo "$ERRAND_IDS" | tr ' ' '\n' | awk -v prefix="$PROJECTION_KEY_PREFIX" 'NF{printf "DEL errand:slot:{%s} errand:grabbed:{%s} errand:candidates:{%s} errand:candidate-meta:{%s} %s:{%s}:state\n", $1, $1, $1, $1, prefix, $1}' \
    | docker exec -i "$REDIS_CONTAINER" redis-cli --pipe > /dev/null 2>&1 || true
  echo "Redis key 已按任务 id 批量删除（$ERRAND_COUNT 个任务）"
fi

# MySQL：按关联任务删除业务数据。删除顺序遵循外键依赖方向（本项目无外键，仍按逻辑顺序）
"${TASK_MYSQL_COMMAND[@]}" <<SQL
CREATE TEMPORARY TABLE tmp_ids (id BIGINT PRIMARY KEY);
INSERT IGNORE INTO tmp_ids
  SELECT entity_id FROM bench_run_item WHERE entity_type='ERRAND' AND run_id IN ($RUN_LIST);

-- 仅清当前轮次的投影任务，grab_request 保留唯一身份与历史终态。
DELETE r FROM grab_repair_task r  JOIN tmp_ids t ON t.id = r.errand_id;
DELETE g FROM grab_record g       JOIN tmp_ids t ON t.id = g.errand_id;
DELETE s FROM errand_status_log s JOIN tmp_ids t ON t.id = s.errand_id;
DELETE l FROM wallet_ledger l     JOIN tmp_ids t ON t.id = l.ref_id;
DELETE e FROM escrow_order e      JOIN tmp_ids t ON t.id = e.errand_id;
DELETE m FROM local_message m     JOIN tmp_ids t ON m.msg_key LIKE CONCAT('%:', t.id, ':%');
DELETE x FROM errand x            JOIN tmp_ids t ON t.id = x.id;

DELETE FROM bench_run_item WHERE run_id IN ($RUN_LIST);
DELETE FROM bench_run      WHERE run_id IN ($RUN_LIST);
SQL

# 冻结余额可能因清理任务而悬空，重置 seed 账户到基线状态
"${TASK_MYSQL_COMMAND[@]}" -e "UPDATE wallet_account SET available = 100000, frozen = 0 WHERE owner_id = 1001 AND owner_type='USER';
           UPDATE wallet_account SET available = 0, frozen = 0 WHERE owner_type IN ('ESCROW','COMMISSION');"

echo "清理完成。剩余轮次:"
"${TASK_MYSQL_COMMAND[@]}" -B -e "SELECT run_id, kind, scenario, status, started_at FROM bench_run ORDER BY started_at DESC LIMIT 15"
echo "剩余业务数据: errand=$("${TASK_MYSQL_COMMAND[@]}" -e 'SELECT COUNT(*) FROM errand') grab_record=$("${TASK_MYSQL_COMMAND[@]}" -e 'SELECT COUNT(*) FROM grab_record')"
echo "seed 账户数（不应被清理）: $("${TASK_MYSQL_COMMAND[@]}" -e 'SELECT COUNT(*) FROM wallet_account')"
echo "Redis 剩余 key 数: $(docker exec $REDIS_CONTAINER redis-cli DBSIZE)"
