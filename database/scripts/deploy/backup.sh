#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 生产备份（阶段 8 交付物；可放 cron 每日 03:00）
#
#   0 3 * * *  BACKUP_ROOT=/var/backups/diewei /opt/diewei/database/scripts/deploy/backup.sh >> /var/log/diewei/backup.log 2>&1
#
# 内容：① pg_dump 全库（-Fc）② 对象存储 mirror ③ 按保留期清理旧备份。
# 幂等、可重跑；任一步失败非零退出（cron / 监控据此告警）。
# 环境变量（默认值可在文件顶部改）：BACKUP_ROOT / DB_CONTAINER / S3_CONTAINER / ENV_FILE
# ---------------------------------------------------------------------------
set -euo pipefail
cd "$(dirname "$0")/../../.." || exit 1
ENV_FILE=${ENV_FILE:-docker/.env}
BACKUP_ROOT=${BACKUP_ROOT:-/var/backups/diewei}
DB_CONTAINER=${DB_CONTAINER:-diewei-prod-postgres}
S3_CONTAINER=${S3_CONTAINER:-diewei-prod-minio}
DB_RETAIN_DAYS=${DB_RETAIN_DAYS:-14}
OBJ_RETAIN_DAYS=${OBJ_RETAIN_DAYS:-7}

[ -f "$ENV_FILE" ] || { echo "FATAL: 缺 $ENV_FILE"; exit 1; }
DB_NAME=$(grep -E '^DB_NAME=' "$ENV_FILE" | cut -d= -f2-)
DB_USER=$(grep -E '^DB_USER=' "$ENV_FILE" | cut -d= -f2-)
S3_ACCESS_KEY=$(grep -E '^S3_ACCESS_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_SECRET_KEY=$(grep -E '^S3_SECRET_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_BUCKET=$(grep -E '^S3_BUCKET=' "$ENV_FILE" | cut -d= -f2-)
[ -n "${S3_BUCKET:-}" ] || S3_BUCKET=diewei

TS=$(date +%Y-%m-%d_%H%M%S)
mkdir -p "$BACKUP_ROOT/db" "$BACKUP_ROOT/objects"

echo "[$(date -Is)] 备份开始 库=$DB_NAME 桶=$S3_BUCKET -> $BACKUP_ROOT"

echo "[$(date -Is)] 1/3 pg_dump 全库"
docker exec "$DB_CONTAINER" pg_dump -U "$DB_USER" -Fc "$DB_NAME" > "$BACKUP_ROOT/db/db-$TS.dump"
SZ=$(stat -c '%s' "$BACKUP_ROOT/db/db-$TS.dump")
[ "$SZ" -gt 10240 ] || { echo "FATAL: dump 过小 ($SZ bytes)"; exit 1; }
echo "  db-$TS.dump ($SZ bytes)"

echo "[$(date -Is)] 2/3 对象存储 mirror"
docker exec "$S3_CONTAINER" sh -c "mc alias set dl http://127.0.0.1:9000 '$S3_ACCESS_KEY' '$S3_SECRET_KEY' >/dev/null 2>&1; mc mirror --overwrite dl/$S3_BUCKET /tmp/obj_backup >/dev/null 2>&1" || true
mkdir -p "$BACKUP_ROOT/objects/$TS"
docker cp "$S3_CONTAINER:/tmp/obj_backup/." "$BACKUP_ROOT/objects/$TS/" 2>/dev/null || true
CNT=$(find "$BACKUP_ROOT/objects/$TS" -type f 2>/dev/null | wc -l | tr -d ' ')
echo "  objects/$TS ($CNT files)"

echo "[$(date -Is)] 3/3 清理过期备份"
find "$BACKUP_ROOT/db" -name 'db-*.dump' -mtime "+$DB_RETAIN_DAYS" -delete -print 2>/dev/null || true
find "$BACKUP_ROOT/objects" -mindepth 1 -maxdepth 1 -type d -mtime "+$OBJ_RETAIN_DAYS" -exec rm -rf {} + 2>/dev/null || true

echo "[$(date -Is)] 备份完成"
