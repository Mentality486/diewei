#!/usr/bin/env bash
# 模型目录与 Agent 模型绑定冒烟（阶段 6 第 4 批，4 个端点）。
#
# 端口与 smoke_auth.sh / smoke_agent.sh 保持一致用 18099，自带账号准备：
# 注册 → SQL 置 email_verified → 登录，故可独立跑。
#
# 本脚本比前两批多一个动作：**直接往库里造一条带图片的消息**。
# 1605（会话含图片但所选模型无视觉）无法通过 API 触发——第 5 批才有消息接口，
# 而没有这条数据，「切到无视觉模型应 1605」就永远是句空话。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_model_smoke.log
cd /home/wangchong/projects/diewei/diewei-server || exit 1

# 等端口释放再起：门禁里 smoke_model.sh 与本脚本连着跑，共用 18099。
# 前一个脚本的 trap 发 SIGTERM 到应用真正释放监听套接字之间有一段窗口，
# 直接探测会误判为「端口被占用」而让整条门禁红——实测踩过。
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

export DIEWEI_DB_PASSWORD="$DB_PASSWORD"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"

# 清限流键：本脚本会连打二十几次读接口（user.read 600/min）与几次写接口
# （user.write 120/min）。不清的话连跑两轮就可能被挡，表现为「业务全错」。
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
# print 缺失键必须给 "None" 而不是空串：yml 里 default-property-inclusion=non_null，
# null 字段根本不出现在 JSON 里，直接 d["data"]["maxOutputTokens"] 会 KeyError 打印空行，
# 空行与「字段存在但为空」在断言里长得一样，等于测不出东西。
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try:
    print(d$1)
except (KeyError, IndexError, TypeError):
    print('None')
" 2>/dev/null; }
jlen() { python3 -c "import sys,json;print(len(json.load(sys.stdin)$1))" 2>/dev/null; }
# head -1 不是防御性写法而是必需的：psql -t -A -c 在 INSERT/UPDATE 后会额外打印
# 一行命令标签（如 "INSERT 0 1"），而 $( ) 会把两行都吃进去。少了它，
# "CONV_ID=3\nINSERT" 这种值拼进下一条 SQL 就是语法错误，表现为「插入静默失败」。
psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }

echo "=== 0 健康检查 ==="
HEALTH=0
for i in $(seq 1 15); do
  HEALTH=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/actuator/health")
  [ "$HEALTH" = "200" ] && break
  sleep 1
done
check "actuator/health" 200 "$HEALTH"

echo "=== 1 准备账号 ==="
EMAIL="model$(date +%s)@example.com"
PW="ModelPass123"
BODY=$(curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"模型冒烟\",\"platform\":\"WEB\"}")
check "注册 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"modeldevice001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"

echo "=== 2 未登录访问 /models 应 401 ==="
check "未登录取模型" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/models")"

echo "=== 3 模型目录：平台模型全在（含 V9 登记的本机网关模型） ==="
# 期望条数与默认模型都从库里算，不写死：V9 把本机网关的 3 个模型并进来以后
# 「5 个模型 / 默认 deepseek-chat」就不再成立，而失败信息看起来会像「模型目录坏了」。
EXPECT_TOTAL=$(docker exec -i diewei-postgres psql -U diewei -d diewei -t -A \
  -c "SELECT count(*) FROM model_definition WHERE is_platform AND status='ENABLED' AND deleted_at IS NULL" 2>/dev/null | head -1)
EXPECT_DEFAULT=$(docker exec -i diewei-postgres psql -U diewei -d diewei -t -A \
  -c "SELECT code FROM model_definition WHERE model_type='CHAT' AND is_default AND deleted_at IS NULL" 2>/dev/null | head -1)
BODY=$(curl -s "$BASE/api/v1/models" -H "$AUTH")
echo "$BODY" | head -c 1400; echo
check "目录 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "目录 $EXPECT_TOTAL 条" "$EXPECT_TOTAL" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "默认模型是 $EXPECT_DEFAULT" "$EXPECT_DEFAULT" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print([m["code"] for m in json.load(sys.stdin)["data"]["items"] if m["isDefault"]][0])' 2>/dev/null)"
# credentialMode：没有 BYOK Key 的用户，平台模型一律 PLATFORM。
check "无 Key 时是 PLATFORM" "PLATFORM" "$(echo "$BODY" | jget '["data"]["items"][0]["credentialMode"]')"
# providerCode 必须真的连上了 model_provider，不是 null。
check "providerCode 非空" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(bool(json.load(sys.stdin)["data"]["items"][0]["providerCode"]))' 2>/dev/null)"

echo "=== 4 能力名必须小写（契约示例是小写） ==="
CAPS=$(echo "$BODY" | python3 -c '
import sys,json
d=json.load(sys.stdin)
for m in d["data"]["items"]:
    if m["code"]=="gpt-4o-mini":
        print(",".join(sorted(c["capability"] for c in m["capabilities"])))
        break
' 2>/dev/null)
echo "gpt-4o-mini 能力=$CAPS"
check "能力含小写 vision" "True" "$(echo "$CAPS" | grep -q 'vision' && echo True || echo False)"
check "能力不含大写 VISION" "False" "$(echo "$CAPS" | grep -q 'VISION' && echo True || echo False)"

echo "=== 5 modelType 过滤 ==="
BODY=$(curl -s "$BASE/api/v1/models?modelType=EMBEDDING" -H "$AUTH")
check "EMBEDDING 过滤 1 条" "1" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "EMBEDDING 模型 code" "text-embedding-3-small" "$(echo "$BODY" | jget '["data"]["items"][0]["code"]')"
BODY=$(curl -s "$BASE/api/v1/models?modelType=IMAGE" -H "$AUTH")
# 库里没有 IMAGE/VISION 类型行：接受这个枚举值但要老实返回空，不能拿 CHAT 顶上。
check "IMAGE 过滤 0 条" "0" "$(echo "$BODY" | jlen '["data"]["items"]')"
BODY=$(curl -s "$BASE/api/v1/models?modelType=VIDEO" -H "$AUTH")
check "非法 modelType 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 6 建 Agent（带默认 CHAT 模型） ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"模型冒烟","identityText":"你是测试专用伙伴。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "建 Agent 默认模型=$EXPECT_DEFAULT" "$EXPECT_DEFAULT" "$(echo "$BODY" | jget '["data"]["modelCode"]')"

echo "=== 7 读绑定列表（建 Agent 时只写了 CHAT 一条） ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/model-configs" -H "$AUTH")
echo "$BODY"; echo
check "绑定 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "绑定 1 条" "1" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "绑定 purpose=CHAT" "CHAT" "$(echo "$BODY" | jget '["data"]["items"][0]["purpose"]')"
check "绑定 modelCode=$EXPECT_DEFAULT" "$EXPECT_DEFAULT" "$(echo "$BODY" | jget '["data"]["items"][0]["modelCode"]')"
check "绑定 credentialMode" "PLATFORM" "$(echo "$BODY" | jget '["data"]["items"][0]["credentialMode"]')"

echo "=== 8 越权：别人的 Agent 应 1202 ==="
BODY=$(curl -s "$BASE/api/v1/agents/99999999/model-configs" -H "$AUTH")
check "越权绑定 1202" "1202" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/99999999/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini"}')
check "越权切模型 1202" "1202" "$(echo "$BODY" | jget '["code"]')"

echo "=== 9 配辅助用途 EMBEDDING ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/EMBEDDING" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"text-embedding-3-small"}')
echo "$BODY"; echo
check "配 EMBEDDING code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "EMBEDDING modelCode" "text-embedding-3-small" "$(echo "$BODY" | jget '["data"]["modelCode"]')"
check "EMBEDDING purpose" "EMBEDDING" "$(echo "$BODY" | jget '["data"]["purpose"]')"
# 关键：响应里 maxOutputTokens/fallbackModelId 必须来自库（为 null），
# 而不是被 upsert 顺手清空后回显一个假值。
check "未传字段回读为 null（不是被清空）" "None" "$(echo "$BODY" | jget '["data"]["maxOutputTokens"]')"

echo "=== 10 重复配同一用途覆盖（幂等 upsert，仍 1 条） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/EMBEDDING" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"text-embedding-3-small","temperature":0.3}')
check "重复配 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
# 数值比较而非字符串比较：库里是 NUMERIC(3,2)，出口 BigDecimal 原样带两位（0.30），
# 而 python 的 json 会解析成 float 0.3。按字符串比就是在测「序列化位数」，不是测值。
check "temperature 落库回读" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(abs(json.load(sys.stdin)["data"]["temperature"]-0.30)<1e-9)' 2>/dev/null)"
ROWS=$(psql "SELECT count(*) FROM agent_model_config WHERE agent_id = $AGENT_ID AND purpose = 'EMBEDDING' AND deleted_at IS NULL" | tr -d ' ')
check "EMBEDDING 仍只有 1 行" "1" "$ROWS"

echo "=== 11 类型不匹配应 1604（EMBEDDING 用途配 CHAT 模型） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/EMBEDDING" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"deepseek-chat"}')
check "类型不匹配 1604" "1604" "$(echo "$BODY" | jget '["code"]')"

echo "=== 12 CHAT 不能在 model-configs 里改 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/CHAT" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini"}')
echo "$BODY"; echo
check "CHAT 走错入口 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 13 非法 purpose 应 1001 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/VIDEO" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini"}')
check "非法 purpose 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 14 切换对话模型到 gpt-4o-mini（有视觉、历史无图） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini"}')
echo "$BODY"; echo
check "切模型 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "切模型 modelCode" "gpt-4o-mini" "$(echo "$BODY" | jget '["data"]["modelCode"]')"
check "effectiveFrom=NEXT_MESSAGE" "NEXT_MESSAGE" "$(echo "$BODY" | jget '["data"]["effectiveFrom"]')"
check "contextWindow=128000" "128000" "$(echo "$BODY" | jget '["data"]["contextWindow"]')"
check "capabilities 必填且非空" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["capabilities"])>0)' 2>/dev/null)"
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH")
check "Agent 详情 modelCode 已更新" "gpt-4o-mini" "$(echo "$BODY" | jget '["data"]["modelCode"]')"

echo "=== 15 切到不存在的模型应 1604 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"no-such-model"}')
check "不存在模型 1604" "1604" "$(echo "$BODY" | jget '["code"]')"

echo "=== 16 用 EMBEDDING 模型当对话模型应 1604（类型不匹配） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"text-embedding-3-small"}')
check "类型不匹配 1604" "1604" "$(echo "$BODY" | jget '["code"]')"

echo "=== 17 BYOK 不带 Key 应 1001 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini","credentialMode":"BYOK"}')
echo "$BODY"; echo
check "BYOK 缺 key 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 18 BYOK 带不存在的 Key 应 1609（不泄露存在性） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"modelCode":"gpt-4o-mini","credentialMode":"BYOK","userApiKeyId":99999999}')
check "BYOK 无此 key 1609" "1609" "$(echo "$BODY" | jget '["code"]')"

echo "=== 19 temperature 越界应 1001（DTO 先拦） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini","temperature":3}')
check "temperature=3 → 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 20 造一条带图片的消息（1605 的前置数据，第 5 批前只能直插库） ==="
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')
CONV_ID=$(psql "INSERT INTO conversation (tenant_id, user_id, agent_id, title, last_seq, message_count) VALUES ($TID, $UID_, $AGENT_ID, '带图会话', 1, 1) RETURNING id" | tr -d ' ')
MSG_ID=$(psql "INSERT INTO message (tenant_id, conversation_id, agent_id, seq, role, status, content) VALUES ($TID, $CONV_ID, $AGENT_ID, 1, 'USER', 'COMPLETED', '看图') RETURNING id" | tr -d ' ')
psql "INSERT INTO message_part (tenant_id, message_id, part_index, part_type, media_id) VALUES ($TID, $MSG_ID, 0, 'IMAGE', 1)" >/dev/null
IMG_PARTS=$(psql "SELECT count(*) FROM message_part p JOIN message m ON m.id = p.message_id AND m.tenant_id = p.tenant_id WHERE m.agent_id = $AGENT_ID AND p.part_type = 'IMAGE'" | tr -d ' ')
check "图片消息已落库" "1" "$IMG_PARTS"

echo "=== 21 有图后切到无视觉模型应 1605 ==="
# deepseek-reasoner 的能力矩阵里没有 VISION 行 → 未登记即 NONE（fail-closed）。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"deepseek-reasoner"}')
echo "$BODY"; echo
check "无视觉+有图 1605" "1605" "$(echo "$BODY" | jget '["code"]')"
check "1605 带可用视觉模型" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;d=json.load(sys.stdin)["data"];print("gpt-4o-mini" in d["availableVisionModels"])' 2>/dev/null)"
check "1605 后模型未变" "gpt-4o-mini" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" | jget '["data"]["modelCode"]')"

echo "=== 22 有图但切到有视觉模型应成功（claude-sonnet-4） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"claude-sonnet-4"}')
check "有视觉可切 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "切后 modelCode" "claude-sonnet-4" "$(echo "$BODY" | jget '["data"]["modelCode"]')"

echo "=== 23 归档后切模型应 1203（对话模型入口判归档） ==="
curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/archive" -H "$AUTH" >/dev/null
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"gpt-4o-mini"}')
check "归档切模型 1203" "1203" "$(echo "$BODY" | jget '["code"]')"
echo "=== 24 归档后仍可配辅助用途（契约未列 1203） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID/model-configs/SUMMARY" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"modelCode":"deepseek-chat"}')
check "归档配 SUMMARY code=0" "0" "$(echo "$BODY" | jget '["code"]')"

echo "=== 25 绑定列表已含 3 个用途 ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/model-configs" -H "$AUTH")
check "绑定 3 条" "3" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "含 CHAT" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(any(i["purpose"]=="CHAT" for i in json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "含 EMBEDDING" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(any(i["purpose"]=="EMBEDDING" for i in json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "含 SUMMARY" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(any(i["purpose"]=="SUMMARY" for i in json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"

echo "=== 26 落库核对 ==="
psql "SELECT 'model_config_rows=' || count(*) FROM agent_model_config WHERE agent_id = $AGENT_ID AND deleted_at IS NULL"
psql "SELECT 'chat_model=' || d.code FROM agent_model_config c JOIN model_definition d ON d.id = c.model_id WHERE c.agent_id = $AGENT_ID AND c.purpose = 'CHAT' AND c.deleted_at IS NULL"
psql "SELECT 'audit_model=' || count(*) FROM audit_log WHERE action LIKE 'agent.model%'"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
exit $fail
