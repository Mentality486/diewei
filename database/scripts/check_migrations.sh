#!/usr/bin/env bash
# 在一次性容器里空库执行 V1..V8，逐份报 OK/FAIL，并抽查 V8 新增列。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
CONT=diewei-pg-verify
PORT_DB=55432
DB=diewei_v8_check

docker rm -f $CONT >/dev/null 2>&1
docker run -d --name $CONT -e POSTGRES_PASSWORD=verify -e POSTGRES_DB=$DB \
  -p $PORT_DB:5432 pgvector/pgvector:pg16 >/dev/null || exit 1

# 等的是「目标库可连」，不是「容器进程起来了」：
# pg_isready 在 initdb 还没建完库时就已经返回 0，此时连库会报 database does not exist。
for i in $(seq 1 60); do
  if docker exec $CONT psql -U postgres -d $DB -c 'select 1' >/dev/null 2>&1; then
    break
  fi
  sleep 1
done
docker exec $CONT psql -U postgres -d $DB -c 'select 1' >/dev/null 2>&1 || {
  echo "FATAL: 验证库 $DB 未就绪"
  docker logs --tail 20 $CONT
  docker rm -f $CONT >/dev/null 2>&1
  exit 1
}

PSQL() { docker exec -i $CONT psql -U postgres -d $DB -v ON_ERROR_STOP=1 -q; }

PSQL <<'SQL' >/dev/null
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
SQL

for f in database/migrations/V*.sql; do
  if docker exec -i $CONT psql -U postgres -d $DB -v ON_ERROR_STOP=1 -q -f - < "$f" >/tmp/_v8_out.txt 2>&1; then
    echo "OK   $(basename "$f")"
  else
    echo "FAIL $(basename "$f")"
    tail -20 /tmp/_v8_out.txt
    exit 1
  fi
done

echo "--- V8 列校验 ---"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT column_name||' | '||data_type||' | '||is_nullable FROM information_schema.columns
   WHERE table_name='user_session' AND column_name IN ('ip_address','user_agent') ORDER BY column_name"

echo "--- V8 索引校验 ---"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT indexname FROM pg_indexes WHERE tablename='user_session' ORDER BY indexname"

echo "--- 表/列/约束/索引 规模 ---"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT 'tables='||count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
   WHERE n.nspname='public' AND c.relkind IN ('r','p')"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT 'columns='||count(*) FROM information_schema.columns WHERE table_schema='public'"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT 'constraints='||count(*) FROM pg_constraint con JOIN pg_class c ON c.oid=con.conrelid
   WHERE c.relkind='r' AND NOT c.relispartition AND c.relnamespace='public'::regnamespace"
docker exec $CONT psql -U postgres -d $DB -tAc \
  "SELECT 'indexes='||count(*) FROM pg_indexes WHERE schemaname='public'
   AND tablename NOT IN (SELECT c.relname FROM pg_class c WHERE c.relispartition)"

docker rm -f $CONT >/dev/null 2>&1
echo "ALL_DONE"
