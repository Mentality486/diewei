#!/usr/bin/env bash
# 验证生产栈端到端健康：容器健康 + 经 Nginx(TLS) 的真实业务往返。阶段 8 交付物。
# 用法：PROD_HTTPS_PORT=8443 PROD_HTTP_PORT=8088 bash verify_prod.sh
set -uo pipefail
cd "$(dirname "$0")/../../.." || exit 1
HTTPS_PORT=${PROD_HTTPS_PORT:-8443}
HTTP_PORT=${PROD_HTTP_PORT:-8088}
H="https://127.0.0.1:$HTTPS_PORT"
ENVF=docker/.env
DBU=$(grep -E '^DB_USER=' "$ENVF" | cut -d= -f2-)
DBN=$(grep -E '^DB_NAME=' "$ENVF" | cut -d= -f2-)
pass=0; fail=0
check() { if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1)); else echo "FAIL  $1  期望=$2 实际=$3"; fail=$((fail+1)); fi; }
jget() { python3 -c 'import sys,json;d=json.load(sys.stdin);print(d'$1')' 2>/dev/null; }

echo "== 容器健康 =="
for c in diewei-prod-postgres diewei-prod-redis diewei-prod-minio diewei-prod-api diewei-prod-worker diewei-prod-nginx; do
  st=$(docker inspect -f '{{.State.Health.Status}}' "$c" 2>/dev/null || echo missing)
  [ "$c" = diewei-prod-nginx ] && st=$([ "$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null)" = true ] && echo running || echo down)
  if [ "$c" = diewei-prod-nginx ]; then check "容器 $c running" "running" "$st"; else check "容器 $c healthy" "healthy" "$st"; fi
done

echo "== api 健康 =="
check "api /actuator/health UP" '"status":"UP"' \
  "$(docker exec diewei-prod-api curl -fsS http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -o '"status":"UP"' | head -1)"

echo "== 经 nginx(TLS) 真实业务往返：注册→登录→GET /me =="
EMAIL="prodverify+$(date +%s)@example.com"; PW="ProdVerify12345678"
REG=$(curl -sk -X POST "$H/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"prod-verify\",\"platform\":\"WEB\"}")
check "经 nginx 注册 code=0" "0" "$(echo "$REG" | jget '["code"]')"
docker exec diewei-prod-postgres psql -U "$DBU" -d "$DBN" -t -A \
  -c "UPDATE app_user SET email_verified=TRUE WHERE email_normalized=lower('$EMAIL')" >/dev/null 2>&1
LOGIN=$(curl -sk -X POST "$H/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"prodverifydev001\",\"platform\":\"WEB\"}")
check "经 nginx 登录 code=0" "0" "$(echo "$LOGIN" | jget '["code"]')"
TOK=$(echo "$LOGIN" | jget '["data"]["accessToken"]')
ME=$(curl -sk "$H/api/v1/me" -H "Authorization: Bearer $TOK")
check "经 nginx GET /me code=0" "0" "$(echo "$ME" | jget '["code"]')"
check "GET /me 返回邮箱一致" "$EMAIL" "$(echo "$ME" | jget '["data"]["user"]["email"]')"

echo "== 静态站 =="
check "经 nginx GET / (admin SPA) 200" "200" "$(curl -sk -o /dev/null -w '%{http_code}' "$H/")"
check "经 nginx GET /app/ 200" "200" "$(curl -sk -o /dev/null -w '%{http_code}' "$H/app/")"

echo "== HTTP→HTTPS 跳转 =="
RC=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$HTTP_PORT/")
check "http:$HTTP_PORT 返回 301/308" "True" "$([ "$RC" = 301 ] || [ "$RC" = 308 ] && echo True || echo False)"

echo "=================================="
echo "PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "PROD_STACK_VERIFIED"
exit 0
