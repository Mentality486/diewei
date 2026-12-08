#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 生产监控巡检（阶段 8 补强，D-164）
#
# 一次性巡检关键健康信号，异常时非零退出（供 cron / 外部告警捕获）：
#   容器健康 / API health / 磁盘水位 / async_job 死信与失败 / WAL 归档状态 / 备份新鲜度
#
# 建议 cron（每 5 分钟）：
#   */5 * * * * /opt/diewei/database/scripts/deploy/monitor.sh >> /var/log/diewei/monitor.log 2>&1
#
# 环境变量（默认值见下）：ENV_FILE / BACKUP_ROOT / DISK_MAX_PCT / BACKUP_MAX_AGE_H
# 退出码：0 全部通过（可含 WARN）；1 存在 FAIL。
# ---------------------------------------------------------------------------
set -uo pipefail
cd "$(dirname "$0")/../../.." || exit 1

ENV_FILE=${ENV_FILE:-docker/.env}
BACKUP_ROOT=${BACKUP_ROOT:-/var/backups/diewei}
DISK_MAX_PCT=${DISK_MAX_PCT:-90}
BACKUP_MAX_AGE_H=${BACKUP_MAX_AGE_H:-26}

pass=0; fail=0; warn=0
ok()   { echo "PASS  $1  ($2)"; pass=$((pass+1)); }
bad()  { echo "FAIL  $1  (期望 $2 实际 $3)"; fail=$((fail+1)); }
wn()   { echo "WARN  $1  ($2)"; warn=$((warn+1)); }

DB_USER=""; DB_NAME=""
if [ -f "$ENV_FILE" ]; then
  DB_USER=$(grep -E '^DB_USER=' "$ENV_FILE" | cut -d= -f2-)
  DB_NAME=$(grep -E '^DB_NAME=' "$ENV_FILE" | cut -d= -f2-)
fi
psql_q() { docker exec diewei-prod-postgres psql -U "${DB_USER:-diewei}" -d "${DB_NAME:-diewei}" -t -A -c "$1" 2>/dev/null; }

echo "===== DIEWEI 生产监控巡检 $(date -Is) ====="

echo "-- 容器健康 --"
for c in diewei-prod-postgres diewei-prod-redis diewei-prod-minio diewei-prod-api diewei-prod-worker diewei-prod-nginx; do
  if [ "$c" = diewei-prod-nginx ]; then
    st=$([ "$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null)" = true ] && echo running || echo down)
    [ "$st" = running ] && ok "容器 $c" "$st" || bad "容器 $c" running "$st"
  else
    st=$(docker inspect -f '{{.State.Health.Status}}' "$c" 2>/dev/null || echo missing)
    [ "$st" = healthy ] && ok "容器 $c" "$st" || bad "容器 $c" healthy "$st"
  fi
done

echo "-- API 健康 --"
H=$(docker exec diewei-prod-api curl -fsS http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -o '"status":"UP"' | head -1)
[ "$H" = '"status":"UP"' ] && ok "api /actuator/health" UP || bad "api /actuator/health" UP "${H:-down}"

echo "-- 磁盘水位 --"
PCT=$(df -P / | awk 'NR==2{gsub("%","",$5); print $5}')
if [ -n "${PCT:-}" ] && [ "$PCT" -lt "$DISK_MAX_PCT" ]; then ok "根分区磁盘使用" "${PCT}% < ${DISK_MAX_PCT}%"; else bad "根分区磁盘使用" "<${DISK_MAX_PCT}%" "${PCT:-?}%"; fi

echo "-- 异步任务 --"
DL=$(psql_q "SELECT count(*) FROM async_job WHERE status='DEAD_LETTER' AND deleted_at IS NULL;")
FA=$(psql_q "SELECT count(*) FROM async_job WHERE status='FAILED' AND deleted_at IS NULL;")
DL=${DL:-?}; FA=${FA:-?}
if [ "$DL" = "0" ]; then ok "async_job 死信" 0; elif [ "$DL" = "?" ]; then wn "async_job 死信" "查询失败"; else bad "async_job 死信" 0 "$DL"; fi
if [ "$FA" = "0" ]; then ok "async_job 失败(FAILED)" 0; elif [ "$FA" = "?" ]; then wn "async_job 失败" "查询失败"; else wn "async_job 失败(FAILED)" "$FA 条（可能待重试/需排查）"; fi

echo "-- WAL 归档 --"
AMODE=$(psql_q "SHOW archive_mode;")
ACHR=$(psql_q "SELECT archived_count||'/'||failed_count FROM pg_stat_archiver;")
if [ "$AMODE" = "on" ]; then
  ok "archive_mode" on
  AF=$(echo "${ACHR:-?/?}" | cut -d/ -f2)
  if [ "$AF" = "0" ]; then ok "pg_stat_archiver 失败数" "0 (archived=${ACHR%%/*})"; elif [ "$AF" = "?" ]; then wn "pg_stat_archiver" "查询失败"; else bad "pg_stat_archiver 失败数" 0 "$AF"; fi
else
  bad "archive_mode" on "${AMODE:-unknown}"
fi

echo "-- 备份新鲜度 --"
if [ -d "$BACKUP_ROOT/db" ]; then
  NEWEST=$(find "$BACKUP_ROOT/db" -name 'db-*.dump' -printf '%T@\n' 2>/dev/null | sort -n | tail -1)
  if [ -n "${NEWEST:-}" ]; then
    AGE_H=$(( ( $(date +%s) - ${NEWEST%.*} ) / 3600 ))
    if [ "$AGE_H" -le "$BACKUP_MAX_AGE_H" ]; then ok "最近数据库备份" "${AGE_H}h 前 (≤${BACKUP_MAX_AGE_H}h)"; else bad "最近数据库备份" "≤${BACKUP_MAX_AGE_H}h" "${AGE_H}h 前"; fi
  else wn "最近数据库备份" "目录存在但无 dump"; fi
else wn "备份目录" "$BACKUP_ROOT/db 不存在（未配置 cron？）"; fi

echo "=================================="
echo "PASS=$pass FAIL=$fail WARN=$warn"
if [ "$fail" -eq 0 ]; then echo "MONITOR_OK"; exit 0; else echo "MONITOR_FAILED"; exit 1; fi
