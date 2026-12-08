#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 生产恢复（阶段 8 交付物）
#
# 用法：
#   bash restore.sh [dump 文件路径]
#   不给参数则取 $BACKUP_ROOT/db 下最新的 db-*.dump。
#
# 步骤：停 api/worker → DROP+CREATE 库 → pg_restore → 恢复对象 → 起服 → 健康检查。
# 危险操作：会清空当前库，务必先确认已停写、且 dump 可用。
# ---------------------------------------------------------------------------
set -euo pipefail
cd "$(dirname "$0")/../../.." || exit 1
ENV_FILE=${ENV_FILE:-docker/.env}
BACKUP_ROOT=${BACKUP_ROOT:-/var/backups/diewei}
DB_CONTAINER=${DB_CONTAINER:-diewei-prod-postgres}
S3_CONTAINER=${S3_CONTAINER:-diewei-prod-minio}
COMPOSE_FILE=${COMPOSE_FILE:-docker/docker-compose.prod.yml}

[ -f "$ENV_FILE" ] || { echo "FATAL: 缺 $ENV_FILE"; exit 1; }
DB_NAME=$(grep -E '^DB_NAME=' "$ENV_FILE" | cut -d= -f2-)
DB_USER=$(grep -E '^DB_USER=' "$ENV_FILE" | cut -d= -f2-)
S3_ACCESS_KEY=$(grep -E '^S3_ACCESS_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_SECRET_KEY=$(grep -E '^S3_SECRET_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_BUCKET=$(grep -E '^S3_BUCKET=' "$ENV_FILE" | cut -d= -f2-)
[ -n "${S3_BUCKET:-}" ] || S3_BUCKET=diewei

DUMP=${1:-}
if [ -z "$DUMP" ]; then
  DUMP=$(ls -t "$BACKUP_ROOT"/db/db-*.dump 2>/dev/null | head -1)
fi
[ -n "$DUMP" ] && [ -f "$DUMP" ] || { echo "FATAL: 找不到 dump 文件（给参数或检查 $BACKUP_ROOT/db）"; exit 1; }
echo "将用 [$DUMP] 恢复库 [$DB_NAME]；10 秒后开始，Ctrl-C 取消"
sleep 10

echo "1/6 停 api/worker"
docker compose -f "$COMPOSE_FILE" stop api worker || true

echo "2/6 重建库"
docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d postgres -c "DROP DATABASE IF EXISTS $DB_NAME;" 
docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d postgres -c "CREATE DATABASE $DB_NAME;"

echo "3/6 pg_restore"
docker exec -i "$DB_CONTAINER" pg_restore -U "$DB_USER" -d "$DB_NAME" --no-owner --no-privileges < "$DUMP"

# 对应对象目录（与 dump 同名 TS），存在才恢复
OBJ_DIR="$BACKUP_ROOT/objects/$(basename "$DUMP" .dump | sed 's/^db-//')"
if [ -d "$OBJ_DIR" ]; then
  echo "4/6 恢复对象 ($OBJ_DIR)"
  docker cp "$OBJ_DIR/." "$S3_CONTAINER:/tmp/obj_restore/" 2>/dev/null || { docker exec "$S3_CONTAINER" mkdir -p /tmp/obj_restore; docker cp "$OBJ_DIR/." "$S3_CONTAINER:/tmp/obj_restore/"; }
  docker exec "$S3_CONTAINER" sh -c "mc alias set dl http://127.0.0.1:9000 '$S3_ACCESS_KEY' '$S3_SECRET_KEY' >/dev/null 2>&1; mc mb --ignore-existing dl/$S3_BUCKET >/dev/null 2>&1; mc mirror --overwrite /tmp/obj_restore dl/$S3_BUCKET >/dev/null 2>&1"
else
  echo "4/6 未找到对象目录 $OBJ_DIR，跳过对象恢复"
fi

echo "5/6 起服"
docker compose -f "$COMPOSE_FILE" up -d api worker

echo "6/6 健康检查"
for i in $(seq 1 60); do
  if curl -fsSk https://127.0.0.1/actuator/health 2>/dev/null | grep -q '"status":"UP"'; then
    echo "RESTORE_OK health=UP"; exit 0
  fi
  sleep 3
done
echo "FATAL: 恢复后健康检查未通过"; exit 1
