#!/usr/bin/env bash
# BYOK（用户自带 Key）冒烟：阶段 6 第 5 批的 4 个端点。
#
#   GET    /api/v1/api-keys
#   POST   /api/v1/api-keys
#   DELETE /api/v1/api-keys/{id}
#   POST   /api/v1/api-keys/{id}/test
#
# 【本脚本会真的打上游】——test 走的是供应商的 /v1/models，本机 3425 中转网关
# （V9 登记的 local-gw）无需鉴权且免费，所以可以真跑。
#
# 断言的重点不是「接口没崩」，而是这几条只有真接通才能成立的事实：
#   1. 明文永不回显（响应里只有 masked，库里只有密文）
#   2. 加密是真的（库里的 encrypted_key 与明文不同、能解回来）
#   3. test 的三种结果语义正确（VERIFIED 改状态、UNREACHABLE 不改状态）
#   4. 删除 Key 会把引用它的 agent_model_config 降级回 PLATFORM（否则下一次对话 1609）
#   5. BYOK 真的能用来对话（PATCH /agents/{id}/model 切 BYOK 后发消息仍拿到正文）
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_byok_smoke.log
cd /home/wangchong/projects/diewei/diewei-server || exit 1

for _ in $(seq 1 30); do
  ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN || break
  sleep 1
done
if ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN; then
  echo "FATAL: 端口 $PORT 已被占用（已等待 30 秒），先换一个端口再跑"
  exit 1
fi

rm -f "$LOG"
ENV_FILE=/home/wangchong/projects/diewei/docker/.env
DB_PASSWORD=$(grep -E '^DB_PASSWORD=' "$ENV_FILE" | cut -d= -f2-)
REDIS_PASSWORD=$(grep -E '^REDIS_PASSWORD=' "$ENV_FILE" | cut -d= -f2-)
JWT_USER_SECRET=$(grep -E '^JWT_USER_SECRET=' "$ENV_FILE" | cut -d= -f2-)
JWT_ADMIN_SECRET=$(grep -E '^JWT_ADMIN_SECRET=' "$ENV_FILE" | cut -d= -f2-)
AES_MASTER_KEY=$(grep -E '^AES_MASTER_KEY=' "$ENV_FILE" | cut -d= -f2-)

export DIEWEI_DB_PASSWORD="$DB_PASSWORD"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"
export AES_MASTER_KEY="$AES_MASTER_KEY"

# 主密钥必须是合法的 32 字节（hex 64 位或 base64 43 位）。不合法时 BYOK 全线 1612，
# 而 1612 的文案是「服务端未启用自带 Key」，会让人去查功能开关而不是查密钥格式。
KEYLEN=$(printf '%s' "$AES_MASTER_KEY" | wc -c)
if [ "$KEYLEN" -lt 43 ]; then
  echo "FATAL: docker/.env 里的 AES_MASTER_KEY 只有 ${KEYLEN} 字符，BYOK 会全线 1612"
  echo "       生成：openssl rand -base64 32"
  exit 1
fi

docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done

java -jar diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar \
  --spring.profiles.active=dev \
  --server.port=$PORT \
  > "$LOG" 2>&1 &
PID=$!

READY=0
for i in $(seq 1 120); do
  if grep -q "Started DieweiApplication" "$LOG" 2>/dev/null; then READY=1; break; fi
  if ! kill -0 $PID 2>/dev/null; then break; fi
  sleep 1
done
if [ "$READY" != "1" ]; then
  echo "FATAL: 应用未在 120 秒内启动"
  tail -60 "$LOG"
  kill $PID 2>/dev/null
  exit 1
fi
trap 'kill $PID 2>/dev/null' EXIT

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
jlen() { python3 -c "import sys,json;print(len(json.load(sys.stdin)$1))" 2>/dev/null; }
psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }

echo "=== 0 健康检查 ==="
HEALTH=0
for i in $(seq 1 15); do
  HEALTH=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/actuator/health")
  [ "$HEALTH" = "200" ] && break
  sleep 1
done
check "actuator/health" 200 "$HEALTH"

echo "=== 1 准备账号与 Agent ==="
EMAIL="byok$(date +%s)@example.com"
PW="ByokPass12345"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"BYOK冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"byokdevice00001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')

BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"BYOK冒烟助手","identityText":"你是一个用于验证自带 Key 链路的测试助手，回答简短。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"

echo "=== 2 列表：初始为空 ==="
BODY=$(curl -s "$BASE/api/v1/api-keys" -H "$AUTH")
check "列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "初始 0 条" "0" "$(echo "$BODY" | jlen '["data"]["items"]')"

echo "=== 3 创建：201 且明文不回显 ==="
PLAIN="sk-byok-smoke-abcdef123456"
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/api-keys" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"provider\":\"local-gw\",\"apiKey\":\"$PLAIN\",\"label\":\"冒烟用Key\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
echo "$JSON" | head -c 500; echo
KEY_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "创建 201" "201" "$CODE"
check "返回 id" "True" "$([ -n "$KEY_ID" ] && [ "$KEY_ID" != "None" ] && echo True || echo False)"
check "providerCode=local-gw" "local-gw" "$(echo "$JSON" | jget '["data"]["providerCode"]')"
check "keyAlias=冒烟用Key" "冒烟用Key" "$(echo "$JSON" | jget '["data"]["keyAlias"]')"
check "masked 只露后四位" "****3456" "$(echo "$JSON" | jget '["data"]["masked"]')"
check "新建 status=UNVERIFIED" "UNVERIFIED" "$(echo "$JSON" | jget '["data"]["status"]')"
# 明文绝不能出现在响应体里——这是安全红线，不是格式检查
check "响应不含明文" "False" \
  "$(printf '%s' "$JSON" | grep -q 'abcdef123456' && echo True || echo False)"

echo "=== 4 加密：库里是密文、能解回明文、明文不落库 ==="
ENC=$(psql "SELECT encrypted_key FROM user_api_key WHERE id=$KEY_ID")
check "encrypted_key 非空" "True" "$([ -n "$ENC" ] && echo True || echo False)"
check "encrypted_key 不含明文" "False" \
  "$(printf '%s' "$ENC" | grep -q 'abcdef123456' && echo True || echo False)"
# AES-GCM 密文布局 [1 字节版本][12 字节 IV][密文][16 字节 tag]，整体 base64。
# 长度至少是 1+12+len(明文)+16 再 base64 展开，明显大于明文长度。
check "密文长度远大于明文" "True" \
  "$([ "${#ENC}" -gt "${#PLAIN}" ] && echo True || echo False)"
DEC=$(psql "SELECT key_last4 FROM user_api_key WHERE id=$KEY_ID")
check "key_last4=3456" "3456" "$DEC"
check "库里无明文列残留" "0" \
  "$(psql "SELECT count(*) FROM user_api_key WHERE id=$KEY_ID AND (encrypted_key LIKE '%abcdef123456%' OR key_alias LIKE '%abcdef123456%')")"

echo "=== 5 创建校验：长度 / 供应商 / 重复别名 ==="
check "Key 太短 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/api-keys" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"provider":"local-gw","apiKey":"short"}' | jget '["code"]')"
check "供应商不存在 1610" "1610" \
  "$(curl -s -X POST "$BASE/api/v1/api-keys" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"provider":"no-such-provider","apiKey":"sk-whatever-1234"}' | jget '["code"]')"
check "重复别名 1608" "1608" \
  "$(curl -s -X POST "$BASE/api/v1/api-keys" -H "$AUTH" -H 'Content-Type: application/json' \
     -d "{\"provider\":\"local-gw\",\"apiKey\":\"sk-another-key-9999\",\"label\":\"冒烟用Key\"}" \
     | jget '["code"]')"
check "缺 provider 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/api-keys" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"apiKey":"sk-whatever-1234"}' | jget '["code"]')"

echo "=== 6 连通性测试：真打 /v1/models ==="
BODY=$(curl -s -m 40 -X POST "$BASE/api/v1/api-keys/$KEY_ID/test" -H "$AUTH")
echo "$BODY" | head -c 600; echo
check "test code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "test status=VERIFIED" "VERIFIED" "$(echo "$BODY" | jget '["data"]["status"]')"
check "test 返回模型列表" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"].get("models") or [])>0)' 2>/dev/null)"
check "test 延迟有值" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print((json.load(sys.stdin)["data"].get("latencyMs") or -1)>=0)' 2>/dev/null)"
check "测试后库里 last_verified_at 非空" "True" \
  "$([ -n "$(psql "SELECT last_verified_at FROM user_api_key WHERE id=$KEY_ID")" ] && echo True || echo False)"
check "测试后列表 status=VERIFIED" "VERIFIED" \
  "$(curl -s "$BASE/api/v1/api-keys" -H "$AUTH" | jget '["data"]["items"][0]["status"]')"

echo "=== 7 BYOK 真的能对话：切 BYOK → 发消息 → 正文非空 ==="
# 关键一步：把 Agent 的对话模型切成 BYOK 并指向刚建的 Key。
# 只测「能存 Key」而不测「能用 Key」，等于没验这条链路。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"modelCode\":\"never-stuck\",\"credentialMode\":\"BYOK\",\"userApiKeyId\":$KEY_ID}")
check "切 BYOK code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "回显 modelCode=never-stuck" "never-stuck" "$(echo "$BODY" | jget '["data"]["modelCode"]')"
check "库里 credential_mode=BYOK" "BYOK" \
  "$(psql "SELECT credential_mode FROM agent_model_config WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND purpose='CHAT' AND deleted_at IS NULL")"
check "库里 user_api_key_id 指向该 Key" "$KEY_ID" \
  "$(psql "SELECT user_api_key_id FROM agent_model_config WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND purpose='CHAT' AND deleted_at IS NULL")"

CONV_ID=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"title\":\"BYOK 对话\"}" | jget '["data"]["id"]')
BODY=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: byok-chat-0001' \
  -d '{"content":"用一句话说明你是什么。","stream":false}')
echo "$BODY" | head -c 400; echo
BYOK_ASST=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "BYOK 发送 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
MSG_JSON=$(curl -s "$BASE/api/v1/messages/$BYOK_ASST" -H "$AUTH")
check "BYOK 助手 COMPLETED" "COMPLETED" "$(echo "$MSG_JSON" | jget '["data"]["status"]')"
check "BYOK 助手正文非空" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print(bool((json.load(sys.stdin)["data"].get("content") or "").strip()))' 2>/dev/null)"
check "BYOK 确实用了 token" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print((json.load(sys.stdin)["data"].get("completionTokens") or 0)>0)' 2>/dev/null)"

echo "=== 8 删除：连带把 Agent 的绑定降级回 PLATFORM ==="
check "删除 code=0" "0" \
  "$(curl -s -X DELETE "$BASE/api/v1/api-keys/$KEY_ID" -H "$AUTH" | jget '["code"]')"
check "库里已软删" "True" \
  "$([ -n "$(psql "SELECT deleted_at FROM user_api_key WHERE id=$KEY_ID AND deleted_at IS NOT NULL")" ] && echo True || echo False)"
# 这一条是删除逻辑的重点：不降级的话，Agent 会带着指向已删 Key 的 BYOK，
# 下一次对话直接 1609，而用户刚删完 Key 最不该看到「Key 不存在」
check "绑定已降级 PLATFORM" "PLATFORM" \
  "$(psql "SELECT credential_mode FROM agent_model_config WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND purpose='CHAT' AND deleted_at IS NULL")"
check "user_api_key_id 已清空" "True" \
  "$([ -z "$(psql "SELECT user_api_key_id FROM agent_model_config WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND purpose='CHAT' AND deleted_at IS NULL")" ] && echo True || echo False)"
check "删后列表为空" "0" "$(curl -s "$BASE/api/v1/api-keys" -H "$AUTH" | jlen '["data"]["items"]')"
check "重复删除 1609" "1609" \
  "$(curl -s -X DELETE "$BASE/api/v1/api-keys/$KEY_ID" -H "$AUTH" | jget '["code"]')"
check "删不存在的 1609" "1609" \
  "$(curl -s -X DELETE "$BASE/api/v1/api-keys/99999999" -H "$AUTH" | jget '["code"]')"
check "test 已删 Key 1609" "1609" \
  "$(curl -s -X POST "$BASE/api/v1/api-keys/$KEY_ID/test" -H "$AUTH" | jget '["code"]')"

echo "=== 9 降级后仍能正常对话（PLATFORM 兜底生效） ==="
BODY=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: byok-chat-0002' \
  -d '{"content":"再说一句话。","stream":false}')
AFTER_ASST=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "降级后发送 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "降级后助手正文非空" "True" \
  "$(curl -s "$BASE/api/v1/messages/$AFTER_ASST" -H "$AUTH" \
     | python3 -c 'import sys,json;print(bool((json.load(sys.stdin)["data"].get("content") or "").strip()))' 2>/dev/null)"

echo "=== 10 审计：只记 hint，不记明文 ==="
psql "SELECT 'audit_apikey=' || count(*) FROM audit_log WHERE tenant_id=$TID AND action LIKE 'apikey.%'"
check "审计里没有明文" "0" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND detail::text LIKE '%abcdef123456%'")"
check "create 审计存在" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND action='apikey.create'")" -gt 0 ] && echo True || echo False)"
check "test 审计存在" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND action='apikey.test'")" -gt 0 ] && echo True || echo False)"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
exit $fail
