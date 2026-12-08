#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 物理基础备份（阶段 8 补强，D-164；配合 WAL 归档实现 PITR）
#
#   pg_basebackup（plain 目录格式 + -X stream 把所需 WAL 一并放入备份的 pg_wal/）
#   再整目录打成单个 tar.gz。与 archive_mode=on 归档的 WAL 配合，可恢复到
#   「基础备份 + 之后任意已归档 WAL」的时刻，把 RPO 从「距上次全备」(≈24h)
#   压到「距最近一次归档 WAL」(分钟级)。
#
#   注意：pg_dump（backup.sh 逻辑备份）用于按表/整库逻辑恢复；
#   PITR 必须用「物理基础备份 + WAL 归档」，两者互补。WAL 归档单独不能恢复。
#
#   ⚠ pg_basebackup 不允许把 WAL 以 tar 模式写到 stdout
#     ("cannot stream write-ahead logs in tar mode to stdout")，
#     故这里在容器内先落目录再 `tar -czf -` 流式输出。
#
# 建议 cron（每日 03:10，错开逻辑备份 03:00）：
#   10 3 * * * BACKUP_ROOT=/var/backups/diewei /opt/diewei/database/scripts/deploy/basebackup.sh >> /var/log/diewei/basebackup.log 2>&1
#
# 环境变量：ENV_FILE / BACKUP_ROOT / DB_CONTAINER / BASE_RETAIN_DAYS
# 任一步失败非零退出。
# ---------------------------------------------------------------------------
set -euo pipefail
cd "$(dirname "$0")/../../.." || exit 1
ENV_FILE=${ENV_FILE:-docker/.env}
BACKUP_ROOT=${BACKUP_ROOT:-/var/backups/diewei}
DB_CONTAINER=${DB_CONTAINER:-diewei-prod-postgres}
BASE_RETAIN_DAYS=${BASE_RETAIN_DAYS:-7}

[ -f "$ENV_FILE" ] || { echo "FATAL: 缺 $ENV_FILE"; exit 1; }
DB_USER=$(grep -E '^DB_USER=' "$ENV_FILE" | cut -d= -f2-)

TS=$(date +%Y-%m-%d_%H%M%S)
OUT="$BACKUP_ROOT/base/base-$TS.tar.gz"
mkdir -p "$BACKUP_ROOT/base"

echo "[$(date -Is)] 物理基础备份开始 -> $OUT"
# 容器内先生成 plain 目录备份（含 pg_wal/），再整目录 tar.gz 流式输出到宿主
docker exec "$DB_CONTAINER" sh -c \
  "rm -rf /tmp/pgbase && pg_basebackup -U '$DB_USER' -D /tmp/pgbase -X stream -c fast >/dev/null && tar -C /tmp/pgbase -czf - . ; rc=\$?; rm -rf /tmp/pgbase; exit \$rc" \
  > "$OUT"
SZ=$(stat -c '%s' "$OUT" 2>/dev/null || echo 0)
[ "$SZ" -gt 10240 ] || { echo "FATAL: base backup 过小 ($SZ bytes)"; rm -f "$OUT"; exit 1; }
echo "  base-$TS.tar.gz ($SZ bytes)"

echo "[$(date -Is)] 清理过期基础备份（>${BASE_RETAIN_DAYS}天）"
find "$BACKUP_ROOT/base" -name 'base-*.tar.gz' -mtime "+$BASE_RETAIN_DAYS" -delete -print 2>/dev/null || true

echo "[$(date -Is)] 物理基础备份完成"
