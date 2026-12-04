#!/usr/bin/env bash
# 会话与消息冒烟（阶段 6 第 5 批，17 个端点中的会话 7 + 消息 5 + 流式 1）。
#
# 与其他冒烟脚本一致用 18099，自带账号准备（注册 → SQL 置 email_verified → 登录）。
#
# 【本脚本会真的打上游】——第 5 批接了真实供应商（本机 3425 中转网关，
# V9__local_gateway_provider.sql 登记，模型 group/never-stuck）。
# 因此断言里必须出现「上游真的回了话」的证据：assistant 消息 content 非空、
# promptTokens/completionTokens > 0、latencyMs > 0。
# 只断言 code=0 等于只验了「接口没崩」，模型没接通也会绿——那是假绿。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_chat_smoke.log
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

# 清限流键：chat.send 是 60 次/60 秒/用户，本脚本打十几次写接口，
# 连跑两轮不清键会被 429 挡住，表现为「业务全错」。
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
check() { # name expected actual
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
# head -1 必需：psql -t -A -c 在 INSERT 后还会打印 "INSERT 0 1" 这类命令标签，
# $( ) 会把两行都吃掉，拼进下一条 SQL 就是语法错。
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
EMAIL="chat$(date +%s)@example.com"
PW="ChatPass12345"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"会话冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"chatdevice00001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')

BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"会话冒烟助手","identityText":"你是一个用于验证会话链路的测试助手，回答简短。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"

# 注册赠送额度按 D-089 走 FREE 套餐（V10 停用了 cr:signup）
EXPECT_QUOTA=$(psql "SELECT monthly_token_quota FROM subscription_plan WHERE code='FREE' AND deleted_at IS NULL")
ACTUAL_QUOTA=$(psql "SELECT total_granted FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
check "注册额度=套餐月配额（D-089）" "$EXPECT_QUOTA" "$ACTUAL_QUOTA"

echo "=== 2 会话：初始列表为空 ==="
BODY=$(curl -s "$BASE/api/v1/conversations" -H "$AUTH")
check "列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "列表 0 条" "0" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "list.hasMore=false" "False" "$(echo "$BODY" | jget '["data"]["hasMore"]')"

echo "=== 3 会话：创建 201 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/conversations" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"agentId\":$AGENT_ID,\"title\":\"第 5 批冒烟会话\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
CONV_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "创建 201" "201" "$CODE"
check "标题回显" "第 5 批冒烟会话" "$(echo "$JSON" | jget '["data"]["title"]')"
check "初始 messageCount=0" "0" "$(echo "$JSON" | jget '["data"]["messageCount"]')"
check "初始 lastSeq=0" "0" "$(echo "$JSON" | jget '["data"]["lastSeq"]')"
check "初始 status=ACTIVE" "ACTIVE" "$(echo "$JSON" | jget '["data"]["status"]')"

echo "=== 4 会话：GET / PATCH / 越权 404 ==="
check "GET 单条 code=0" "0" "$(curl -s "$BASE/api/v1/conversations/$CONV_ID" -H "$AUTH" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/conversations/$CONV_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"title":"改名后的会话"}')
check "改名成功" "改名后的会话" "$(echo "$BODY" | jget '["data"]["title"]')"
check "不存在的会话 1301" "1301" \
  "$(curl -s "$BASE/api/v1/conversations/99999999" -H "$AUTH" | jget '["code"]')"
check "空标题 1001" "1001" \
  "$(curl -s -X PATCH "$BASE/api/v1/conversations/$CONV_ID" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{"title":""}' | jget '["code"]')"

echo "=== 5 发消息：缺 Idempotency-Key 应 1013 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"content":"你好","stream":false}')
check "缺幂等键 1013" "1013" "$(echo "$BODY" | jget '["code"]')"

echo "=== 6 发消息：超长内容应 1307 ==="
LONG=$(python3 -c 'print("啊"*8001)')
BODY=$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-long-0001' \
  -d "{\"content\":\"$LONG\",\"stream\":false}")
check "超长 1307" "1307" "$(echo "$BODY" | jget '["code"]')"

echo "=== 7 发消息：非流式真实调用上游 ==="
# 上游是真实网关，正常 3~10 秒；给 60 秒余量。
BODY=$(curl -s -m 60 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-sync-0001' \
  -d '{"content":"用一句话说明你是什么。","stream":false}')
echo "$BODY" | head -c 700; echo
MSG_ID=$(echo "$BODY" | jget '["data"]["messageId"]')
ASST_ID=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "同步发送 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "用户消息 seq=1" "1" "$(echo "$BODY" | jget '["data"]["seq"]')"
check "返回 assistantMessageId" "True" \
  "$([ -n "$ASST_ID" ] && [ "$ASST_ID" != "None" ] && echo True || echo False)"
check "非流式不发票据" "None" "$(echo "$BODY" | jget '["data"]["streamTicket"]')"

echo "=== 8 消息落库：助手正文非空且有用量（上游真接通的证据） ==="
MSG_JSON=$(curl -s "$BASE/api/v1/messages/$ASST_ID" -H "$AUTH")
check "助手消息 code=0" "0" "$(echo "$MSG_JSON" | jget '["code"]')"
check "助手 status=COMPLETED" "COMPLETED" "$(echo "$MSG_JSON" | jget '["data"]["status"]')"
CONTENT=$(echo "$MSG_JSON" | jget '["data"]["content"]')
echo "助手正文前 120 字：$(printf '%s' "$CONTENT" | head -c 120)"
check "助手正文非空" "True" "$([ -n "$CONTENT" ] && [ "$CONTENT" != "None" ] && echo True || echo False)"
check "promptTokens>0" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print((json.load(sys.stdin)["data"].get("promptTokens") or 0)>0)' 2>/dev/null)"
check "completionTokens>0" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print((json.load(sys.stdin)["data"].get("completionTokens") or 0)>0)' 2>/dev/null)"
check "latencyMs>0" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print((json.load(sys.stdin)["data"].get("latencyMs") or 0)>0)' 2>/dev/null)"
check "modelCode 非空" "True" \
  "$(echo "$MSG_JSON" | python3 -c 'import sys,json;print(bool(json.load(sys.stdin)["data"].get("modelCode")))' 2>/dev/null)"
check "parts 含 1 条文本" "1" "$(echo "$MSG_JSON" | jlen '["data"]["parts"]')"
check "partType=TEXT" "TEXT" "$(echo "$MSG_JSON" | jget '["data"]["parts"][0]["partType"]')"

echo "=== 9 幂等重放：同键不重复生成 ==="
BODY2=$(curl -s -m 60 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-sync-0001' \
  -d '{"content":"用一句话说明你是什么。","stream":false}')
check "重放返回同一 assistantMessageId" "$ASST_ID" "$(echo "$BODY2" | jget '["data"]["assistantMessageId"]')"
ROWS=$(psql "SELECT count(*) FROM message WHERE tenant_id=$TID AND conversation_id=$CONV_ID")
check "库里仍是 2 条消息（未重复落库）" "2" "$ROWS"

echo "=== 10 消息列表与计数 ==="
BODY=$(curl -s "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH")
check "列表 2 条" "2" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "第 1 条是 USER" "USER" "$(echo "$BODY" | jget '["data"]["items"][0]["role"]')"
check "第 2 条是 ASSISTANT" "ASSISTANT" "$(echo "$BODY" | jget '["data"]["items"][1]["role"]')"
check "倒序时第 1 条是 ASSISTANT" "ASSISTANT" \
  "$(curl -s "$BASE/api/v1/conversations/$CONV_ID/messages?order=desc" -H "$AUTH" | jget '["data"]["items"][0]["role"]')"
check "afterSeq=1 只回 1 条" "1" \
  "$(curl -s "$BASE/api/v1/conversations/$CONV_ID/messages?afterSeq=1" -H "$AUTH" | jlen '["data"]["items"]')"
CONV_JSON=$(curl -s "$BASE/api/v1/conversations/$CONV_ID" -H "$AUTH")
check "会话 messageCount=2" "2" "$(echo "$CONV_JSON" | jget '["data"]["messageCount"]')"
check "会话 lastSeq=2" "2" "$(echo "$CONV_JSON" | jget '["data"]["lastSeq"]')"
check "lastMessagePreview 非空" "True" \
  "$(echo "$CONV_JSON" | python3 -c 'import sys,json;print(bool(json.load(sys.stdin)["data"].get("lastMessagePreview")))' 2>/dev/null)"

echo "=== 11 流式：拿票据 → 只凭票据消费 SSE（不带 Bearer）→ 事件齐全 ==="
# 关键：这里的 curl 刻意不带 Authorization。浏览器原生 EventSource 不能设请求头，
# 票据存在的全部意义就是让这条路走通。带了 Bearer 反而测不出真实用法。
BODY=$(curl -s -m 60 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-stream-0001' \
  -d '{"content":"数到三，只输出三个数字。","stream":true}')
echo "$BODY" | head -c 500; echo
TICKET=$(echo "$BODY" | jget '["data"]["streamTicket"]')
URL=$(echo "$BODY" | jget '["data"]["streamUrl"]')
STREAM_ASST=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "流式发票据" "True" "$([ -n "$TICKET" ] && [ "$TICKET" != "None" ] && echo True || echo False)"
check "streamUrl 非空" "True" "$([ -n "$URL" ] && [ "$URL" != "None" ] && echo True || echo False)"

SSE=$(curl -sN -m 90 "$BASE$URL" 2>/dev/null)
EVENTS=$(printf '%s' "$SSE" | grep -c '^event:')
echo "SSE 事件数=$EVENTS，前 400 字节："
printf '%s' "$SSE" | head -c 400; echo
check "只凭票据即可开流（无需 Bearer）" "True" \
  "$(printf '%s' "$SSE" | grep -q '^event:meta' && echo True || echo False)"
check "SSE 含 event:meta" "True" "$(printf '%s' "$SSE" | grep -q '^event:meta' && echo True || echo False)"
check "SSE 含 event:delta" "True" "$(printf '%s' "$SSE" | grep -q '^event:delta' && echo True || echo False)"
check "SSE 含 event:usage" "True" "$(printf '%s' "$SSE" | grep -q '^event:usage' && echo True || echo False)"
check "SSE 含 event:done" "True" "$(printf '%s' "$SSE" | grep -q '^event:done' && echo True || echo False)"
check "SSE 无 event:error" "False" "$(printf '%s' "$SSE" | grep -q '^event:error' && echo True || echo False)"
check "SSE 带 id: 序号" "True" "$(printf '%s' "$SSE" | grep -q '^id:' && echo True || echo False)"
# delta 拼起来必须非空——事件类型齐全但正文是空的，等于模型没说话。
DELTA_TEXT=$(printf '%s' "$SSE" | python3 -c '
import sys, json
text = []
for line in sys.stdin:
    if line.startswith("data:"):
        try:
            d = json.loads(line[5:].strip())
        except Exception:
            continue
        if isinstance(d, dict) and d.get("text"):
            text.append(d["text"])
print("".join(text))
' 2>/dev/null)
echo "delta 拼接后前 120 字：$(printf '%s' "$DELTA_TEXT" | head -c 120)"
check "delta 文本非空" "True" "$([ -n "$DELTA_TEXT" ] && echo True || echo False)"

echo "=== 12 票据一次性：重放应 1305 ==="
REPLAY_CODE=$(curl -sN -m 20 -o /dev/null -w '%{http_code}' "$BASE$URL" 2>/dev/null)
check "票据重放 410" "410" "$REPLAY_CODE"
# 用发送时返回的 assistantMessageId 直查，而不是从列表末条反推：
# 列表末条在「上一步失败」时会取到别的消息，断言就会指向错误的对象
if [ -n "$STREAM_ASST" ] && [ "$STREAM_ASST" != "None" ]; then
  check "流式助手消息已 COMPLETED" "COMPLETED" \
    "$(curl -s "$BASE/api/v1/messages/$STREAM_ASST" -H "$AUTH" | jget '["data"]["status"]')"
  check "流式助手正文非空" "True" \
    "$(curl -s "$BASE/api/v1/messages/$STREAM_ASST" -H "$AUTH" | python3 -c 'import sys,json;print(bool((json.load(sys.stdin)["data"].get("content") or "").strip()))' 2>/dev/null)"
else
  check "流式助手消息已 COMPLETED" "COMPLETED" "(上一步未拿到 assistantMessageId)"
  check "流式助手正文非空" "True" "(上一步未拿到 assistantMessageId)"
fi

echo "=== 13 取消：不消费票据留下的 PENDING 可被取消且退回预扣 ==="
BODY=$(curl -s -m 60 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-cancel-0001' \
  -d '{"content":"这条不会有任何人消费票据。","stream":true}')
PENDING_ID=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
# 这条发送一旦失败，后面三步都会拿 "None" 拼 URL，报出来的却是 1001（路径转换失败），
# 会把人引向完全无关的方向。所以先单独把「拿到 id」判一次
check "拿到待取消的 assistantMessageId" "True" \
  "$([ -n "$PENDING_ID" ] && [ "$PENDING_ID" != "None" ] && echo True || echo False)"
if [ -n "$PENDING_ID" ] && [ "$PENDING_ID" != "None" ]; then
  BODY=$(curl -s -X POST "$BASE/api/v1/messages/$PENDING_ID/cancel" -H "$AUTH")
  echo "取消原始响应：$BODY"
  check "取消成功 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
  check "取消后 CANCELLED" "CANCELLED" "$(echo "$BODY" | jget '["data"]["status"]')"
  # 再取消一次：契约第 490 行 idem 明写「已取消再取消返回当前状态（幂等）」，
  # 所以这里应回 code=0 且状态仍是 CANCELLED——不是 1303。
  REPEAT=$(curl -s -X POST "$BASE/api/v1/messages/$PENDING_ID/cancel" -H "$AUTH")
  check "重复取消幂等 code=0" "0" "$(echo "$REPEAT" | jget '["code"]')"
  check "重复取消仍 CANCELLED" "CANCELLED" "$(echo "$REPEAT" | jget '["data"]["status"]')"
else
  check "取消成功 code=0" "0" "(上一步未拿到 assistantMessageId)"
  check "取消后 CANCELLED" "CANCELLED" "(上一步未拿到 assistantMessageId)"
  check "重复取消幂等 code=0" "0" "(上一步未拿到 assistantMessageId)"
  check "重复取消仍 CANCELLED" "CANCELLED" "(上一步未拿到 assistantMessageId)"
fi

echo "=== 14 删除消息：终态可删、COMPLETED 不可删 ==="
check "删 COMPLETED 消息 1312" "1312" \
  "$(curl -s -X DELETE "$BASE/api/v1/messages/$ASST_ID" -H "$AUTH" | jget '["code"]')"
if [ -n "$PENDING_ID" ] && [ "$PENDING_ID" != "None" ]; then
  check "删 CANCELLED 消息 code=0" "0" \
    "$(curl -s -X DELETE "$BASE/api/v1/messages/$PENDING_ID" -H "$AUTH" | jget '["code"]')"
  check "已删消息 1302" "1302" \
    "$(curl -s "$BASE/api/v1/messages/$PENDING_ID" -H "$AUTH" | jget '["code"]')"
else
  check "删 CANCELLED 消息 code=0" "0" "(没有可删的 CANCELLED 消息)"
  check "已删消息 1302" "1302" "(没有可删的 CANCELLED 消息)"
fi

echo "=== 15 重生成：换一条助手消息重新调用上游 ==="
# 契约里 RegenerateRequest 没有 stream 字段——重生成一律走流式，返回的是
# SendMessageResponse（含 streamTicket）。所以这里必须真的把票据消费掉，
# 否则助手消息停在 PENDING、正文永远为空、预扣也不退（会连带第 18 组的 reserved 断言）。
BODY=$(curl -s -m 60 -X POST "$BASE/api/v1/messages/$ASST_ID/regenerate" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-regen-0001' -d '{}')
check "重生成 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
NEW_ASST=$(echo "$BODY" | jget '["data"]["assistantMessageId"]')
check "重生成产生新 assistantMessageId" "True" \
  "$([ -n "$NEW_ASST" ] && [ "$NEW_ASST" != "$ASST_ID" ] && echo True || echo False)"
REGEN_URL=$(echo "$BODY" | jget '["data"]["streamUrl"]')
check "重生成返回 streamUrl" "True" \
  "$([ -n "$REGEN_URL" ] && [ "$REGEN_URL" != "None" ] && echo True || echo False)"
if [ -n "$REGEN_URL" ] && [ "$REGEN_URL" != "None" ]; then
  curl -sN -m 90 "$BASE$REGEN_URL" >/dev/null 2>&1
fi
check "重生成助手正文非空" "True" \
  "$(curl -s "$BASE/api/v1/messages/$NEW_ASST" -H "$AUTH" | python3 -c 'import sys,json;print(bool((json.load(sys.stdin)["data"].get("content") or "").strip()))' 2>/dev/null)"

echo "=== 16 归档会话：可归档/可归档幂等/归档后发消息 1309 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/archive" -H "$AUTH")
check "归档后 status=ARCHIVED" "ARCHIVED" "$(echo "$BODY" | jget '["data"]["status"]')"
check "归档幂等（再归档仍 0）" "0" \
  "$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/archive" -H "$AUTH" | jget '["code"]')"
check "归档后发消息 1309" "1309" \
  "$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
     -H 'Content-Type: application/json' -H 'Idempotency-Key: chat-arch-0001' \
     -d '{"content":"归档了还能说话吗","stream":false}' | jget '["code"]')"
check "archived 过滤能查到" "1" \
  "$(curl -s "$BASE/api/v1/conversations?archived=true" -H "$AUTH" | jlen '["data"]["items"]')"
BODY=$(curl -s -X POST "$BASE/api/v1/conversations/$CONV_ID/unarchive" -H "$AUTH")
check "取消归档后 ACTIVE" "ACTIVE" "$(echo "$BODY" | jget '["data"]["status"]')"

echo "=== 17 删除会话：软删后不可见，硬删后库里无行 ==="
BODY=$(curl -s -X DELETE "$BASE/api/v1/conversations/$CONV_ID?mode=soft" -H "$AUTH")
check "软删 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "软删后 GET 1301" "1301" \
  "$(curl -s "$BASE/api/v1/conversations/$CONV_ID" -H "$AUTH" | jget '["code"]')"
ALIVE=$(psql "SELECT count(*) FROM conversation WHERE id=$CONV_ID AND deleted_at IS NULL")
check "软删后行还在（deleted_at 有值）" "0" "$ALIVE"
CONV2=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"title\":\"将被硬删\"}" | jget '["data"]["id"]')
curl -s -X DELETE "$BASE/api/v1/conversations/$CONV2?mode=hard" -H "$AUTH" >/dev/null
HARD=$(psql "SELECT count(*) FROM conversation WHERE id=$CONV2")
check "硬删后库里无行" "0" "$HARD"

echo "=== 18 额度与审计 ==="
psql "SELECT 'quota_used=' || used_amount || ' reserved=' || reserved_amount || ' available=' || available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'"
RESERVED=$(psql "SELECT reserved_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
check "无残留预扣（reserved=0）" "0" "$RESERVED"
USED=$(psql "SELECT used_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
check "确实扣了 token（used>0）" "True" "$([ "${USED:-0}" -gt 0 ] && echo True || echo False)"
psql "SELECT 'audit_chat=' || count(*) FROM audit_log WHERE tenant_id=$TID AND action = 'chat.send'"
psql "SELECT 'msg_rows=' || count(*) FROM message WHERE tenant_id=$TID"
psql "SELECT 'tx_rows=' || count(*) FROM quota_transaction WHERE tenant_id=$TID"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
exit $fail
