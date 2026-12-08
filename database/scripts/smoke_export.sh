#!/usr/bin/env bash
# 数据导出冒烟（阶段 6 第 25 批：EXPORT 异步导出）。
#
# 与 smoke_billing.sh 同一套骨架（独立端口 / 自带账号 / 真打库 / 真起 worker）。
#
# 【这组要证明什么】
#   1. 受理是异步的：POST 返回 202，任务进 async_job 且 tenant_id 正确；
#   2. worker 真的把包生成出来：任务收敛 SUCCEEDED、result 有 objectKey/size/expires；
#   3. 产物真的能下载且是合法 JSON：含资料/设置/Agent/记忆/会话/消息/知识/媒体各段，
#      **不含密码哈希与 TOTP 密钥**；
#   4. 导出不越界：只能导出自己的数据（无 Token 一律被拒）；
#   5. ux_async_job_dedup 把 SUCCEEDED 也算占用的坑（D-109）：**一次成功之后仍能再次导出**，
#      去重键必须每次唯一，否则第二次永远入不了队。
set -uo pipefail
PORT=18110
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_export_api.log
WORKER_LOG=/tmp/_export_worker.log
DB_CONTAINER=diewei-postgres
cd /home/wangchong/projects/diewei/diewei-server || exit 1

JAR=diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn package"; exit 1; }

pkill -f 'diewei-boot-1.0.0-SNAPSHOT.jar' 2>/dev/null
sleep 2
for _ in $(seq 1 30); do
  ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN || break
  sleep 1
done
if ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN; then
  echo "FATAL: 端口 $PORT 已被占用"; exit 1
fi

ENV_FILE=/home/wangchong/projects/diewei/docker/.env
g() { grep -E "^$1=" "$ENV_FILE" | cut -d= -f2-; }
export DIEWEI_DB_PASSWORD="$(g DB_PASSWORD)"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$(g REDIS_PASSWORD)"
export DIEWEI_JWT_USER_SECRET="$(g JWT_USER_SECRET)"
export DIEWEI_JWT_ADMIN_SECRET="$(g JWT_ADMIN_SECRET)"
export AES_MASTER_KEY="$(g AES_MASTER_KEY)"
export DIEWEI_SUBJECT_SALT="$(g SUBJECT_SALT)"
export DIEWEI_S3_ENDPOINT="http://127.0.0.1:9000"
export DIEWEI_S3_BUCKET=diewei

REDIS_PASSWORD="$DIEWEI_REDIS_PASSWORD"
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done

pass=0; fail=0
check() {
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try:
    print(d$1)
except (KeyError, IndexError, TypeError):
    print('None')
" 2>/dev/null; }
has_no_data() { python3 -c "
import sys,json
d=json.load(sys.stdin)
print('True' if 'data' not in d or d['data'] is None else 'False')
" 2>/dev/null || echo False; }
psql() { docker exec "$DB_CONTAINER" psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }
code_of() { curl -s -o /tmp/_ex_body.json -w '%{http_code}' "$@"; }
jbody() { jget "$1" < /tmp/_ex_body.json; }

echo "=== 1 起 api + worker ==="
rm -f "$API_LOG"
java -jar "$JAR" --spring.profiles.active=api --server.port=$PORT > "$API_LOG" 2>&1 &
APIPID=$!
READY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$API_LOG" 2>/dev/null && { READY=1; break; }
  kill -0 $APIPID 2>/dev/null || break
  sleep 1
done
if [ "$READY" != "1" ]; then echo "FATAL: api 未起来"; tail -60 "$API_LOG"; exit 1; fi
echo "api ready (pid=$APIPID)"

rm -f "$WORKER_LOG"
java -jar "$JAR" --spring.profiles.active=worker > "$WORKER_LOG" 2>&1 &
WORKERPID=$!
trap 'kill $APIPID $WORKERPID 2>/dev/null' EXIT
WREADY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$WORKER_LOG" 2>/dev/null && { WREADY=1; break; }
  kill -0 $WORKERPID 2>/dev/null || break
  sleep 1
done
if [ "$WREADY" != "1" ]; then echo "FATAL: worker 未起来"; tail -60 "$WORKER_LOG"; exit 1; fi
echo "worker ready (pid=$WORKERPID)"
check "分派器注册了 EXPORT" "1" "$(grep -c '已注册处理器.*EXPORT' "$WORKER_LOG" 2>/dev/null | head -1)"

echo
echo "=== 2 准备账号 ==="
STAMP=$(date +%s)
EMAIL="ex${STAMP}@example.com"
PW="ExPass12345678"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"导出冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
ACC=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"exdevice00000001\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && [ "$ACC" != "None" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')
check "库里有这个用户" "True" "$([ -n "$UID_" ] && [ -n "$TID" ] && echo True || echo False)"

echo
echo "=== 3 未发起导出时 GET 返回 null ==="
check "data 为 null" "True" "$(curl -s "$BASE/api/v1/account/export-request" -H "$AUTH" | has_no_data)"
check "GET 接口 code=0" "0" "$(curl -s "$BASE/api/v1/account/export-request" -H "$AUTH" | jget '["code"]')"

echo
echo "=== 4 造一点真实数据（Agent / 会话 / 尽力一条消息）==="
AGENT_ID=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"导出冒烟助手","identityText":"你是用于验证导出链路的测试助手。"}' | jget '["data"]["id"]')
check "建 Agent 成功" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"
CONV_ID=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"title\":\"导出冒烟对话\"}" | jget '["data"]["id"]')
check "建会话成功" "True" "$([ -n "$CONV_ID" ] && [ "$CONV_ID" != "None" ] && echo True || echo False)"
# 发一条消息（上游可能不可用，不判定成功；只影响 messages 段是否有内容）
curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: ex-msg-1' \
  -d '{"content":"用一句话自我介绍。","stream":false}' >/dev/null 2>&1

echo
echo "=== 5 POST 导出 → 202 受理 ==="
H=$(code_of -X POST "$BASE/api/v1/account/export-request" -H "$AUTH")
check "HTTP 202" "202" "$H"
check "受理 code=0" "0" "$(jbody '["code"]')"
REQ1=$(jbody '["data"]["requestId"]')
ST1=$(jbody '["data"]["status"]')
check "有 requestId" "True" "$([ -n "$REQ1" ] && [ "$REQ1" != "None" ] && echo True || echo False)"
check "受理时状态是 PROCESSING 或已 READY" "True" \
  "$([ "$ST1" = "PROCESSING" ] || [ "$ST1" = "READY" ] && echo True || echo False)"
check "任务落库且 tenant_id 正确" "$TID" \
  "$(psql "SELECT tenant_id FROM async_job WHERE id=$REQ1")"
check "任务类型是 EXPORT" "EXPORT" "$(psql "SELECT job_type FROM async_job WHERE id=$REQ1")"

echo
echo "=== 6 轮询直到 READY ==="
STATE=""
for _ in $(seq 1 90); do
  S=$(curl -s "$BASE/api/v1/account/export-request" -H "$AUTH" | jget '["data"]["status"]')
  STATE="$S"
  [ "$S" = "READY" ] && break
  [ "$S" = "FAILED" ] && break
  sleep 2
done
check "最终状态 READY" "READY" "$STATE"
check "async_job 收敛 SUCCEEDED" "SUCCEEDED" "$(psql "SELECT status FROM async_job WHERE id=$REQ1")"
check "result 里有 objectKey（不是空）" "True" \
  "$(psql "SELECT (result ? 'objectKey') FROM async_job WHERE id=$REQ1" | grep -qx 't' && echo True || echo False)"
check "result 里有 expiresAt" "True" \
  "$(psql "SELECT (result ? 'expiresAt') FROM async_job WHERE id=$REQ1" | grep -qx 't' && echo True || echo False)"
check "sizeBytes > 0" "True" \
  "$([ "$(curl -s "$BASE/api/v1/account/export-request" -H "$AUTH" | jget '["data"]["sizeBytes"]')" -gt 0 ] && echo True || echo False)"

echo
echo "=== 7 下载产物并校验结构 ==="
DL=$(curl -s "$BASE/api/v1/account/export-request" -H "$AUTH" | jget '["data"]["downloadUrl"]')
check "READY 时带 downloadUrl" "True" "$([ -n "$DL" ] && [ "$DL" != "None" ] && echo True || echo False)"
curl -s "$DL" -o /tmp/_export_pkg.json
check "下载的包非空" "True" "$([ -s /tmp/_export_pkg.json ] && echo True || echo False)"
check "包是合法 JSON 且含 8 个数据段" "True" \
  "$(python3 -c 'import json;d=json.load(open("/tmp/_export_pkg.json"));need=["profile","settings","agents","memories","conversations","messages","knowledgeDocuments","mediaAssets"];print("True" if all(k in d for k in need) else "False")' 2>/dev/null || echo False)"
check "profile 邮箱与账号一致" "$EMAIL" \
  "$(python3 -c 'import json;d=json.load(open("/tmp/_export_pkg.json"));print(d["profile"]["email"])' 2>/dev/null)"
check "agents 段包含刚建的 Agent" "True" \
  "$(python3 -c 'import json;d=json.load(open("/tmp/_export_pkg.json"));print("True" if any(str(a.get("name"))=="导出冒烟助手" for a in d["agents"]) else "False")' 2>/dev/null || echo False)"
check "包内**不含** passwordHash / totpSecret" "True" \
  "$(python3 -c 'import json,re;t=open("/tmp/_export_pkg.json").read();bad=[w for w in ["password_hash","passwordHash","totp_secret","totpSecret"] if w in t];print("True" if not bad else "False")' 2>/dev/null || echo False)"

echo
echo "=== 8 越界与幂等 ==="
check "无 Token 被拒（非 200）" "True" \
  "$([ "$(code_of "$BASE/api/v1/account/export-request")" != "200" ] && echo True || echo False)"
# 一次成功之后仍能再次导出（去重键唯一，SUCCEEDED 不阻塞）
H2=$(code_of -X POST "$BASE/api/v1/account/export-request" -H "$AUTH")
check "成功后再次发起仍 202" "202" "$H2"
REQ2=$(jbody '["data"]["requestId"]')
check "再次导出是新的任务（requestId 不同）" "True" \
  "$([ -n "$REQ2" ] && [ "$REQ2" != "$REQ1" ] && echo True || echo False)"

echo
echo "=== 9 worker / api 没有预期外的 ERROR ==="
check "worker 无 ERROR" "0" "$(grep -c ' ERROR ' "$WORKER_LOG" 2>/dev/null | head -1)"
check "api 无 ERROR" "0" "$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)"

echo
echo "=============================================="
echo "PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "SMOKE_EXPORT_PASSED"
exit 0
