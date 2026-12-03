#!/usr/bin/env bash
# =============================================================================
# DIEWEI 迭未 · 数据库验证环境（一条命令从零重建）
# =============================================================================
# 为什么有这个脚本：
#   2026-12-03 机器重启把 /tmp 下的验证脚本、种子数据、容器全清掉了，
#   「验证过」这件事一度失去可复现性。验证资产必须进仓库，而不是留在 /tmp。
#
# 用法：
#   bash database/scripts/verify_env.sh up      # 起容器 + 建库 + 跑全部迁移
#   bash database/scripts/verify_env.sh down    # 删容器
#   bash database/scripts/verify_env.sh psql    # 进交互式 psql
#
# 依赖：docker（宿主已装）。不要求宿主装 psql —— 一律走容器内 psql。
# =============================================================================
set -euo pipefail

CONTAINER=diewei-pg-verify
IMAGE=pgvector/pgvector:pg16
DB=diewei_ddl_test
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
MIG="$REPO/database/migrations"

up() {
    echo "==> 清理旧容器"
    docker rm -f "$CONTAINER" >/dev/null 2>&1 || true

    echo "==> 启动 $IMAGE"
    docker run -d --name "$CONTAINER" \
        -e POSTGRES_USER=diewei -e POSTGRES_PASSWORD=diewei -e POSTGRES_DB=postgres \
        "$IMAGE" >/dev/null

    echo "==> 等待 PostgreSQL 就绪"
    for i in $(seq 1 60); do
        if docker exec "$CONTAINER" pg_isready -U diewei -q 2>/dev/null; then
            echo "    ready after ${i}s"; break
        fi
        sleep 1
        if [ "$i" = 60 ]; then echo "!! PostgreSQL 启动超时"; exit 1; fi
    done

    echo "==> 建库 $DB"
    docker exec "$CONTAINER" psql -U diewei -d postgres -q -c "CREATE DATABASE $DB;"

    echo "==> 执行迁移 V1..V6"
    for f in "$MIG"/V*.sql; do
        printf '    %-46s' "$(basename "$f")"
        docker cp "$f" "$CONTAINER:/tmp/m.sql" >/dev/null
        if out=$(docker exec "$CONTAINER" psql -U diewei -d "$DB" -v ON_ERROR_STOP=1 \
                     -q -f /tmp/m.sql 2>&1); then
            echo "OK"
        else
            echo "FAILED"
            echo "$out" | tail -20
            exit 1
        fi
    done

    echo
    echo "==> 元数据统计（排除分区子表，与 DATA_DICTIONARY.md 同口径）"
    docker exec "$CONTAINER" psql -U diewei -d "$DB" -t -A -F' / ' -c "
        SELECT
            (SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
              WHERE n.nspname='public' AND c.relkind IN ('r','p') AND NOT c.relispartition),
            (SELECT count(*) FROM pg_attribute a
               JOIN pg_class c ON c.oid=a.attrelid
               JOIN pg_namespace n ON n.oid=c.relnamespace
              WHERE n.nspname='public' AND c.relkind IN ('r','p') AND NOT c.relispartition
                AND a.attnum>0 AND NOT a.attisdropped),
            (SELECT count(*) FROM pg_constraint con
               JOIN pg_class c ON c.oid=con.conrelid
               JOIN pg_namespace n ON n.oid=c.relnamespace
              WHERE n.nspname='public' AND NOT c.relispartition AND con.conparentid=0),
            (SELECT count(*) FROM pg_index x
               JOIN pg_class c ON c.oid=x.indrelid
               JOIN pg_namespace n ON n.oid=c.relnamespace
              WHERE n.nspname='public' AND NOT c.relispartition
                AND NOT EXISTS (SELECT 1 FROM pg_constraint con
                                 WHERE con.conindid=x.indexrelid AND con.contype IN ('p','u')));"

    echo "    （表 / 列 / 约束（不含分区展开副本） / 非约束索引）"

    echo
    echo "环境就绪：$CONTAINER / $DB"
}

down() {
    echo "==> 删除容器 $CONTAINER"
    docker rm -f "$CONTAINER" >/dev/null 2>&1 || echo "    （不存在）"
}

case "${1:-up}" in
    up)   up ;;
    down) down ;;
    psql) docker exec -it "$CONTAINER" psql -U diewei -d "$DB" ;;
    *)    echo "用法: $0 {up|down|psql}"; exit 2 ;;
esac
