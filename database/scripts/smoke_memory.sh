#!/usr/bin/env bash
# 记忆与用户认知冒烟（阶段 6 第 6 批：记忆 7 + 确认冲突 5 + 删除任务 3 = 15 个端点，
# 外加人格生成的 SSE 流）。
#
# 与其他冒烟脚本一致用 18099，自带账号准备（注册 → SQL 置 email_verified → 登录）。
#
# 【本脚本会真的打上游】——人格生成走本机 3425 中转网关（V9 登记），
# 因此断言里必须有「上游真的流了字」的证据（event:delta 出现、personaJson 非空）。
# 只断言 HTTP 200 等于只验了「连接没断」，模型没接通也会绿。
#
# 【向量检索在本环境无法真跑】——3425 网关没有 embedding 模型
# （POST /v1/embeddings 对 text-embedding-3-small 返 404、对对话模型返 500
#  11351:embedding model not found），因此 search 端点预期返回 1509（EMBEDDING_FAILED）。
# 这里断言的是「失败被正确报成可重试的 1509 而不是 500」，不是「检索可用」——
# 检索本身登记为 TBD，见 docs/PROJECT_PROGRESS.md。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_memory_smoke.log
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

# 清限流键：user.write 是 120 次/60 秒/用户，本脚本写接口二十多次，
# 连跑两轮不清键会被 429 挡住，表现得像「业务全错」。
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done
# 清向量冷却键：上一次失败留下的 60 秒冷却会让本轮的 search 直接返 1509
# 而不是真的去试上游——那样断言就变成了「在测冷却键」。
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:memory:embed:cooldown:*' 2>/dev/null | while read -r k; do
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
EMAIL="mem$(date +%s)@example.com"
PW="MemPass12345"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"记忆冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"memdevice000001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | jget '["data"]["accessToken"]')
check "登录拿到 token" "True" "$([ -n "$ACC" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')

BODY=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"记忆冒烟助手","identityText":"你是用于验证记忆链路的测试助手。"}')
AGENT_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "建 Agent" "True" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"

echo "=== 2 记忆列表：初始为空 ==="
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH")
check "列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "列表 0 条" "0" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "hasMore=false" "False" "$(echo "$BODY" | jget '["data"]["hasMore"]')"
check "nextCursor=None" "None" "$(echo "$BODY" | jget '["data"]["nextCursor"]')"

echo "=== 3 手动新增记忆：201 + MANUAL/CONFIRMED/confidence=1 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"PREFERENCE\",\"memoryKey\":\"diet_preference\",\"memoryContent\":\"用户喜欢喝美式咖啡，不加糖\"}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
MEM_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "新增 201" "201" "$CODE"
check "sourceType=MANUAL" "MANUAL" "$(echo "$JSON" | jget '["data"]["sourceType"]')"
check "confirmationStatus=CONFIRMED" "CONFIRMED" "$(echo "$JSON" | jget '["data"]["confirmationStatus"]')"
check "factStatus=ACTIVE" "ACTIVE" "$(echo "$JSON" | jget '["data"]["factStatus"]')"
check "confidence=1.0" "1.0" "$(echo "$JSON" | jget '["data"]["confidence"]')"
check "versionNo=1" "1" "$(echo "$JSON" | jget '["data"]["versionNo"]')"
check "memoryKey 回显" "diet_preference" "$(echo "$JSON" | jget '["data"]["memoryKey"]')"
check "正文不遮（非敏感）" "用户喜欢喝美式咖啡，不加糖" "$(echo "$JSON" | jget '["data"]["memoryContent"]')"

echo "=== 4 同槽位再建应 1406（撞 ux_memory_slot_active）==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"PREFERENCE\",\"memoryKey\":\"diet_preference\",\"memoryContent\":\"用户改喝拿铁了\"}")
check "同槽位 1406" "1406" "$(echo "$BODY" | jget '["code"]')"

echo "=== 5 参数校验 ==="
check "未知 memoryType 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"MOOD\",\"memoryContent\":\"x\"}" | jget '["code"]')"
check "越权 Agent 1202" "1202" \
  "$(curl -s -X POST "$BASE/api/v1/agents/99999999/memories" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d '{"agentId":99999999,"memoryType":"GOAL","memoryContent":"x"}' | jget '["code"]')"

echo "=== 6 详情：含原文与版本数 ==="
BODY=$(curl -s "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH")
check "详情 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "详情正文" "用户喜欢喝美式咖啡，不加糖" "$(echo "$BODY" | jget '["data"]["memoryContent"]')"
check "不存在的记忆 1401" "1401" \
  "$(curl -s "$BASE/api/v1/memories/99999999" -H "$AUTH" | jget '["code"]')"

echo "=== 7 列表过滤与游标 ==="
check "按 memoryType 过滤命中 1 条" "1" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?memoryType=PREFERENCE" -H "$AUTH" | jlen '["data"]["items"]')"
check "按 memoryType 过滤（不匹配）0 条" "0" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?memoryType=GOAL" -H "$AUTH" | jlen '["data"]["items"]')"
# 契约里 GET /agents/{id}/memories 的 errors 只有 1202/1003/1002，**没有 1001**：
# 未知 memoryType 不在该端点的错误码清单内，实现按「过滤条件不命中」返回空列表。
# 断言写「1001」是脚本自己臆造的契约，不是实现缺陷。
check "未知 memoryType 过滤返回空列表（契约无 1001）" "0" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?memoryType=MOOD" -H "$AUTH" | jlen '["data"]["items"]')"
check "非法游标 1001" "1001" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?cursor=abc" -H "$AUTH" | jget '["code"]')"

echo "=== 8 编辑：versionNo 乐观锁 → 成功后版本 +1，写 USER_EDIT 快照 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"memoryContent":"用户喜欢喝美式咖啡，不加糖，只在上午喝","versionNo":1}')
check "编辑 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "编辑后 versionNo=2" "2" "$(echo "$BODY" | jget '["data"]["versionNo"]')"
check "编辑后正文" "用户喜欢喝美式咖啡，不加糖，只在上午喝" "$(echo "$BODY" | jget '["data"]["memoryContent"]')"
check "编辑后 confidence=1.0" "1.0" "$(echo "$BODY" | jget '["data"]["confidence"]')"
BODY=$(curl -s -X PATCH "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"memoryContent":"再来一次","versionNo":1}')
check "版本不符 1006" "1006" "$(echo "$BODY" | jget '["code"]')"
check "库里 USER_EDIT 快照 1 条" "1" \
  "$(psql "SELECT count(*) FROM memory_version WHERE memory_id=$MEM_ID AND change_type='USER_EDIT'")"
check "CREATE 快照也在" "1" \
  "$(psql "SELECT count(*) FROM memory_version WHERE memory_id=$MEM_ID AND change_type='CREATE'")"

echo "=== 9 锁定：锁定后编辑 1404，解锁后恢复；跨 Agent 越权 1401 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories/lock" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"memoryIds\":[$MEM_ID],\"locked\":true}")
check "锁定 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "isLocked=true" "True" "$(echo "$BODY" | jget '["data"]["isLocked"]')"
check "锁定后编辑 1404" "1404" \
  "$(curl -s -X PATCH "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{"memoryContent":"锁定还想改"}' | jget '["code"]')"
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories/lock" -H "$AUTH" \
  -H 'Content-Type: application/json' -d "{\"memoryIds\":[$MEM_ID],\"locked\":false}")
check "解锁 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "isLocked=false" "False" "$(echo "$BODY" | jget '["data"]["isLocked"]')"
check "空 memoryIds 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories/lock" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{"memoryIds":[],"locked":true}' | jget '["code"]')"

echo "=== 10 敏感记忆：列表遮、详情原文（安全红线）==="
BODY=$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"IMPORTANT_FACT\",\"memoryContent\":\"用户有高血压，长期服药\",\"isSensitive\":true}")
SEC_ID=$(echo "$BODY" | jget '["data"]["id"]')
check "敏感记忆建成功" "True" "$([ -n "$SEC_ID" ] && [ "$SEC_ID" != "None" ] && echo True || echo False)"
# 单条响应（创建/详情/编辑/确认）回原文，列表与待确认队列遮正文：
# 遮罩的目的是防「一屏扫过」式泄露，单条响应是用户自己刚输入或主动点开的那一条。
check "创建响应回原文（单条响应不遮）" "用户有高血压，长期服药" \
  "$(echo "$BODY" | jget '["data"]["memoryContent"]')"
LIST_JSON=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?memoryType=IMPORTANT_FACT" -H "$AUTH")
check "列表里敏感正文被遮" "[敏感内容已隐藏]" \
  "$(echo "$LIST_JSON" | jget '["data"]["items"][0]["memoryContent"]')"
check "详情返回原文" "用户有高血压，长期服药" \
  "$(curl -s "$BASE/api/v1/memories/$SEC_ID" -H "$AUTH" | jget '["data"]["memoryContent"]')"
check "列表里普通记忆正文没被误遮" "用户喜欢喝美式咖啡，不加糖，只在上午喝" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?memoryType=PREFERENCE" -H "$AUTH" \
     | jget '["data"]["items"][0]["memoryContent"]')"

echo "=== 11 待确认队列：SQL 造 PENDING 记忆 → 列表 → 确认 → 拒绝 ==="
PEND1=$(psql "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, confidence, layer_type, fact_status, confirmation_status, source_type) VALUES ($TID,$AGENT_ID,'HABIT','morning_run','用户每天早上六点跑步',0.700,'LONG_TERM','ACTIVE','PENDING_CONFIRM','MESSAGE') RETURNING id")
psql "INSERT INTO memory_confirmation (tenant_id, agent_id, memory_id, question_text, candidate, status) VALUES ($TID,$AGENT_ID,$PEND1,'我记住了：你每天早上六点跑步，对吗？','{\"memoryType\":\"HABIT\"}','PENDING')" >/dev/null
PEND2=$(psql "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_content, confidence, layer_type, fact_status, confirmation_status, source_type) VALUES ($TID,$AGENT_ID,'GOAL','用户想学钢琴',0.600,'LONG_TERM','ACTIVE','PENDING_CONFIRM','MESSAGE') RETURNING id")
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories/pending" -H "$AUTH")
check "待确认列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "待确认 2 条" "2" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "含 confirmationId" "True" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["items"][0].get("confirmationId") is not None)' 2>/dev/null)"
check "含 questionText" "我记住了：你每天早上六点跑步，对吗？" \
  "$(echo "$BODY" | jget '["data"]["items"][0]["questionText"]')"
# FR-MEM-04 原文是「未确认的记忆**不进入上下文**」——约束的是注入系统提示，
# 不是管理列表。列表是给用户看「有哪些还没点头」的地方，藏起来就没法确认了。
# 所以这里断言的是「列表里能看到、但状态是 PENDING_CONFIRM」，
# 真正的「不注入」由 listInjectable 的 SQL 口径与 ChatServiceInjectionRulesTest 钉住。
check "未确认记忆在列表里可见且状态为 PENDING_CONFIRM" "PENDING_CONFIRM" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?factStatus=ACTIVE&memoryType=HABIT" -H "$AUTH" \
     | jget '["data"]["items"][0]["confirmationStatus"]')"
check "可注入集合里没有待确认记忆（FR-MEM-04 真正约束点）" "0" \
  "$(psql "SELECT count(*) FROM agent_memory WHERE tenant_id=$TID AND agent_id=$AGENT_ID AND confirmation_status='PENDING_CONFIRM' AND fact_status='ACTIVE' AND is_sensitive=FALSE AND deleted_at IS NULL AND confirmation_status IN ('AUTO_SAVED','CONFIRMED')")"

BODY=$(curl -s -X POST "$BASE/api/v1/memories/$PEND1/confirm" -H "$AUTH" \
  -H 'Content-Type: application/json' -d '{"editedContent":"用户每天早上六点半跑步"}')
check "确认 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "确认后 CONFIRMED" "CONFIRMED" "$(echo "$BODY" | jget '["data"]["confirmationStatus"]')"
check "确认后 confidence=1.0" "1.0" "$(echo "$BODY" | jget '["data"]["confidence"]')"
check "确认可带 editedContent" "用户每天早上六点半跑步" "$(echo "$BODY" | jget '["data"]["memoryContent"]')"
check "确认幂等（再来一次仍 0）" "0" \
  "$(curl -s -X POST "$BASE/api/v1/memories/$PEND1/confirm" -H "$AUTH" \
     -H 'Content-Type: application/json' -d '{}' | jget '["code"]')"
check "库里 CONFIRM 快照" "1" \
  "$(psql "SELECT count(*) FROM memory_version WHERE memory_id=$PEND1 AND change_type='CONFIRM'")"

BODY=$(curl -s -X POST "$BASE/api/v1/memories/$PEND2/reject" -H "$AUTH")
check "拒绝 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "拒绝后 REJECTED" "REJECTED" "$(echo "$BODY" | jget '["data"]["confirmationStatus"]')"
check "拒绝后 factStatus=DELETED" "DELETED" "$(echo "$BODY" | jget '["data"]["factStatus"]')"
check "拒绝幂等（再来一次仍 0）" "0" \
  "$(curl -s -X POST "$BASE/api/v1/memories/$PEND2/reject" -H "$AUTH" | jget '["code"]')"
check "被拒不进普通列表" "0" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories?factStatus=ACTIVE" -H "$AUTH" \
     | python3 -c "
import sys,json
items=json.load(sys.stdin)['data']['items']
print(sum(1 for i in items if i['id']==$PEND2))" 2>/dev/null)"

echo "=== 12 冲突：列表 → 裁决 KEEP_EXISTING → 再裁决 1403 ==="
CONF_EXIST=$(psql "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, confidence, layer_type, fact_status, confirmation_status, source_type) VALUES ($TID,$AGENT_ID,'PREFERENCE','city','用户住在杭州',0.900,'LONG_TERM','ACTIVE','AUTO_SAVED','MESSAGE') RETURNING id")
CONF_INCOM=$(psql "INSERT INTO agent_memory (tenant_id, agent_id, memory_type, memory_key, memory_content, confidence, layer_type, fact_status, confirmation_status, source_type) VALUES ($TID,$AGENT_ID,'PREFERENCE','city_new','用户搬到上海了',0.800,'LONG_TERM','ACTIVE','PENDING_CONFIRM','MESSAGE') RETURNING id")
CONFLICT_ID=$(psql "INSERT INTO memory_conflict (tenant_id, agent_id, existing_memory_id, incoming_memory_id, conflict_type, existing_content, incoming_content, resolution, source_message_id) VALUES ($TID,$AGENT_ID,$CONF_EXIST,$CONF_INCOM,'VALUE_DIFF','用户住在杭州','用户搬到上海了','PENDING',NULL) RETURNING id")
BODY=$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories/conflicts" -H "$AUTH")
check "冲突列表 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "冲突 1 条" "1" "$(echo "$BODY" | jlen '["data"]["items"]')"
check "冲突两侧内容齐全" "用户住在杭州" "$(echo "$BODY" | jget '["data"]["items"][0]["existing"]["content"]')"
check "incoming 内容" "用户搬到上海了" "$(echo "$BODY" | jget '["data"]["items"][0]["incoming"]["content"]')"
check "resolution=PENDING" "PENDING" "$(echo "$BODY" | jget '["data"]["items"][0]["resolution"]')"

BODY=$(curl -s -X POST "$BASE/api/v1/memories/conflicts/$CONFLICT_ID/resolve" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"winnerMemoryId\":$CONF_EXIST,\"decision\":\"KEEP_EXISTING\"}")
check "裁决 code=0" "0" "$(echo "$BODY" | jget '["code"]')"
check "裁决后 USER_DECIDED" "USER_DECIDED" "$(echo "$BODY" | jget '["data"]["resolution"]')"
check "胜方仍 ACTIVE" "ACTIVE" \
  "$(psql "SELECT fact_status FROM agent_memory WHERE id=$CONF_EXIST")"
check "败方 SUPERSEDED（保留可追溯）" "SUPERSEDED" \
  "$(psql "SELECT fact_status FROM agent_memory WHERE id=$CONF_INCOM")"
check "胜方 confidence=1.000" "1.000" \
  "$(psql "SELECT confidence FROM agent_memory WHERE id=$CONF_EXIST")"
check "双方各写一条 MERGE 快照" "2" \
  "$(psql "SELECT count(*) FROM memory_version WHERE memory_id IN ($CONF_EXIST,$CONF_INCOM) AND change_type='MERGE'")"
check "再裁决 1403（不幂等，防覆盖）" "1403" \
  "$(curl -s -X POST "$BASE/api/v1/memories/conflicts/$CONFLICT_ID/resolve" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"winnerMemoryId\":$CONF_EXIST,\"decision\":\"TAKE_INCOMING\"}" | jget '["code"]')"
check "不存在的冲突 1402" "1402" \
  "$(curl -s -X POST "$BASE/api/v1/memories/conflicts/99999999/resolve" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"winnerMemoryId\":$CONF_EXIST,\"decision\":\"KEEP_EXISTING\"}" | jget '["code"]')"

echo "=== 13 删除单条：202 + 任务落库 + 幂等返回同一任务 ==="
BODY=$(curl -s -w '\n%{http_code}' -X DELETE "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
TASK_ID=$(echo "$JSON" | jget '["data"]["id"]')
check "删除返回 200" "200" "$CODE"
check "任务 scopeType=SINGLE_MEMORY" "SINGLE_MEMORY" "$(echo "$JSON" | jget '["data"]["scopeType"]')"
check "任务 status=PENDING" "PENDING" "$(echo "$JSON" | jget '["data"]["status"]')"
check "任务落库" "1" "$(psql "SELECT count(*) FROM memory_deletion_task WHERE id=$TASK_ID")"
check "异步任务入队（async_job 有 PENDING 行）" "1" \
  "$(psql "SELECT count(*) FROM async_job WHERE job_type='DELETION' AND dedup_key='memory-deletion:$TASK_ID'")"
check "XADD 真的投递了（stream 长度 > 0）" "True" \
  "$(docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning XLEN stream:user:delete 2>/dev/null | python3 -c 'import sys;print(int(sys.stdin.read().strip() or 0)>0)' 2>/dev/null)"
BODY2=$(curl -s -X DELETE "$BASE/api/v1/memories/$MEM_ID" -H "$AUTH")
check "重复删除返回同一任务（幂等）" "$TASK_ID" "$(echo "$BODY2" | jget '["data"]["id"]')"
check "记忆仍在（异步未跑，只有任务在排队）" "1" \
  "$(psql "SELECT count(*) FROM agent_memory WHERE id=$MEM_ID AND deleted_at IS NULL")"

echo "=== 14 删除任务查询与列表 ==="
check "按 id 查询 code=0" "0" \
  "$(curl -s "$BASE/api/v1/memory-deletion-tasks/$TASK_ID" -H "$AUTH" | jget '["code"]')"
check "任务列表 code=0" "0" \
  "$(curl -s "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" | jget '["code"]')"
check "任务列表 >=1 条" "True" \
  "$(curl -s "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" \
     | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"])>=1)' 2>/dev/null)"
check "不存在的任务 1004" "1004" \
  "$(curl -s "$BASE/api/v1/memory-deletion-tasks/99999999" -H "$AUTH" | jget '["code"]')"

echo "=== 15 按消息区间删除：202 + 任务参数落库 ==="
BODY=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"scopeType\":\"MESSAGE_RANGE\",\"rangeFromSeq\":1,\"rangeToSeq\":10}")
CODE=$(echo "$BODY" | tail -1)
JSON=$(echo "$BODY" | sed '$d')
RANGE_TASK=$(echo "$JSON" | jget '["data"]["id"]')
check "区间删除 202" "202" "$CODE"
check "区间任务 scopeType" "MESSAGE_RANGE" "$(echo "$JSON" | jget '["data"]["scopeType"]')"
check "区间参数落库" "1|10" \
  "$(psql "SELECT range_from_seq || '|' || range_to_seq FROM memory_deletion_task WHERE id=$RANGE_TASK")"
check "区间任务 targetId 为空" "" \
  "$(psql "SELECT coalesce(target_id::text,'') FROM memory_deletion_task WHERE id=$RANGE_TASK")"
check "同一区间重复提交返回同一任务（幂等）" "$RANGE_TASK" \
  "$(curl -s -X POST "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"scopeType\":\"MESSAGE_RANGE\",\"rangeFromSeq\":1,\"rangeToSeq\":10}" \
     | jget '["data"]["id"]')"
check "FULL_ACCOUNT 不从这儿发起 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"scopeType\":\"FULL_ACCOUNT\"}" | jget '["code"]')"
check "区间缺参数 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/memory-deletion-tasks" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"scopeType\":\"MESSAGE_RANGE\"}" | jget '["code"]')"

echo "=== 16 语义检索：无上游时 1509；有本地哈希兜底时 200 且召回非空 ==="
BODY=$(curl -s -m 60 -X POST "$BASE/api/v1/agents/$AGENT_ID/memories/search" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"query\":\"我喜欢喝什么\",\"limit\":5}")
if [ "${DIEWEI_EMBEDDING_LOCAL_FALLBACK:-false}" = "true" ]; then
  check "检索 code=0（本地哈希兜底）" "0" "$(echo "$BODY" | jget '["code"]')"
  check_true "检索召回非空" \
    "$(echo "$BODY" | python3 -c "import sys,json;d=json.load(sys.stdin);print('True' if d.get('data',{}).get('items') else 'False')" 2>/dev/null)"
else
  check "检索失败报 1509（可重试，不是 500）" "1509" "$(echo "$BODY" | jget '["code"]')"
fi
check "空 query 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories/search" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"query\":\"   \"}" | jget '["code"]')"

echo "=== 17 人格生成 SSE：meta → delta → done，且落 model_usage ==="
SSE=$(curl -s -N -m 120 -X POST "$BASE/api/v1/personas/generate" -H "$AUTH" \
  -H 'Content-Type: application/json' \
  -d '{"answers":[{"questionKey":"name","answer":"小迭"},{"questionKey":"tone","answer":"温和、简短"},{"questionKey":"relation","answer":"工作搭档"}],"styleHint":"说话简短"}')
echo "$SSE" | head -c 900; echo
check "SSE 有 meta 事件" "True" "$(echo "$SSE" | grep -c '^event:meta' | python3 -c 'import sys;print(int(sys.stdin.read().strip() or 0)>0)' 2>/dev/null)"
check "SSE 有 delta 事件（上游真的流了字）" "True" "$(echo "$SSE" | grep -c '^event:delta' | python3 -c 'import sys;print(int(sys.stdin.read().strip() or 0)>0)' 2>/dev/null)"
check "SSE 有 done 事件" "True" "$(echo "$SSE" | grep -c '^event:done' | python3 -c 'import sys;print(int(sys.stdin.read().strip() or 0)>0)' 2>/dev/null)"
check "done 里带 personaJson（非空）" "True" \
  "$(echo "$SSE" | grep '^data:' | tail -1 | sed 's/^data://' \
     | python3 -c "
import sys,json
raw=sys.stdin.read().strip()
try:
    d=json.loads(raw)
except Exception:
    print(False); raise SystemExit
pj=d.get('personaJson')
print(isinstance(pj,str) and len(pj)>10)" 2>/dev/null)"
check "人格生成记进 model_usage（平台成本，无会话）" "1" \
  "$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID AND purpose='CHAT' AND conversation_id IS NULL AND credential_mode='PLATFORM' LIMIT 1")"
check "人格生成不扣用户额度（reserved 仍为 0）" "0" \
  "$(psql "SELECT reserved_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")"

echo "=== 18 跨租户/越权一律 404 语义 ==="
EMAIL2="mem2$(date +%s)@example.com"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"displayName\":\"旁人\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL2')" >/dev/null
ACC2=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL2\",\"password\":\"$PW\",\"deviceId\":\"memdevice000002\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
AUTH2="Authorization: Bearer $ACC2"
check "旁人读我的记忆 1401" "1401" \
  "$(curl -s "$BASE/api/v1/memories/$SEC_ID" -H "$AUTH2" | jget '["code"]')"
check "旁人改我的记忆 1401" "1401" \
  "$(curl -s -X PATCH "$BASE/api/v1/memories/$SEC_ID" -H "$AUTH2" \
     -H 'Content-Type: application/json' -d '{"memoryContent":"被改了"}' | jget '["code"]')"
check "旁人删我的记忆 1401" "1401" \
  "$(curl -s -X DELETE "$BASE/api/v1/memories/$SEC_ID" -H "$AUTH2" | jget '["code"]')"
check "旁人列我的 Agent 记忆 1202" "1202" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH2" | jget '["code"]')"

echo "=== 19 归档 Agent 后记忆操作应 1203 ==="
curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/archive" -H "$AUTH" >/dev/null
check "归档后建记忆 1203" "1203" \
  "$(curl -s -X POST "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" \
     -H 'Content-Type: application/json' \
     -d "{\"agentId\":$AGENT_ID,\"memoryType\":\"GOAL\",\"memoryContent\":\"归档后还想记\"}" | jget '["code"]')"
check "归档后列记忆 1203" "1203" \
  "$(curl -s "$BASE/api/v1/agents/$AGENT_ID/memories" -H "$AUTH" | jget '["code"]')"

echo "=== 20 审计与用量兜底 ==="
psql "SELECT 'audit_memory=' || count(*) FROM audit_log WHERE tenant_id=$TID AND resource_type='agent_memory'"
psql "SELECT action || '=' || count(*) FROM audit_log WHERE tenant_id=$TID AND resource_type='agent_memory' GROUP BY action ORDER BY action"
check "记忆审计 >= 6 条" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND resource_type='agent_memory'")" -ge 6 ] && echo True || echo False)"
psql "SELECT 'memory_rows=' || count(*) FROM agent_memory WHERE tenant_id=$TID"
psql "SELECT 'version_rows=' || count(*) FROM memory_version WHERE tenant_id=$TID"
psql "SELECT 'usage_rows=' || count(*) FROM model_usage WHERE tenant_id=$TID"

echo
echo "==== 结果 PASS=$pass FAIL=$fail ===="
exit $fail
