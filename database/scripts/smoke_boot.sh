#!/usr/bin/env bash
# 本地跑一次 boot jar，验证「配置齐全 → 能起来 → Flyway 6 个迁移落库」。
# 依赖 docker compose 的 postgres / redis / 对象存储（pgsty/silo）已 healthy。
# 用法：bash database/scripts/smoke_boot.sh
set -uo pipefail
cd "$(dirname "$0")/../../diewei-server" || exit 1

export DIEWEI_PROFILE=dev
export DIEWEI_DB_URL="jdbc:postgresql://127.0.0.1:5432/diewei"
export DIEWEI_DB_USER="diewei"
export DIEWEI_DB_PASSWORD="${DB_PASSWORD:-change-me-strong-password}"
export DIEWEI_REDIS_HOST="127.0.0.1"
export DIEWEI_REDIS_PORT="6380"
export DIEWEI_REDIS_PASSWORD="${REDIS_PASSWORD:-change-me-redis-password}"
export DIEWEI_JWT_USER_SECRET="$(printf 'u%.0s' $(seq 1 40))"
export DIEWEI_JWT_ADMIN_SECRET="$(printf 'a%.0s' $(seq 1 40))"
export DIEWEI_PORT=8080

timeout 90 java -jar diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar > /tmp/_boot.log 2>&1 &
PID=$!
sleep 35
echo "=== health ==="
curl -s -o /tmp/_health -w '%{http_code}\n' http://127.0.0.1:8080/actuator/health || true
cat /tmp/_health 2>/dev/null; echo
echo "=== 不存在的路径、无 token（预期 401 而非 404：AuthorizationFilter 在 DispatcherServlet 之前拦截，不泄露路径是否存在，与 1004 口径一致）==="
curl -s -o /tmp/_nf -w '%{http_code}\n' http://127.0.0.1:8080/api/v1/nope || true
cat /tmp/_nf 2>/dev/null; echo
echo "=== 受保护路径无 token（预期 401）==="
curl -s -o /tmp/_unauth -w '%{http_code}\n' http://127.0.0.1:8080/api/v1/me || true
cat /tmp/_unauth 2>/dev/null; echo
echo "=== flyway_schema_history ==="
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "select version, description, success from flyway_schema_history order by installed_rank" 2>&1 | head -10
echo "=== 表数量 ==="
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "select count(*) from information_schema.tables where table_schema='public'" 2>&1
kill $PID 2>/dev/null
wait $PID 2>/dev/null
echo "=== boot log tail ==="
tail -25 /tmp/_boot.log
