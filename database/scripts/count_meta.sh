#!/usr/bin/env bash
# 导出元数据并打印计数（口径见 dump_meta.sql）
set -euo pipefail
C=diewei-pg-verify
DB=diewei_ddl_test
REPO=/home/wangchong/projects/diewei
OUT=${1:-/tmp/meta.txt}

docker cp "$REPO/database/scripts/dump_meta.sql" "$C:/tmp/dm.sql" >/dev/null
docker exec "$C" psql -U diewei -d "$DB" -q -t -A -f /tmp/dm.sql > "$OUT" 2>&1

for p in T C K I; do
    n=$(grep -c "^${p}~" "$OUT" || true)
    printf '%s=%s  ' "$p" "$n"
done
echo
