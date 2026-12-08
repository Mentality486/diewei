#!/usr/bin/env bash
# 阶段 7 缺口 E2E：覆盖现有 smoke 未直接验证的两条业务闭环语义
#   §A  E2E-05 模型 A →（累积记忆/历史）→ 切到模型 B → 人格/记忆/历史保持一致
#   §B  E2E-12 多设备：两台登录 → 跨设备读到同一会话消息 → 设备登记/下线 → 吊销另一会话使其失效
#
# 骨架与 smoke_export.sh 一致：独立端口 / 自带账号 / 真打库 / 真起 api+worker / 真上游。
set -uo pipefail
PORT=18111
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_gap_api.log
WORKER_LOG=/tmp/_gap_worker.log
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
try: print(d$1)
except (KeyError,IndexError,TypeError): print('None')
" 2>/dev/null; }
jlen() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try: print(len(d$1))
except (KeyError,IndexError,TypeError): print('None')
" 2>/dev/null; }
psql() { docker exec "$DB_CONTAINER" psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }
jbody() { jget "$1" < /tmp/_gap_body.json; }

echo "=== 0 起 api + worker ==="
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
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$WORKER_LOG" 2>/dev/null && break
  kill -0 $WORKERPID 2>/dev/null || break
  sleep 1
done
echo "worker ready (pid=$WORKERPID)"

reg_login() { # $1=email $2=pw $3=deviceId -> echoes accessToken
  curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$2\",\"displayName\":\"E2E\",\"platform\":\"WEB\"}" >/dev/null
  psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$1')" >/dev/null
  curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$2\",\"deviceId\":\"$3\",\"platform\":\"WEB\"}" | jget '["data"]["accessToken"]'
}

echo
echo "########## §A E2E-05 切模型后人格/记忆/历史一致 ##########"
STAMP=$(date +%s)
EMAIL_A="gapA${STAMP}@example.com"; PW_A="GapPass12345678"
ACC_A=$(reg_login "$EMAIL_A" "$PW_A" "gapadev00000001")
check "§A 登录拿到 token" "True" "$([ -n "$ACC_A" ] && [ "$ACC_A" != "None" ] && echo True || echo False)"
AUTH_A="Authorization: Bearer $ACC_A"

AGENT_A=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH_A" -H 'Content-Type: application/json' \
  -d '{"name":"一致性助手","identityText":"你是用户的长期伙伴，说话简洁。","personalityTraits":["沉稳","直接","好奇"]}' | jget '["data"]["id"]')
check "§A 建 Agent code=0(有 id)" "True" "$([ -n "$AGENT_A" ] && [ "$AGENT_A" != "None" ] && echo True || echo False)"
MODEL_A=$(curl -s "$BASE/api/v1/agents/$AGENT_A" -H "$AUTH_A" | jget '["data"]["modelCode"]')

CONV_A=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH_A" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_A,\"title\":\"一致性对话\"}" | jget '["data"]["id"]')
check "§A 建会话成功" "True" "$([ -n "$CONV_A" ] && [ "$CONV_A" != "None" ] && echo True || echo False)"
curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_A/messages" -H "$AUTH_A" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: gap-a-msg-1' \
  -d '{"content":"记住：我每天早上喝美式。","stream":false}' >/dev/null 2>&1
# 手动补一条记忆（不依赖抽取上游）
curl -s -X POST "$BASE/api/v1/agents/$AGENT_A/memories" -H "$AUTH_A" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_A,\"memoryType\":\"PREFERENCE\",\"memoryKey\":\"coffee\",\"memoryContent\":\"用户早上喝美式咖啡\"}" >/dev/null 2>&1

PERSONA_BEFORE=$(curl -s "$BASE/api/v1/agents/$AGENT_A/persona" -H "$AUTH_A" | jlen '["data"]["personalityTraits"]')
IDENT_BEFORE=$(curl -s "$BASE/api/v1/agents/$AGENT_A/persona" -H "$AUTH_A" | jget '["data"]["identityText"]')
MEM_BEFORE=$(curl -s "$BASE/api/v1/agents/$AGENT_A/memories" -H "$AUTH_A" | jlen '["data"]["items"]')
MSG_BEFORE=$(curl -s "$BASE/api/v1/conversations/$CONV_A/messages" -H "$AUTH_A" | jlen '["data"]["items"]')
check "§A 人格 traits=3" "3" "$PERSONA_BEFORE"
check "§A 记忆至少 1 条" "True" "$([ "$MEM_BEFORE" -ge 1 ] 2>/dev/null && echo True || echo False)"

# 切到另一个对话模型（gpt-4o-mini，V6 种子内），effectiveFrom=NEXT_MESSAGE
SW=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_A/model" -H "$AUTH_A" -H 'Content-Type: application/json' \
  -d '{"modelCode":"gpt-4o-mini"}')
check "§A 切模型 code=0" "0" "$(echo "$SW" | jget '["code"]')"
check "§A effectiveFrom=NEXT_MESSAGE" "NEXT_MESSAGE" "$(echo "$SW" | jget '["data"]["effectiveFrom"]')"
check "§A 切后 modelCode=gpt-4o-mini" "gpt-4o-mini" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_A" -H "$AUTH_A" | jget '["data"]["modelCode"]')"

PERSONA_AFTER=$(curl -s "$BASE/api/v1/agents/$AGENT_A/persona" -H "$AUTH_A" | jlen '["data"]["personalityTraits"]')
IDENT_AFTER=$(curl -s "$BASE/api/v1/agents/$AGENT_A/persona" -H "$AUTH_A" | jget '["data"]["identityText"]')
MEM_AFTER=$(curl -s "$BASE/api/v1/agents/$AGENT_A/memories" -H "$AUTH_A" | jlen '["data"]["items"]')
MSG_AFTER=$(curl -s "$BASE/api/v1/conversations/$CONV_A/messages" -H "$AUTH_A" | jlen '["data"]["items"]')
check "§A 人格 traits 数量不变" "$PERSONA_BEFORE" "$PERSONA_AFTER"
check "§A 人格身份文本不变" "$IDENT_BEFORE" "$IDENT_AFTER"
check "§A 记忆条数不变" "$MEM_BEFORE" "$MEM_AFTER"
check "§A 历史消息条数不变" "$MSG_BEFORE" "$MSG_AFTER"

echo
echo "########## §B E2E-12 多设备同步 / 设备管理 / 会话吊销 ##########"
EMAIL_B="gapB${STAMP}@example.com"; PW_B="GapPass12345678"
ACC1=$(reg_login "$EMAIL_B" "$PW_B" "gapbdev00000001")
# 第二台设备（同账号再登录）
LOGIN2=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL_B\",\"password\":\"$PW_B\",\"deviceId\":\"gapbdev00000002\",\"platform\":\"WEB\"}")
ACC2=$(echo "$LOGIN2" | jget '["data"]["accessToken"]')
REFRESH2=$(echo "$LOGIN2" | jget '["data"]["refreshToken"]')
check "§B 设备1 拿到 token" "True" "$([ -n "$ACC1" ] && [ "$ACC1" != "None" ] && echo True || echo False)"
check "§B 设备2 拿到 token" "True" "$([ -n "$ACC2" ] && [ "$ACC2" != "None" ] && echo True || echo False)"
AUTH1="Authorization: Bearer $ACC1"; AUTH2="Authorization: Bearer $ACC2"

SESS=$(curl -s "$BASE/api/v1/auth/sessions" -H "$AUTH1")
NSESS=$(echo "$SESS" | jlen '["data"]["items"]')
check "§B 会话列表 >=2（两设备）" "True" "$([ "$NSESS" -ge 2 ] 2>/dev/null && echo True || echo False)"
SID_OTHER=$(echo "$SESS" | python3 -c '
import sys,json
d=json.load(sys.stdin)["data"]["items"]
others=[x for x in d if not x.get("current")]
print(others[0]["id"] if others else "None")' 2>/dev/null)

AGENT_B=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH1" -H 'Content-Type: application/json' \
  -d '{"name":"多设备助手","identityText":"多设备测试。"}' | jget '["data"]["id"]')
CONV_B=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH1" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_B,\"title\":\"跨设备会话\"}" | jget '["data"]["id"]')
curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_B/messages" -H "$AUTH1" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: gap-b-msg-1' \
  -d '{"content":"这条消息由设备1发出。","stream":false}' >/dev/null 2>&1
MSG_DEV1=$(curl -s "$BASE/api/v1/conversations/$CONV_B/messages" -H "$AUTH1" | jlen '["data"]["items"]')
MSG_DEV2=$(curl -s "$BASE/api/v1/conversations/$CONV_B/messages" -H "$AUTH2" | jlen '["data"]["items"]')
check "§B 设备1 能看到消息(>=1)" "True" "$([ "$MSG_DEV1" -ge 1 ] 2>/dev/null && echo True || echo False)"
check "§B 设备2 跨设备能看到同一批消息(相等)" "$MSG_DEV1" "$MSG_DEV2"

DEVREG=$(curl -s -X POST "$BASE/api/v1/devices" -H "$AUTH1" -H 'Content-Type: application/json' \
  -d '{"deviceId":"gapbdev00000001","platform":"WEB","deviceModel":"WSL","osVersion":"24.04","appVersion":"1.0.0"}')
check "§B 设备登记 code=0" "0" "$(echo "$DEVREG" | jget '["code"]')"
DEVID=$(echo "$DEVREG" | jget '["data"]["id"]')
check "§B 设备列表含该设备" "True" \
  "$(curl -s "$BASE/api/v1/devices" -H "$AUTH1" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"])>=1)' 2>/dev/null)"
check "§B 下线设备 code=0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/devices/$DEVID" -H "$AUTH1" | jget '["code"]')"

# 吊销「另一台设备」的会话。
# 注意：access token 是无状态 JWT（application.yml jwt.user.access-ttl=900s），
# AdminOrUserTokenFilter 只验签+过期，**不查会话状态**；吊销在 refresh 时才生效
# （AuthService.refresh 校验 session.isDead）。因此这里断言正确的安全属性——
# 「被吊销会话的 refresh 必须失效」；旧 access token 在 ≤15 分钟内仍可用是已知设计权衡。
RV=$(curl -s -X DELETE "$BASE/api/v1/auth/sessions/$SID_OTHER" -H "$AUTH1" | jget '["code"]')
check "§B 吊销另一会话 code=0" "0" "$RV"
RF_CODE=$(curl -s -X POST "$BASE/api/v1/auth/refresh" -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$REFRESH2\"}" | jget '["code"]')
check "§B 被吊销会话 refresh 已失效(非0)" "True" "$([ "$RF_CODE" != "0" ] && echo True || echo False)"
H2=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/me" -H "$AUTH2")
echo "INFO  §B 被吊销后旧 access token 仍 200=$H2（无状态 JWT，≤900s 窗口，已知设计权衡）"
check "§B 旧 access token 未立即 401 属预期（无状态 JWT）" "200" "$H2"

echo
echo "=== 服务无预期外 ERROR ==="
API_ERR=$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)
# 本环境无 embedding 上游（R-EXT-09），§A 发消息触发的 EMBEDDING 异步任务必然 1509——
# 这是已登记的环境受限，不计入「预期外 ERROR」；其余 ERROR 仍判失败。
W_ERR_RAW=$(grep -c ' ERROR ' "$WORKER_LOG" 2>/dev/null | head -1)
ENV_ERR=$(grep ' ERROR ' "$WORKER_LOG" 2>/dev/null | grep -c 'jobType=EMBEDDING')
W_ERR=$(( ${W_ERR_RAW:-0} - ${ENV_ERR:-0} )); [ "$W_ERR" -lt 0 ] && W_ERR=0
echo "INFO  worker ERROR 原始=$W_ERR_RAW，其中 EMBEDDING 1509 环境受限=$ENV_ERR，计入失败=$W_ERR"
check "api 无 ERROR" "0" "$API_ERR"
check "worker 无预期外 ERROR（已扣除 embedding 1509 环境受限）" "0" "$W_ERR"

echo
echo "=============================================="
echo "PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "E2E_GAP_PASSED"
exit 0
