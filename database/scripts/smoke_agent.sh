#!/usr/bin/env bash
# Agent 与人格纵向切片冒烟（阶段 6 第 3 批）。
#
# 端口与 smoke_auth.sh 保持一致用 18099（18080 被本机另一个 Java 应用占用过）。
# 这个脚本自带账号准备：注册 → 直接用 SQL 置 email_verified → 登录拿 token，
# 这样它既能独立跑，也能在 smoke_auth.sh 之后跑（邮箱用时间戳生成，不冲突）。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_agent_smoke.log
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

# 清限流计数键：本轮会连打十几次 /agents，user.write 是 120/min，
# 但 agent 的读接口也是 600/min——不清的话连跑两轮就可能被挡，
# 表现为「业务全错」而实际是限流工作正常。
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
trap 'reset_agent_limit; kill $PID 2>/dev/null' EXIT

# agent_limit 是本脚本会临时改写的全局状态（第 31/32 节要把它抬到 3 才能并发造多个）。
# 上一轮若在中途被杀（超时、Ctrl-C、脚本自身 bug），库里会停在 3，本轮第 6 节
# 「已达上限应 1201」就直接失效，还会连带出「列表 1 条实际 2 条」等一串假失败。
# 所以开跑先归位，退出时再归位一次——宁可多跑两条 UPDATE，也不要留下串味的库。
reset_agent_limit() {
  docker exec diewei-postgres psql -U diewei -d diewei -q -c \
    "UPDATE subscription_plan SET agent_limit = 1 WHERE code = 'FREE'" >/dev/null 2>&1
}
reset_agent_limit

check() { # name expected actual
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}
# 从响应体取字段，取不到给空串（避免 python 抛异常把整个脚本带崩）
jget() { python3 -c "import sys,json;d=json.load(sys.stdin);print(d$1)" 2>/dev/null; }

echo "=== 0 健康检查 ==="
HEALTH=0
for i in $(seq 1 15); do
  HEALTH=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/actuator/health")
  [ "$HEALTH" = "200" ] && break
  sleep 1
done
check "actuator/health" 200 "$HEALTH"

echo "=== 1 准备账号 ==="
EMAIL="agent$(date +%s)@example.com"
PW="AgentPass123"
BODY=$(curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"Agent冒烟\",\"platform\":\"WEB\"}")
check "注册 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
docker exec diewei-postgres psql -U diewei -d diewei -c \
  "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null 2>&1
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"agentdevice0001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"

echo "=== 2 初始 Agent 列表应为空 ==="
BODY=$(curl -s "$BASE/api/v1/agents" -H "$AUTH")
check "列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "列表初始为 0 条" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "hasMore=false" "False" "$(echo "$BODY" | jget '["data"]["hasMore"]')"

echo "=== 3 无人格创建应 1206 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"空人格"}')
check "空人格 1206" "1206" "$(echo "$BODY" | jget '["code"]')"

echo "=== 4 名称超长应 1001（DTO 先拦） ==="
LONGNAME=$(python3 -c 'print("a"*40)')
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"name\":\"$LONGNAME\",\"identityText\":\"x\"}")
check "名称超长 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

echo "=== 5 创建 Agent（201） ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/agents" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"name":"小迭","identityText":"你是用户的长期伙伴，说话简洁。","personalityTraits":["沉稳","直接","好奇"],"greetingText":"又见面了。"}')
HTTP=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | head -n -1)
echo "$JSON"
check "创建返回 201" 201 "$HTTP"
check "创建 code=0" "0" "$(echo "$JSON" | jget '["code"]')"
AGENT_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "创建 has name" "小迭" "$(echo "$JSON" | jget '["data"]["name"]')"
check "创建 status=ACTIVE" "ACTIVE" "$(echo "$JSON" | jget '["data"]["status"]')"
check "创建 isDefault=true" "True" "$(echo "$JSON" | jget '["data"]["isDefault"]')"
check "创建 personaVersion=1" "1" "$(echo "$JSON" | jget '["data"]["personaVersion"]')"
# 默认 CHAT 模型来自 model_definition.is_default。
# **不写死模型 code**：种子里的 is_default 会被后续迁移改写（实测被本地网关那次
# 迁移从 deepseek-chat 换成了别的），写死会让「种子数据长什么样」变成隐藏的
# 测试前置条件，换个环境就红。这里改为从库读当前默认值再比对——
# 断言仍然是「建 Agent 时确实按默认模型写了 agent_model_config」，没有放松。
DEFAULT_MODEL=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT code FROM model_definition
    WHERE model_type = 'CHAT' AND is_default = TRUE AND status = 'ENABLED'
      AND is_platform = TRUE AND deleted_at IS NULL
    ORDER BY sort_order, id LIMIT 1" 2>/dev/null | tr -d '\r' | tr -d '[:space:]')
check "创建带默认模型" "$DEFAULT_MODEL" "$(echo "$JSON" | jget '["data"]["modelCode"]')"

echo "=== 6 已达上限再建应 1201（FRE agent_limit=1）==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"第二个","identityText":"另一个身份"}')
echo "$BODY"
check "超限 1201" "1201" "$(echo "$BODY" | jget '["code"]')"
check "1201 带 current" "1" "$(echo "$BODY" | jget '["data"]["current"]')"
check "1201 带 limit" "1" "$(echo "$BODY" | jget '["data"]["limit"]')"

echo "=== 7 列表有 1 条 ==="
BODY=$(curl -s "$BASE/api/v1/agents" -H "$AUTH")
check "列表 1 条" "1" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"

echo "=== 8 详情 ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH")
check "详情 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "详情 totalMessages=0" "0" "$(echo "$BODY" | jget '["data"]["totalMessages"]')"

echo "=== 9 越权：别人的 Agent 应 1202（用不存在的 id 模拟） ==="
BODY=$(curl -s "$BASE/api/v1/agents/99999999" -H "$AUTH")
check "不存在 1202" "1202" "$(echo "$BODY" | jget '["code"]')"

echo "=== 10 读人格 ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/persona" -H "$AUTH")
echo "$BODY"
check "人格 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "人格 versionNo=1" "1" "$(echo "$BODY" | jget '["data"]["versionNo"]')"
check "人格 traits 3 项" "3" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["personalityTraits"]))' 2>/dev/null)"
check "人格 greeting" "又见面了。" "$(echo "$BODY" | jget '["data"]["greetingText"]')"

echo "=== 11 改人格（乐观锁 v1）==="
BODY=$(curl -s -X PUT "$BASE/api/v1/agents/$AGENT_ID/persona" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"versionNo":1,"identityText":"你是用户的长期伙伴，说话简洁但不敷衍。","behaviorRules":["不编造事实","不确定时直说"]}')
echo "$BODY"
check "改人格 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "改人格 versionNo=2" "2" "$(echo "$BODY" | jget '["data"]["versionNo"]')"
check "改人格 isUserEdited=true" "True" "$(echo "$BODY" | jget '["data"]["isUserEdited"]')"
# 没传的字段必须保持原值（不是被清空）——这是合并语义的关键断言。
check "未传字段保留 traits" "3" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["personalityTraits"]))' 2>/dev/null)"
check "未传字段保留 greeting" "又见面了。" "$(echo "$BODY" | jget '["data"]["greetingText"]')"

echo "=== 12 用过期版本号改应 1204 ==="
BODY=$(curl -s -X PUT "$BASE/api/v1/agents/$AGENT_ID/persona" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"versionNo":1,"identityText":"基于旧版本覆盖"}')
echo "$BODY"
check "版本冲突 1204" "1204" "$(echo "$BODY" | jget '["code"]')"

echo "=== 13 版本列表（应有 v1 与 v2）==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/persona/versions" -H "$AUTH")
echo "$BODY" | head -c 900; echo
check "版本列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "版本条数=2" "2" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "最新版本在前 v2" "2" "$(echo "$BODY" | jget '["data"]["items"][0]["versionNo"]')"
check "v1 changeType=GUIDED" "GUIDED" "$(echo "$BODY" | jget '["data"]["items"][1]["changeType"]')"

echo "=== 14 分页 limit=1 应 hasMore=true 且有 nextCursor ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/persona/versions?limit=1" -H "$AUTH")
check "limit=1 条数=1" "1" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "limit=1 hasMore=true" "True" "$(echo "$BODY" | jget '["data"]["hasMore"]')"
check "limit=1 nextCursor=2" "2" "$(echo "$BODY" | jget '["data"]["nextCursor"]')"

echo "=== 15 回滚到 v1（生成 v3，历史不截断）==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/persona/versions/1/rollback" -H "$AUTH")
echo "$BODY"
check "回滚 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "回滚后 versionNo=3" "3" "$(echo "$BODY" | jget '["data"]["versionNo"]')"
check "回滚后内容恢复为 v1" "你是用户的长期伙伴，说话简洁。" "$(echo "$BODY" | jget '["data"]["identityText"]')"
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/persona/versions" -H "$AUTH")
check "回滚后历史共 3 版" "3" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"]))' 2>/dev/null)"
check "v3 changeType=ROLLBACK" "ROLLBACK" "$(echo "$BODY" | jget '["data"]["items"][0]["changeType"]')"

echo "=== 16 回滚到不存在的版本应 1004 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/persona/versions/99/rollback" -H "$AUTH")
check "回滚不存在版本 1004" "1004" "$(echo "$BODY" | jget '["code"]')"

echo "=== 17 成长档案：未对话应 1207 ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/growth" -H "$AUTH")
echo "$BODY"
check "未对话 1207" "1207" "$(echo "$BODY" | jget '["code"]')"

echo "=== 18 改基本信息 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"name":"小迭改","shortIntro":"长期伙伴"}')
echo "$BODY"
check "改基本信息 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "改后 name" "小迭改" "$(echo "$BODY" | jget '["data"]["name"]')"
check "改后 shortIntro" "长期伙伴" "$(echo "$BODY" | jget '["data"]["shortIntro"]')"

echo "=== 19 重名应撞唯一索引 → 需给出明确错误而非 500 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"name":"小迭改"}')
check "同名改回自己 code=0" "0" "$(echo "$BODY" | jget '["code"]')"

echo "=== 20 归档 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/archive" -H "$AUTH")
check "归档 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "归档后 status=ARCHIVED" "ARCHIVED" "$(echo "$BODY" | jget '["data"]["status"]')"
echo "=== 21 归档后改人格应 1203 ==="
BODY=$(curl -s -X PUT "$BASE/api/v1/agents/$AGENT_ID/persona" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"identityText":"归档后不该能改"}')
check "归档后改人格 1203" "1203" "$(echo "$BODY" | jget '["code"]')"
echo "=== 22 归档后仍可改名（不涉及对话能力） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"name":"归档后改名"}')
check "归档后改名 code=0" "0" "$(echo "$BODY" | jget '["code"]')"

echo "=== 23 归档腾出名额：此时可再建一个 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"第二个","identityText":"归档后新建的身份"}')
echo "$BODY"
check "归档后可再建 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
SECOND_ID=$(echo "$BODY" | jget '["data"]["id"]')
# 归档的那个不算「活跃」，所以新建的接过默认标记——这既是业务预期
# （用户打开 App 要有一个默认 Agent），也是 ux_agent_user_default 能容纳的行为：
# 插入前 AgentTx 会先清掉旧默认，否则归档行仍满足索引条件（它只有 status 变化，
# deleted_at 仍为 NULL），插入会撞唯一索引。
check "新 Agent 接过默认标记" "True" "$(echo "$BODY" | jget '["data"]["isDefault"]')"

echo "=== 24 恢复归档的 Agent：此时两个 ACTIVE，超上限应 1201 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/restore" -H "$AUTH")
echo "$BODY"
check "恢复超限 1201" "1201" "$(echo "$BODY" | jget '["code"]')"

echo "=== 25 删掉第二个再恢复第一个 ==="
BODY=$(curl -s -X DELETE "$BASE/api/v1/agents/$SECOND_ID" -H "$AUTH")
check "删除 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/restore" -H "$AUTH")
check "恢复成功 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "恢复后 status=ACTIVE" "ACTIVE" "$(echo "$BODY" | jget '["data"]["status"]')"

echo "=== 26 删除后查不到（1202）==="
BODY=$(curl -s "$BASE/api/v1/agents/$SECOND_ID" -H "$AUTH")
check "已删 Agent 1202" "1202" "$(echo "$BODY" | jget '["code"]')"

echo "=== 27 未登录访问应 401 ==="
check "未登录取列表" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/agents")"

echo "=== 28 落库核对 ==="
docker exec diewei-postgres psql -U diewei -d diewei -t -c \
  "SELECT 'agent_rows=' || count(*) FROM agent WHERE user_id = (SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL'))"
docker exec diewei-postgres psql -U diewei -d diewei -t -c \
  "SELECT 'persona_versions=' || count(*) FROM agent_persona_version WHERE agent_id = $AGENT_ID"
docker exec diewei-postgres psql -U diewei -d diewei -t -c \
  "SELECT 'model_configs=' || count(*) FROM agent_model_config WHERE agent_id = $AGENT_ID"
docker exec diewei-postgres psql -U diewei -d diewei -t -c \
  "SELECT 'growth_rows=' || count(*) FROM agent_growth_profile WHERE agent_id = $AGENT_ID"
docker exec diewei-postgres psql -U diewei -d diewei -t -c \
  "SELECT 'settings_rows=' || count(*) FROM agent_setting WHERE agent_id = $AGENT_ID"

echo "=== 29 头像 mediaId 必须指向本租户本用户的可用图片（遗留⑤） ==="
# 用一个几乎不可能存在的 id：不校验的实现在这里返回 200，落库成功，
# 而用户要到 App 取图时才发现 404——这正是被修掉的那个缺陷。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"avatarMediaId":999999999}')
echo "$BODY"
check "不存在的头像 1801" "1801" "$(echo "$BODY" | jget '["code"]')"
# 显式传 null 表示清空，不需要媒体存在性校验，必须成功。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"avatarMediaId":null}')
check "清空头像 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
# 造一张真实的图片资产，再设上去应当成功。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO media_asset (tenant_id, user_id, media_type, bucket, object_key, file_name, mime_type, file_size, source, status)
   SELECT u.tenant_id, u.id, 'IMAGE', 'diewei-media', 'avatar/' || u.id || '.png', 'a.png', 'image/png', 1024, 'UPLOAD', 'READY'
     FROM app_user u WHERE u.email_normalized = lower('$EMAIL')" >/dev/null 2>&1
MEDIA_ID=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT m.id FROM media_asset m JOIN app_user u ON u.id = m.user_id AND u.tenant_id = m.tenant_id
    WHERE u.email_normalized = lower('$EMAIL') ORDER BY m.id DESC LIMIT 1" 2>/dev/null | tr -d '[:space:]')
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$AGENT_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"avatarMediaId\":$MEDIA_ID}")
check "真实头像 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "头像回填 avatarUrl" "/api/v1/media/$MEDIA_ID" "$(echo "$BODY" | jget '["data"]["avatarUrl"]')"

echo "=== 30 成长档案从源表实时聚合（遗留④⑥） ==="
# 造 2 条已完成的助手消息、2 条生效记忆（其中一条被强化 7 次）。
# 这三个计数在 V2 的 agent_growth_profile 里有列，但 V5 没有触发器、
# 应用层也没有写入方——旧实现下这里永远返回 1207。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO conversation (tenant_id, user_id, agent_id, title, message_count, last_seq)
   SELECT a.tenant_id, a.user_id, a.id, '成长冒烟', 2, 2 FROM agent a WHERE a.id = $AGENT_ID" >/dev/null 2>&1
CONV_ID=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT id FROM conversation WHERE agent_id = $AGENT_ID ORDER BY id DESC LIMIT 1" 2>/dev/null | tr -d '[:space:]')
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO message (tenant_id, conversation_id, agent_id, seq, role, status, content)
   SELECT a.tenant_id, $CONV_ID, a.id, s.seq, 'ASSISTANT', 'COMPLETED', '好的'
     FROM agent a, (VALUES (1::bigint),(2::bigint)) AS s(seq) WHERE a.id = $AGENT_ID" >/dev/null 2>&1
# 再插一条 FAILED 的助手消息：它不该被算进交互轮次。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO message (tenant_id, conversation_id, agent_id, seq, role, status, content)
   SELECT a.tenant_id, $CONV_ID, a.id, 3, 'ASSISTANT', 'FAILED', NULL FROM agent a WHERE a.id = $AGENT_ID" >/dev/null 2>&1
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, reinforce_count, fact_status)
   SELECT a.tenant_id, a.id, 'PREFERENCE', '作息', '习惯晚睡', 7, 'ACTIVE' FROM agent a WHERE a.id = $AGENT_ID" >/dev/null 2>&1
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, reinforce_count, fact_status)
   SELECT a.tenant_id, a.id, 'IMPORTANT_FACT', '职业', '后端工程师', 3, 'ACTIVE' FROM agent a WHERE a.id = $AGENT_ID" >/dev/null 2>&1
# 一条已过期的记忆：不该被算进 memoryCount，也不该出现在话题里。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, reinforce_count, fact_status)
   SELECT a.tenant_id, a.id, 'GOAL', '旧目标', '学吉他', 99, 'EXPIRED' FROM agent a WHERE a.id = $AGENT_ID" >/dev/null 2>&1
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/growth" -H "$AUTH")
echo "$BODY"
check "成长档案 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "interactionCount=2（FAILED 不计）" "2" "$(echo "$BODY" | jget '["data"]["interactionCount"]')"
check "memoryCount=2（EXPIRED 不计）" "2" "$(echo "$BODY" | jget '["data"]["memoryCount"]')"
check "knowledgeDocCount=0" "0" "$(echo "$BODY" | jget '["data"]["knowledgeDocCount"]')"
check "话题首位=作息（权重最高）" "作息" "$(echo "$BODY" | jget '["data"]["familiarTopics"][0]')"
check "话题共 2 个" "2" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["familiarTopics"]))' 2>/dev/null)"
# 成长档案不该出现游戏化字段（C6 品牌红线）。
check "无等级字段" "" "$(echo "$BODY" | jget '["data"].get("level","")')"

echo "=== 31 并发创建不突破 agent_limit（遗留②） ==="
# 这是唯一能真正验证 advisory lock 的用例：单线程串行永远测不出窗口。
# 把 FREE 的上限临时抬到 3，并发打 8 个创建请求，断言恰好成功 3 个。
# 旧实现下 countActive 与 insert 之间是敞口，结果会是 3~8 之间的随机值。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 3 WHERE code = 'FREE'" >/dev/null 2>&1
# 建一个干净的并发测试账号，避免与本用例前面的 Agent 混在一起。
CEMAIL="conc$(date +%s)@example.com"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$CEMAIL\",\"password\":\"$PW\",\"displayName\":\"并发冒烟\",\"platform\":\"WEB\"}" >/dev/null
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$CEMAIL')" >/dev/null 2>&1
CBODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$CEMAIL\",\"password\":\"$PW\",\"deviceId\":\"concdevice0001\",\"platform\":\"WEB\"}")
CACC=$(echo "$CBODY" | jget '["data"]["accessToken"]')
CAUTH="Authorization: Bearer $CACC"
# 8 个并发请求同时发出，各自写不同的 name（否则会先撞 name 唯一索引，
# 测到的就不是名额竞态了）。
# 每个 curl 都必须带 -m 超时：清空头像那条 500 曾把连接挂住，导致
# 裸 `wait` 永远不返回、整个冒烟卡死（实测过一次）。
rm -f /tmp/_conc_*.out
CONC_PIDS=""
for i in $(seq 1 8); do
  curl -s -m 20 -X POST "$BASE/api/v1/agents" -H "$CAUTH" -H 'Content-Type: application/json' \
    -d "{\"name\":\"并发$i\",\"identityText\":\"并发测试\"}" -o "/tmp/_conc_$i.out" &
  CONC_PIDS="$CONC_PIDS $!"
done
for p in $CONC_PIDS; do wait "$p"; done
CREATED=$(grep -l '"code":"0"' /tmp/_conc_*.out 2>/dev/null | wc -l | tr -d '[:space:]')
LIMITED=$(grep -l '"code":"1201"' /tmp/_conc_*.out 2>/dev/null | wc -l | tr -d '[:space:]')
check "并发 8 个恰好建成 3 个" "3" "$CREATED"
check "其余 5 个被 1201 拦住" "5" "$LIMITED"
DB_ACTIVE=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT count(*) FROM agent a JOIN app_user u ON u.id = a.user_id AND u.tenant_id = a.tenant_id
    WHERE u.email_normalized = lower('$CEMAIL') AND a.status = 'ACTIVE' AND a.deleted_at IS NULL" 2>/dev/null | tr -d '[:space:]')
check "库里 ACTIVE 恰好 3 个" "3" "$DB_ACTIVE"
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 1 WHERE code = 'FREE'" >/dev/null 2>&1

echo "=== 32 同名创建应 1205 而不是 500（遗留③） ==="
# 第 31 节那 8 个并发请求里哪 3 个成功是**不确定**的（由锁的获取顺序决定），
# 所以这里不能写死 name='并发2'——实测踩过：那三个恰好是 1/3/6，写死的名字
# 查出来是空串，URL 变成 /api/v1/agents/，服务端回 1004，看起来像业务 bug。
# 改为从库里取「实际建成的那两个」，名字由数据决定。
NAMES=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT a.id || '|' || a.name FROM agent a JOIN app_user u ON u.id = a.user_id AND u.tenant_id = a.tenant_id
    WHERE u.email_normalized = lower('$CEMAIL') AND a.status = 'ACTIVE' AND a.deleted_at IS NULL
    ORDER BY a.id LIMIT 2" 2>/dev/null | tr -d '\r')
KEEP_ID=$(echo "$NAMES" | sed -n '1p' | cut -d'|' -f1 | tr -d '[:space:]')
KEEP_NAME=$(echo "$NAMES" | sed -n '1p' | cut -d'|' -f2- | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
RENAME_ID=$(echo "$NAMES" | sed -n '2p' | cut -d'|' -f1 | tr -d '[:space:]')
check "并发测试账号有 2 个可用 Agent" "2" "$(echo "$NAMES" | grep -c '|')"
# 腾出名额：第 31 节已经用满 3 个 ACTIVE，上限若还是 3，同名创建会先被
# 1201 拦下——那是「名额」而不是「重名」，测不到 1205。所以抬到 4。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 4 WHERE code = 'FREE'" >/dev/null 2>&1
BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$CAUTH" -H 'Content-Type: application/json' \
  -d "{\"name\":\"$KEEP_NAME\",\"identityText\":\"重名测试\"}")
echo "$BODY"
check "同名创建 1205" "1205" "$(echo "$BODY" | jget '["code"]')"
check "同名创建不是 500" "" "$(echo "$BODY" | jget '["code"]' | grep -E '^(500|1099)$')"
# 改名撞同名同样要 1205（改名走的是另一条 SQL：updateProfile）。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$RENAME_ID" -H "$CAUTH" -H 'Content-Type: application/json' \
  -d "{\"name\":\"$KEEP_NAME\"}")
echo "$BODY"
check "改名撞同名 1205" "1205" "$(echo "$BODY" | jget '["code"]')"
# 顺带把「改名成自己的原名」验掉：不能因为撞到自己而误报 1205。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$KEEP_ID" -H "$CAUTH" -H 'Content-Type: application/json' \
  -d "{\"name\":\"$KEEP_NAME\"}")
check "改成自己原名应成功" "0" "$(echo "$BODY" | jget '["code"]')"
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 1 WHERE code = 'FREE'" >/dev/null 2>&1

echo
echo "=== 33 Agent 运行参数（agent_setting 7 个可调项） ==="
# 用第 32 节留下的那个 Agent（KEEP_ID 是「改回自己原名成功」的那个）。
# 先把它抬成唯一 ACTIVE 以免名额干扰后面的归档测试。
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 10 WHERE code = 'FREE'" >/dev/null 2>&1
SID="$KEEP_ID"
check "设置测试有可用 Agent" "1" "$(echo "$SID" | grep -cE '^[0-9]+$')"

BODY=$(curl -s "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH")
echo "$BODY"
check "读设置 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
# 默认值必须与 AgentSetting 实体里的三个常量、库上的 DEFAULT 一致。
# 这三条一起看才能证明「默认行真的写进去了」而不是视图层编的。
# 注意：响应里写的是 0.70，但经过 python json.load 变成 float 0.7，
# 字符串比对会误报。这里用数值比较（|x-0.7| < 1e-9）。
TEMP_NUM=$(echo "$BODY" | python3 -c "import sys,json;d=json.load(sys.stdin);print(abs(d['data']['temperature']-0.7)<1e-9)" 2>/dev/null)
check "默认 temperature=0.70" "True" "$TEMP_NUM"
check "默认 maxOutputTokens=2048" "2048" "$(echo "$BODY" | jget '["data"]["maxOutputTokens"]')"
check "默认 historyMessageLimit=20" "20" "$(echo "$BODY" | jget '["data"]["historyMessageLimit"]')"
check "默认 memoryEnabled=true" "True" "$(echo "$BODY" | jget '["data"]["memoryEnabled"]')"
check "默认 knowledgeEnabled=true" "True" "$(echo "$BODY" | jget '["data"]["knowledgeEnabled"]')"
check "默认 autoTtsEnabled=false" "False" "$(echo "$BODY" | jget '["data"]["autoTtsEnabled"]')"

# --- 局部更新的核心断言：只改一项，其余必须原样保留 ---
# 这条是 PATCH 语义的命门。如果实现写成了「未传即重置为默认」，
# 下面 maxOutputTokens 会变回 2048 而 temperature 变 1.5，两条一起看才能抓住。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"temperature":1.5}')
echo "$BODY"
check "只改温度 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "温度改到 1.5" "1.5" "$(echo "$BODY" | jget '["data"]["temperature"]')"
check "未传的 maxOutputTokens 保持 2048" "2048" "$(echo "$BODY" | jget '["data"]["maxOutputTokens"]')"
check "未传的 historyMessageLimit 保持 20" "20" "$(echo "$BODY" | jget '["data"]["historyMessageLimit"]')"

BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"memoryEnabled":false,"autoTtsEnabled":true}')
check "改两个布尔 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "memoryEnabled=false" "False" "$(echo "$BODY" | jget '["data"]["memoryEnabled"]')"
check "autoTtsEnabled=true" "True" "$(echo "$BODY" | jget '["data"]["autoTtsEnabled"]')"
check "上一步的温度 1.5 仍在" "1.5" "$(echo "$BODY" | jget '["data"]["temperature"]')"

# --- extraPrompt 三态：不传=不改、传 null=清空、传值=覆盖 ---
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"extraPrompt":"回答一律用简体中文，不要用敬语。"}')
check "写附加提示 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "附加提示已写入" "回答一律用简体中文，不要用敬语。" \
  "$(echo "$BODY" | jget '["data"]["extraPrompt"]')"

# 显式传 null 清空。因为全局配置 default-property-inclusion=non_null，
# 清空后这个键会整个消失——所以只看 JSON 无法区分「清空了」和「没改」，
# 必须回库核对（下面 DB_PROMPT 那一行）。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"extraPrompt":null}')
check "清空附加提示 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "清空后 JSON 里没有 extraPrompt 键" "" "$(echo "$BODY" | jget '["data"]["extraPrompt"]')"
DB_PROMPT=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT coalesce(extra_prompt, '<NULL>') FROM agent_setting WHERE agent_id = $SID" 2>/dev/null | tr -d '\r' | tr -d '[:space:]')
check "库里 extra_prompt 已清成 NULL" "<NULL>" "$DB_PROMPT"

# --- 取值域：全部走 1001，不能落到库上的 CHECK 变成 500 ---
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"temperature":3}')
check "温度 3 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"temperature":-0.1}')
check "温度 -0.1 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"maxOutputTokens":10}')
check "maxOutputTokens=10 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"maxOutputTokens":32769}')
check "maxOutputTokens=32769 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"historyMessageLimit":0}')
check "historyMessageLimit=0 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"historyMessageLimit":201}')
check "historyMessageLimit=201 越界 1001" "1001" "$(echo "$BODY" | jget '["code"]')"
# 边界值必须放行（64 / 32768 / 1 / 200 是闭区间），否则就是「保守过头」。
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"historyMessageLimit":200}')
check "historyMessageLimit=200 边界放行" "0" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"maxOutputTokens":64}')
check "maxOutputTokens=64 边界放行" "0" "$(echo "$BODY" | jget '["code"]')"
LONG=$(python3 -c "print('a'*2001)")
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d "{\"extraPrompt\":\"$LONG\"}")
check "超出 2000 字的附加提示 1001" "1001" "$(echo "$BODY" | jget '["code"]')"

# --- 越权与归档 ---
BODY=$(curl -s "$BASE/api/v1/agents/999999/settings" -H "$CAUTH")
check "不存在的 Agent 读设置 1202" "1202" "$(echo "$BODY" | jget '["code"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/999999/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"temperature":1}')
check "不存在的 Agent 改设置 1202" "1202" "$(echo "$BODY" | jget '["code"]')"
curl -s -X POST "$BASE/api/v1/agents/$SID/archive" -H "$CAUTH" >/dev/null
BODY=$(curl -s -X PATCH "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH" \
  -H 'Content-Type: application/json' -d '{"temperature":1}')
check "归档后改设置 1203" "1203" "$(echo "$BODY" | jget '["code"]')"
# 归档状态下**读**必须仍然可用：用户要能看到「它归档前的配置是什么」。
BODY=$(curl -s "$BASE/api/v1/agents/$SID/settings" -H "$CAUTH")
check "归档后仍可读设置" "0" "$(echo "$BODY" | jget '["code"]')"
curl -s -X POST "$BASE/api/v1/agents/$SID/restore" -H "$CAUTH" >/dev/null

# --- 审计：配置变更必须留痕（AGENTS.md §9.6） ---
DB_AUDIT=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT count(*) FROM audit_log WHERE action = 'agent.setting.update' AND resource_id = $SID" 2>/dev/null | tr -d '\r' | tr -d '[:space:]')
check "审计表记到了设置变更" "1" "$([ "${DB_AUDIT:-0}" -ge 1 ] && echo 1 || echo 0)"
# 审计里**不能**出现用户写的正文，只记字段名（管理员默认读不到用户私人内容）
DB_AUDIT_BODY=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT count(*) FROM audit_log WHERE action = 'agent.setting.update' AND resource_id = $SID
     AND reason LIKE '%简体中文%'" 2>/dev/null | tr -d '\r' | tr -d '[:space:]')
check "审计不记附加提示的正文" "0" "$DB_AUDIT_BODY"

# --- 落库核对：API 报 1.5，库里就必须是 1.5 ---
# NUMERIC(3,2) 取出来是文本 "1.50"，而 API 的 BigDecimal 序列化成 1.5。
# 这正是第 4 批 5e.5 记过的「按字符串比是在测序列化位数」，改为数值比。
DB_TEMP=$(docker exec diewei-postgres psql -U diewei -d diewei -t -A -c \
  "SELECT (temperature = 1.50)::text FROM agent_setting WHERE agent_id = $SID" 2>/dev/null | tr -d '\r' | tr -d '[:space:]')
check "库里 temperature=1.5" "true" "$DB_TEMP"
docker exec diewei-postgres psql -U diewei -d diewei -q -c \
  "UPDATE subscription_plan SET agent_limit = 1 WHERE code = 'FREE'" >/dev/null 2>&1

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
exit $fail
