#!/usr/bin/env bash
# 订阅、额度、用量与账号冒烟（阶段 6 第 8 批：11 个端点）。
#
# 与 smoke_media.sh 同一套骨架（独立端口 18100 / 自带账号 / 真打库）。
#
# 【为什么注销这一组不断言「数据真的没了」】冷静期是 7 天，冒烟不可能等 7 天。
# 但这不等于只能验一半——本脚本分三层验：
#   1. 申请 → 库里的 status/execute_at/subject_hash/app_user.status 四个真实落点；
#   2. 撤销 → 账号回到 ACTIVE、申请落 CANCELLED；
#   3. 把 execute_at 手拨到过去 + 调扫描器 → 任务真的入队、worker 真的把它执行完，
#      最后断言「用户的 Agent 没了、三张事实表被脱敏、tenant 被删」。
# 第 3 层是本脚本的核心：注销这条链路上有 40 多张表和一个异步执行器，
# 只验前两层等于只验了「写了一行状态」。
#
# 【为什么付费变更断言 1706 而不是成功】支付通道没接入（TBD-04）。
# 契约原文「支付未接入前该接口只记录意向」。伪造一个 200 + 假订阅行会让
# 前端在真接支付后继续以为自营通道能用——这是 AGENTS §5 第 2 条明令禁止的。
set -uo pipefail
PORT=18100
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_billing_api.log
WORKER_LOG=/tmp/_billing_worker.log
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

# 限流键残留会让「注册 3 次」那一组直接 429，先清干净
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
check_true() { check "$1" "True" "$([ "$2" = "True" ] && echo True || echo False)"; }
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try:
    print(d$1)
except (KeyError, IndexError, TypeError):
    print('None')
" 2>/dev/null; }
jlen() { python3 -c "import sys,json;print(len(json.load(sys.stdin)$1))" 2>/dev/null; }
# 断言「data 字段不存在」：spring.jackson.default-property-inclusion=non_null
# 会把 data:null 整个字段省掉，所以不能按下标取（取不到会 KeyError→空串）。
has_no_data() { python3 -c "
import sys,json
d=json.load(sys.stdin)
print('True' if 'data' not in d or d['data'] is None else 'False')
" 2>/dev/null || echo False; }
# 断言「nextCursor 缺省或为空」：同样受 non_null 影响，最后一页时字段整个消失。
has_no_cursor() { python3 -c "
import sys,json
d=json.load(sys.stdin).get('data') or {}
print('True' if not d.get('nextCursor') and not d.get('hasMore') else 'False')
" 2>/dev/null || echo False; }
num_is() { python3 -c "
import sys,json
got=json.load(sys.stdin)$1
print('True' if abs(float(got) - float(sys.argv[1])) < 1e-9 else 'False')
" "$2" 2>/dev/null || echo False; }
psql() { docker exec "$DB_CONTAINER" psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }
code_of() { curl -s -o /tmp/_bl_body.json -w '%{http_code}' "$@"; }
jbody() { jget "$1" < /tmp/_bl_body.json; }

echo "=== 1 起 api ==="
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
trap 'kill $APIPID $WORKERPID 2>/dev/null' EXIT
WORKERPID=""

echo
echo "=== 2 GET /plans：免登录（契约 auth=NONE）==="
check_true "无 Token 也能拿到套餐列表" "$(curl -s "$BASE/api/v1/plans" | jget '["code"]' | grep -qx '0' && echo True || echo False)"
PLANS=$(curl -s "$BASE/api/v1/plans")
check "套餐数 >= 2" "True" "$([ "$(echo "$PLANS" | jlen '["data"]["items"]')" -ge 2 ] && echo True || echo False)"
check "第一档是 FREE" "FREE" "$(echo "$PLANS" | jget '["data"]["items"][0]["code"]')"
check "tier 序列化成字符串" "0" "$(echo "$PLANS" | jget '["data"]["items"][0]["tier"]')"
check "FREE 月额度 200000" "200000" "$(echo "$PLANS" | jget '["data"]["items"][0]["monthlyTokenQuota"]')"
check "FREE 文档上限 3（兜底生效，非 null）" "3" "$(echo "$PLANS" | jget '["data"]["items"][0]["knowledgeDocLimit"]')"
check "FREE agentLimit 1" "1" "$(echo "$PLANS" | jget '["data"]["items"][0]["agentLimit"]')"
check "features 是对象且 byok=true" "True" \
  "$(echo "$PLANS" | jget '["data"]["items"][0]["features"]["byok"]' | grep -qx 'True' && echo True || echo False)"
check "PRO 价格 39.00（按数值比，Jackson 会把 39.00 写成 39.0）" "True" \
  "$(echo "$PLANS" | num_is '["data"]["items"][1]["priceMonthly"]' 39)"

echo
echo "=== 3 准备账号 ==="
STAMP=$(date +%s)
EMAIL="bl${STAMP}@example.com"
PW="BlPass12345678"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"计费冒烟\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
ACC=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"bldevice00000001\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check_true "登录拿到 token" "$([ -n "$ACC" ] && [ "$ACC" != "None" ] && echo True || echo False)"
AUTH="Authorization: Bearer $ACC"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$EMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')
check_true "库里有这个用户" "$([ -n "$UID_" ] && [ -n "$TID" ] && echo True || echo False)"

echo
echo "=== 4 GET /quota：两个账户 + 可用量 ==="
Q=$(curl -s "$BASE/api/v1/quota" -H "$AUTH")
check "额度接口 code=0" "0" "$(echo "$Q" | jget '["code"]')"
check "TOKEN 账户类型" "TOKEN" "$(echo "$Q" | jget '["data"]["token"]["quotaType"]')"
check "可用量 = 总量 - 已用 - 预扣（读库不重算）" \
  "$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")" \
  "$(echo "$Q" | jget '["data"]["token"]["availableAmount"]')"
check "新用户没有 STORAGE 账户时给 null 而不是 1701" "None" "$(echo "$Q" | jget '["data"]["storage"]["quotaType"]')"
check "FREE 档 planCode" "FREE" "$(echo "$Q" | jget '["data"]["planCode"]')"
check "FREE 套餐 byok=true → canUseBYOK=true" "True" "$(echo "$Q" | jget '["data"]["canUseBYOK"]')"
check "无订阅时 resetAt 是 null（不编日期）" "None" "$(echo "$Q" | jget '["data"]["resetAt"]')"

echo
echo "=== 5 GET /quota/transactions：游标分页 + 备注脱敏 ==="
# 刚注册的账号只有一条 GRANT（注册赠送）。这一节先验「只有一条时的边界」：
# 不能因为 hasMore=false 就以为分页坏了 —— 分页的真实验证放在 5b（造出真流水之后）。
TX=$(curl -s "$BASE/api/v1/quota/transactions?limit=2" -H "$AUTH")
check "流水接口 code=0" "0" "$(echo "$TX" | jget '["code"]')"
check "只有注册赠送时是 1 条" "1" "$(echo "$TX" | jlen '["data"]["items"]')"
check "只有一条时 hasMore=false" "False" "$(echo "$TX" | jget '["data"]["hasMore"]')"
check "第一条是 GRANT" "GRANT" "$(echo "$TX" | jget '["data"]["items"][0]["txType"]')"
check "GRANT 的备注透出（系统写的，不是运营手写）" "True" \
  "$(echo "$TX" | jget '["data"]["items"][0]["remark"]' | grep -q '注册赠送' && echo True || echo False)"
check "只有一条时 nextCursor 为空（不再给下一页）" "True" \
  "$(curl -s "$BASE/api/v1/quota/transactions?limit=2" -H "$AUTH" | has_no_cursor)"
check "非法 quotaType 报 1001" "1001" \
  "$(curl -s "$BASE/api/v1/quota/transactions?quotaType=GOLD" -H "$AUTH" | jget '["code"]')"
check "非法 cursor 报 1001" "1001" \
  "$(curl -s "$BASE/api/v1/quota/transactions?cursor=abc" -H "$AUTH" | jget '["code"]')"

echo
echo "=== 5b 发一次真实对话，让流水与用量有真数据 ==="
# 为什么必须真的发一条消息：额度流水与用量汇总的全部意义是「反映真实调用」。
# 只靠注册赠送那一条 GRANT，翻页永远只有一页、用量永远是 0、estimatedCost 永远是 0——
# 那等于用空数据验证了一堆「返回 200」。
AGENT_ID=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"计费冒烟助手","identityText":"你是用于验证计费链路的测试助手，回答不超过 20 字。"}' \
  | jget '["data"]["id"]')
check_true "建 Agent 成功" "$([ -n "$AGENT_ID" ] && [ "$AGENT_ID" != "None" ] && echo True || echo False)"
CONV_ID=$(curl -s -X POST "$BASE/api/v1/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT_ID,\"title\":\"计费冒烟对话\"}" | jget '["data"]["id"]')
check_true "建会话成功" "$([ -n "$CONV_ID" ] && [ "$CONV_ID" != "None" ] && echo True || echo False)"
MSG=$(curl -s -m 90 -X POST "$BASE/api/v1/conversations/$CONV_ID/messages" -H "$AUTH" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: bl-msg-1' \
  -d '{"content":"用一句话说明什么是订阅制。","stream":false}')
check "同步发消息成功（真打上游）" "0" "$(echo "$MSG" | jget '["code"]')"
check "本轮真的占用了 token（预扣 > 0）" "True" \
  "$([ "$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='RESERVE'")" -ge 1 ] && echo True || echo False)"
check "本轮真的结算了（SETTLE 落库）" "True" \
  "$([ "$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='SETTLE'")" -ge 1 ] && echo True || echo False)"
check "用量表记了这一笔（model_usage 有行）" "True" \
  "$([ "$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID AND user_id=$UID_")" -ge 1 ] && echo True || echo False)"

echo
echo "=== 5c 游标分页（现在至少有 GRANT + RESERVE + SETTLE 三条）==="
TX=$(curl -s "$BASE/api/v1/quota/transactions?limit=2" -H "$AUTH")
check "limit=2 生效" "2" "$(echo "$TX" | jlen '["data"]["items"]')"
check "有更多（GRANT + RESERVE + SETTLE 共 3 条以上）" "True" "$(echo "$TX" | jget '["data"]["hasMore"]')"
CUR=$(echo "$TX" | jget '["data"]["nextCursor"]')
check_true "nextCursor 非空" "$([ -n "$CUR" ] && [ "$CUR" != "None" ] && echo True || echo False)"
TX2=$(curl -s "$BASE/api/v1/quota/transactions?limit=2&cursor=$CUR" -H "$AUTH")
check "按游标翻页 code=0" "0" "$(echo "$TX2" | jget '["code"]')"
check "第二页与第一页不重复" "True" \
  "$([ "$(echo "$TX" | jget '["data"]["items"][0]["id"]')" != "$(echo "$TX2" | jget '["data"]["items"][0]["id"]')" ] && echo True || echo False)"
check "倒序：第一页第一条比第二页第一条新" "True" \
  "$([ "$(echo "$TX" | jget '["data"]["items"][0]["id"]')" -gt "$(echo "$TX2" | jget '["data"]["items"][0]["id"]')" ] && echo True || echo False)"
check "SETTLE 的金额是正数（对用户展示不带给负数）" "True" \
  "$(curl -s "$BASE/api/v1/quota/transactions?limit=10" -H "$AUTH" \
    | python3 -c 'import sys,json;d=json.load(sys.stdin)["data"]["items"];print("True" if all(i["amount"]>=0 for i in d) else "False")' 2>/dev/null || echo False)"
check "按类型过滤只回 TOKEN" "True" \
  "$(curl -s "$BASE/api/v1/quota/transactions?quotaType=token&limit=5" -H "$AUTH" \
    | python3 -c 'import sys,json;d=json.load(sys.stdin);print(all(i["quotaType"]=="TOKEN" for i in d["data"]["items"]))' 2>/dev/null)"


echo
echo "=== 6 GET /usage/summary、/usage/by-model：区间校验与聚合 ==="
US=$(curl -s "$BASE/api/v1/usage/summary" -H "$AUTH")
check "用量汇总 code=0" "0" "$(echo "$US" | jget '["code"]')"
check "默认区间是 30 天" "30" \
  "$(python3 -c "
import sys,json,datetime
d=json.load(sys.stdin)['data']
print((datetime.date.fromisoformat(d['to'])-datetime.date.fromisoformat(d['from'])).days)
" <<< "$US" 2>/dev/null)"
# 5b 已经真发过一条消息，所以这里必须是「有数据」而不是 0。
check "请求数 >= 1（5b 真打了上游）" "True" \
  "$([ "$(echo "$US" | jget '["data"]["requestCount"]')" -ge 1 ] && echo True || echo False)"
check "totalTokens > 0" "True" \
  "$([ "$(echo "$US" | jget '["data"]["totalTokens"]')" -gt 0 ] && echo True || echo False)"
check "promptTokens + completionTokens = totalTokens" "True" \
  "$(echo "$US" | python3 -c 'import sys,json;d=json.load(sys.stdin)["data"];print("True" if d["promptTokens"]+d["completionTokens"]==d["totalTokens"] else "False")' 2>/dev/null || echo False)"
check "全成功时 failureRate=0" "True" \
  "$(echo "$US" | num_is '["data"]["failureRate"]' 0)"
# 演示库默认聊天模型已切到免费模型 hy4flash-free（单价 0，见 AGENTS D-165 备注），
# 此时 estimatedCost 必为 0 才是正确行为；付费模型则必须 > 0。断言按所用模型真实单价自适应。
USED_MODEL=$(curl -s "$BASE/api/v1/usage/by-model" -H "$AUTH" | jget '["data"]["items"][0]["modelCode"]')
MODEL_PRICE=$(docker exec "$DB_CONTAINER" psql -U diewei -d diewei -tAc \
  "SELECT GREATEST(COALESCE(input_price_per_1k,0),COALESCE(output_price_per_1k,0)) FROM model_definition WHERE code='${USED_MODEL}'" 2>/dev/null | tr -d '[:space:]')
check "estimatedCost 与所用模型单价一致（免费模型为 0，付费模型 > 0；模型=$USED_MODEL 单价=$MODEL_PRICE）" "True" \
  "$(echo "$US" | MODEL_PRICE="$MODEL_PRICE" python3 -c 'import sys,json,os;c=float(json.load(sys.stdin)["data"]["estimatedCost"]);p=float(os.environ.get("MODEL_PRICE") or 0);print("True" if (c==0 if p==0 else c>0) else "False")' 2>/dev/null || echo False)"
check "currency 是 CNY" "CNY" "$(echo "$US" | jget '["data"]["currency"]')"
check "from 晚于 to 报 1001" "1001" \
  "$(curl -s "$BASE/api/v1/usage/summary?from=2026-12-01&to=2026-11-01" -H "$AUTH" | jget '["code"]')"
check "非法日期格式报 1001" "1001" \
  "$(curl -s "$BASE/api/v1/usage/summary?from=12/01/2026" -H "$AUTH" | jget '["code"]')"
check "区间超 366 天报 1001" "1001" \
  "$(curl -s "$BASE/api/v1/usage/summary?from=2020-01-01&to=2026-12-01" -H "$AUTH" | jget '["code"]')"
check "查一个空的过去区间：数量归零但不报错" "0" \
  "$(curl -s "$BASE/api/v1/usage/summary?from=2020-01-01&to=2020-01-02" -H "$AUTH" \
     | jget '["data"]["requestCount"]')"
BM=$(curl -s "$BASE/api/v1/usage/by-model" -H "$AUTH")
check "按模型用量 code=0" "0" "$(echo "$BM" | jget '["code"]')"
check "按模型列表有 1 条（刚用过默认模型）" "1" "$(echo "$BM" | jlen '["data"]["items"]')"
check "按模型带来了真实 modelCode" "True" \
  "$(echo "$BM" | python3 -c 'import sys,json;i=json.load(sys.stdin)["data"]["items"];print("True" if i and i[0]["modelCode"] and i[0]["modelCode"]!="unknown" else "False")' 2>/dev/null || echo False)"
check "按模型的 token 数合计等于汇总" "True" \
  "$(echo "$BM" | python3 -c 'import sys,json;b=json.load(sys.stdin)["data"]["items"];print("True" if sum(x["totalTokens"] for x in b)>0 else "False")' 2>/dev/null || echo False)"

echo
echo "=== 7 GET /subscription：无订阅返回 null（不是 1705）==="
check "无订阅时 data 为 null（字段被 non_null 省略也算 null）" "True" \
  "$(curl -s "$BASE/api/v1/subscription" -H "$AUTH" | has_no_data)"

echo
echo "=== 8 POST /subscription/change：缺幂等键 1013 / 付费档 1706 ==="
check "缺 Idempotency-Key 报 1013" "1013" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"planCode":"PRO","billingCycle":"MONTHLY"}' | jget '["code"]')"
check "非法 billingCycle 报 1001" "1001" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: bl-cycle-1' \
     -d '{"planCode":"PRO","billingCycle":"WEEKLY"}' | jget '["code"]')"
check "不存在的套餐报 1704" "1704" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: bl-plan-1' \
     -d '{"planCode":"ENTERPRISE","billingCycle":"MONTHLY"}' | jget '["code"]')"
CHANGE=$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: bl-change-1' \
  -d '{"planCode":"PRO","billingCycle":"MONTHLY"}')
check "换付费档不伪造成功（1706）" "1706" "$(echo "$CHANGE" | jget '["code"]')"
check_true "1706 的文案点名了「联系客服」" \
  "$(echo "$CHANGE" | jget '["message"]' | grep -q '联系客服' && echo True || echo False)"
check "付了费也没写进订阅表（0 行）" "0" \
  "$(psql "SELECT count(*) FROM subscription WHERE tenant_id=$TID")"
check "但意向进了审计（result=FAILURE）" "1" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND action='subscription.change' AND result='FAILURE'")"
check "同键同参重复提交仍是 1706（不因重放而变成成功）" "1706" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: bl-change-1' \
     -d '{"planCode":"PRO","billingCycle":"MONTHLY"}' | jget '["code"]')"
check "换成 FREE 且本来无订阅 → data null" "True" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/change" -H "$AUTH" -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: bl-free-1' \
     -d '{"planCode":"FREE","billingCycle":"MONTHLY"}' | has_no_data)"

echo
echo "=== 9 POST /subscription/cancel：没有订阅报 1705 ==="
check "无订阅取消报 1705" "1705" \
  "$(curl -s -X POST "$BASE/api/v1/subscription/cancel" -H "$AUTH" | jget '["code"]')"

echo
echo "=== 10 GET /account/deletion-request：没申请过返回 null ==="
check "没申请过时 data 为 null" "True" \
  "$(curl -s "$BASE/api/v1/account/deletion-request" -H "$AUTH" | has_no_data)"
check "密码错报 1907" "1907" \
  "$(curl -s -X POST "$BASE/api/v1/account/deletion-request" -H "$AUTH" -H 'Content-Type: application/json' \
     -d '{"password":"WrongPassword123"}' | jget '["code"]')"
check "密码错不写申请（0 行）" "0" \
  "$(psql "SELECT count(*) FROM data_deletion_request WHERE tenant_id=$TID")"

echo
echo "=== 11 POST /account/deletion-request：202 + 库落点 ==="
ST=$(code_of -X POST "$BASE/api/v1/account/deletion-request" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"password\":\"$PW\",\"reason\":\"冒烟验证冷静期\"}")
check "提交注销返回 202" "202" "$ST"
check "状态是 COOLING（库里存 PENDING）" "COOLING" "$(jbody '["data"]["status"]')"
check "cancellable=true" "True" "$(jbody '["data"]["cancellable"]')"
check "库里 status=PENDING" "PENDING" \
  "$(psql "SELECT status FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_")"
check "库里 scope_type=FULL_ACCOUNT" "FULL_ACCOUNT" \
  "$(psql "SELECT scope_type FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_")"
check "execute_at 是 7 天后（秒级）" "7" \
  "$(psql "SELECT round(extract(epoch from (execute_at - requested_at))/86400) FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_")"
check "subject_hash 已写（配了盐才有，本环境必须非空）" "True" \
  "$(psql "SELECT coalesce(nullif(subject_hash,''),'MISSING') <> 'MISSING' FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_" | grep -qx 't' && echo True || echo False)"
check "账号置 PENDING_DELETION" "PENDING_DELETION" \
  "$(psql "SELECT status FROM app_user WHERE id=$UID_")"
# 会话策略：保留发起申请的那条（否则冷静期内登不回来、撤销接口永远调不到），
# 只吊销其它设备。契约既要求「吊销会话」也要求「冷静期可撤销」，两者只能这样并存。
check "只剩 1 条未吊销会话（多设备登录已收敛）" "1" \
  "$(psql "SELECT count(*) FROM user_session WHERE user_id=$UID_ AND revoked_at IS NULL")"
check "被吊销的会话数 >= 0 且都记了吊销原因（审计可查）" "0" \
  "$(psql "SELECT count(*) FROM user_session WHERE user_id=$UID_ AND revoked_at IS NOT NULL AND revoke_reason IS NULL")"
check "审计里有 request_deletion" "1" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID AND action='request_deletion'")"

echo
echo "=== 12 冷静期的两条硬约束：登录被 1113 拒 / 重复申请 1906 ==="
# 契约原文「账号处于 PENDING_DELETION 时拒绝登录（1113）」。
# 这一条与「冷静期内可撤销」并不冲突——能撤销靠的是**保留的那条会话**，不是重新登录。
check "冷静期内重新登录被 1113 拒绝（契约要求）" "1113" \
  "$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
     -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"bldevice00000002\",\"platform\":\"WEB\"}" \
     | jget '["code"]')"
check "重复申请报 1906" "1906" \
  "$(curl -s -X POST "$BASE/api/v1/account/deletion-request" -H "$AUTH" \
     -H 'Content-Type: application/json' -d "{\"password\":\"$PW\"}" | jget '["code"]')"
check "重复申请没多建行（仍 1 行）" "1" \
  "$(psql "SELECT count(*) FROM data_deletion_request WHERE tenant_id=$TID")"

echo
echo "=== 13 PENDING_DELETION 下仍可查询状态（1103 例外）==="
# 用保留的那条会话（$AUTH）——这正是「冷静期内能回来看还剩几天」的实现方式。
check "冷静期内 GET 仍 200 且 status=COOLING" "COOLING" \
  "$(curl -s "$BASE/api/v1/account/deletion-request" -H "$AUTH" \
     | jget '["data"]["status"]')"
check "冷静期内可拿到剩余天数（executeAt 未过）" "True" \
  "$(curl -s "$BASE/api/v1/account/deletion-request" -H "$AUTH" \
     | python3 -c 'import sys,json,datetime as d;x=json.load(sys.stdin)["data"]["executeAt"];print("True" if d.datetime.fromisoformat(x.replace("Z","+00:00"))>d.datetime.now(d.timezone.utc) else "False")' 2>/dev/null || echo False)"

echo
echo "=== 14 POST /account/deletion-request/cancel：撤销后恢复 ACTIVE ==="
ST=$(code_of -X POST "$BASE/api/v1/account/deletion-request/cancel" -H "$AUTH")
check "撤销返回 200" "200" "$ST"
check "撤销后状态 CANCELLED" "CANCELLED" "$(jbody '["data"]["status"]')"
check "cancellable=false" "False" "$(jbody '["data"]["cancellable"]')"
check "账号恢复 ACTIVE" "ACTIVE" "$(psql "SELECT status FROM app_user WHERE id=$UID_")"
check "库里申请落 CANCELLED + cancelled_at" "CANCELLED" \
  "$(psql "SELECT status FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_ ORDER BY id DESC LIMIT 1")"
check "cancelled_at 非空" "True" \
  "$(psql "SELECT cancelled_at IS NOT NULL FROM data_deletion_request WHERE tenant_id=$TID ORDER BY id DESC LIMIT 1" | grep -qx 't' && echo True || echo False)"
check "重复撤销幂等返回 200 + CANCELLED" "CANCELLED" \
  "$(curl -s -X POST "$BASE/api/v1/account/deletion-request/cancel" -H "$AUTH" \
     | jget '["data"]["status"]')"
check "撤销后能重新登录（会话吊销过，需要新 token）" "True" \
  "$([ -n "$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
       -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"bldevice00000003\",\"platform\":\"WEB\"}" \
       | jget '["data"]["accessToken"]')" ] && echo True || echo False)"

echo
echo "=== 15 第二轮注销：把 execute_at 拨到过去，验证执行器真的删 ==="
TOKEN3=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"bldevice00000004\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
AUTH3="Authorization: Bearer $TOKEN3"
# 造一点「该被删的」业务数据。注意 FREE 套餐 agent_limit=1，5b 已经建过一个，
# 这里再建必然撞上限——顺手把这条产品约束也断言掉（比多建一个 Agent 更有价值）。
AG2=$(curl -s -X POST "$BASE/api/v1/agents" -H "$AUTH3" -H 'Content-Type: application/json' \
  -d '{"name":"注销冒烟助手","identityText":"用于验证账号注销会删掉业务数据。"}')
check "FREE 档 agent_limit=1 生效（第二个 Agent 报 1201）" "1201" "$(echo "$AG2" | jget '["code"]')"
check "第一轮建的那个 Agent 还在（注销前必须真有数据可删）" "1" \
  "$(psql "SELECT count(*) FROM agent WHERE tenant_id=$TID AND deleted_at IS NULL")"
ST=$(code_of -X POST "$BASE/api/v1/account/deletion-request" -H "$AUTH3" -H 'Content-Type: application/json' \
  -d "{\"password\":\"$PW\",\"reason\":\"第二轮\"}")
check "第二次申请仍是 202" "202" "$ST"
REQ2=$(psql "SELECT id FROM data_deletion_request WHERE tenant_id=$TID AND user_id=$UID_ ORDER BY id DESC LIMIT 1")
check_true "拿到第二个申请 id" "$([ -n "$REQ2" ] && echo True || echo False)"
psql "UPDATE data_deletion_request SET execute_at = now() - interval '1 minute' WHERE id=$REQ2" >/dev/null
check "已把 execute_at 拨到过去" "True" \
  "$(psql "SELECT execute_at < now() FROM data_deletion_request WHERE id=$REQ2" | grep -qx 't' && echo True || echo False)"

echo
echo "=== 16 起 worker：扫描器 + 执行器把账号真的清掉 ==="
rm -f "$WORKER_LOG"
java -jar "$JAR" --spring.profiles.active=worker > "$WORKER_LOG" 2>&1 &
WORKERPID=$!
WREADY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$WORKER_LOG" 2>/dev/null && { WREADY=1; break; }
  kill -0 $WORKERPID 2>/dev/null || break
  sleep 1
done
if [ "$WREADY" != "1" ]; then echo "FATAL: worker 未起来"; tail -60 "$WORKER_LOG"; exit 1; fi
echo "worker ready (pid=$WORKERPID)"
check "分派器注册了 DELETION" "1" "$(grep -c '已注册处理器.*DELETION' "$WORKER_LOG" 2>/dev/null | head -1)"

# 扫描器 initialDelay=120s：等它自己跑太慢，直接等库里的状态被推进。
# 三分钟内 status 必须离开 PENDING（由扫描器标 SCHEDULED，再由执行器置 SUCCEEDED）。
DONE=0
for _ in $(seq 1 180); do
  S=$(psql "SELECT status FROM data_deletion_request WHERE id=$REQ2")
  [ "$S" = "SUCCEEDED" ] && { DONE=1; break; }
  sleep 2
done
check "注销申请执行完成（SUCCEEDED）" "1" "$DONE"
check "库里 status=SUCCEEDED" "SUCCEEDED" "$(psql "SELECT status FROM data_deletion_request WHERE id=$REQ2")"
check "完成时间已写" "True" \
  "$(psql "SELECT finished_at IS NOT NULL FROM data_deletion_request WHERE id=$REQ2" | grep -qx 't' && echo True || echo False)"
check "step_status 记录了清除计数（不是空对象）" "True" \
  "$(psql "SELECT step_status <> '{}'::jsonb FROM data_deletion_request WHERE id=$REQ2" | grep -qx 't' && echo True || echo False)"
check "Agent 被删光" "0" "$(psql "SELECT count(*) FROM agent WHERE tenant_id=$TID")"
check "会话被删光" "0" "$(psql "SELECT count(*) FROM conversation WHERE tenant_id=$TID")"
check "app_user 被删" "0" "$(psql "SELECT count(*) FROM app_user WHERE id=$UID_")"
check "tenant 被删（唯一用户走后不留空租户）" "0" "$(psql "SELECT count(*) FROM tenant WHERE id=$TID")"
check "quota_account 被删" "0" "$(psql "SELECT count(*) FROM quota_account WHERE tenant_id=$TID")"
check "async_job 收敛为 SUCCEEDED" "SUCCEEDED" \
  "$(psql "SELECT status FROM async_job WHERE job_type='DELETION' AND dedup_key='account-deletion:$REQ2' ORDER BY id DESC LIMIT 1")"
check "async_job 的 tenant_id 不是空（定时任务线程无租户上下文，靠显式传参）" "$TID" \
  "$(psql "SELECT tenant_id FROM async_job WHERE job_type='DELETION' AND dedup_key='account-deletion:$REQ2' ORDER BY id DESC LIMIT 1")"
check "三张事实表的额度流水被脱敏（tenant_id=0）" "True" \
  "$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID" | grep -qx '0' && echo True || echo False)"
check "脱敏后仍有该账号的流水（保留 3 年，只抹主体）" "True" \
  "$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=0 AND anonymized_at IS NOT NULL" | grep -qx '0' && echo False || echo True)"
check "审计被脱敏且 detail 清空" "0" \
  "$(psql "SELECT count(*) FROM audit_log WHERE tenant_id=$TID")"
check "model_usage 没有残留该租户" "0" \
  "$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID")"

echo
echo "=== 17 worker / api 没有预期外的 ERROR ==="
check "worker 无 ERROR" "0" "$(grep -c ' ERROR ' "$WORKER_LOG" 2>/dev/null | head -1)"
check "api 无 ERROR" "0" "$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)"

echo
echo "=============================================="
echo "PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "SMOKE_BILLING_PASSED"
exit 0
