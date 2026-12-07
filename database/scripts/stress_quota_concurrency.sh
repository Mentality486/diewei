#!/usr/bin/env bash
# R-ARC-04 额度并发压测：并发发消息，验证不变式 available = total - used - reserved
cd /home/wangchong/projects/diewei || exit 1
set -u
ENVF=docker/.env
g() { sed -n "s/^$1=//p" "$ENVF" | head -1; }
PORT=8080
BASE="http://127.0.0.1:$PORT/api/v1"
PASS=0; FAIL=0
check() { if [ "$2" = "$3" ]; then PASS=$((PASS+1)); echo "  PASS $1 ($2)"; else FAIL=$((FAIL+1)); echo "  FAIL $1 期望 $3 实际 $2"; fi; }

psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1"; }

echo "== 0 服务探活 =="
H=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/actuator/health" --max-time 5)
check "服务健康" "$H" "200"

TS=$(date +%s)
EMAIL="stress$TS@diewei.local"
PW="Stress12345678"

echo "== 1 注册 + 登录 =="
curl -s -X POST "$BASE/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"压测用户\"}" >/tmp/_sy_reg.json
CODE=$(python3 -c 'import json;print(json.load(open("/tmp/_sy_reg.json"))["code"])' 2>/dev/null)
check "注册成功" "$CODE" "0"
# 开发态没有收信能力：直接把邮箱标成已验证（与 smoke_billing.sh 第 3 节同一手法）
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"stressdevice0001\",\"platform\":\"WEB\"}" >/tmp/_sy_login.json
TOKEN=$(python3 -c 'import json;print(json.load(open("/tmp/_sy_login.json"))["data"]["accessToken"])' 2>/dev/null)
check "登录拿到 token" "$([ -n "$TOKEN" ] && echo yes || echo no)" "yes"
AUTH="Authorization: Bearer $TOKEN"

UID_=$(psql "SELECT id FROM app_user WHERE email_normalized='$EMAIL'")
TID=$(psql "SELECT tenant_id FROM app_user WHERE id=$UID_")
echo "  userId=$UID_ tenantId=$TID"

echo "== 2 建 Agent + 会话 =="
curl -s -X POST "$BASE/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"压测助手","identityText":"你是用于额度压力测试的助手，回答不超过 10 字。"}' >/tmp/_sy_agent.json
AGENT=$(python3 -c 'import json;print(json.load(open("/tmp/_sy_agent.json"))["data"]["id"])' 2>/dev/null)
check "建 Agent" "$([ -n "$AGENT" ] && echo yes || echo no)" "yes"
curl -s -X POST "$BASE/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT,\"title\":\"额度压测\"}" >/tmp/_sy_conv.json
CONV=$(python3 -c 'import json;print(json.load(open("/tmp/_sy_conv.json"))["data"]["id"])' 2>/dev/null)
check "建会话" "$([ -n "$CONV" ] && echo yes || echo no)" "yes"

echo "== 3 并发 12 条同步消息（并发度 12） =="
BEFORE=$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
echo "  压测前 available=$BEFORE"
for i in $(seq 1 12); do
  curl -s -X POST "$BASE/conversations/$CONV/messages" -H "$AUTH" -H 'Content-Type: application/json' \
    -H "Idempotency-Key: stress-$TS-$i" \
    -d "{\"content\":\"并发压测第 $i 条：用一句话说明什么是配额。\",\"stream\":false}" \
    -o "/tmp/_sy_msg_$i.json" --max-time 120 &
done
wait
OKN=0
for i in $(seq 1 12); do
  C=$(python3 -c "import json;print(json.load(open('/tmp/_sy_msg_$i.json'))['code'])" 2>/dev/null || echo "ERR")
  if [ "$C" = "0" ]; then OKN=$((OKN+1)); fi
done
echo "  成功响应数=$OKN / 12（失败多为 1603/1606 上游抖动或 1702 额度不足，均属预期）"
check "至少有 1 条成功" "$([ "$OKN" -ge 1 ] && echo yes || echo no)" "yes"

echo "== 4 不变式核对 =="
ROW=$(psql "SELECT total_granted||'|'||used_amount||'|'||reserved_amount||'|'||available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
TOT=$(echo "$ROW" | cut -d'|' -f1); USED=$(echo "$ROW" | cut -d'|' -f2)
RES=$(echo "$ROW" | cut -d'|' -f3); AVAIL=$(echo "$ROW" | cut -d'|' -f4)
echo "  total=$TOT used=$USED reserved=$RES available=$AVAIL"
CALC=$((TOT - USED - RES))
check "available = total - used - reserved" "$AVAIL" "$CALC"
check "reserved 归零（无悬挂预扣）" "$RES" "0"
check "used 非负" "$([ "$USED" -ge 0 ] && echo yes || echo no)" "yes"
check "available 非负" "$([ "$AVAIL" -ge 0 ] && echo yes || echo no)" "yes"

echo "== 5 流水核对：RESERVE 与 SETTLE 数量一致、无重复键 =="
NRS=$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND tx_type='RESERVE'")
NST=$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND tx_type='SETTLE'")
echo "  RESERVE=$NRS SETTLE=$NST"
check "RESERVE 与 SETTLE 条数相等" "$NRS" "$NST"
DUP=$(psql "SELECT count(*) FROM (SELECT idempotency_key FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key IS NOT NULL GROUP BY idempotency_key HAVING count(*)>1) t")
check "无重复幂等键" "$DUP" "0"
SETTLE_SUM=$(psql "SELECT COALESCE(sum(abs(amount)),0) FROM quota_transaction WHERE tenant_id=$TID AND tx_type='SETTLE'")
check "SETTLE 累计等于 used_amount" "$SETTLE_SUM" "$USED"

echo "== 6 模型用量落库 =="
NU=$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID AND user_id=$UID_")
echo "  model_usage 行数=$NU"
check "用量已记账" "$([ "$NU" -ge 1 ] && echo yes || echo no)" "yes"
BAD=$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID AND user_id=$UID_ AND (total_tokens < 0 OR prompt_tokens < 0 OR completion_tokens < 0)")
check "无负 token" "$BAD" "0"

echo
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" = "0" ] && echo "R_ARC_04_PASSED" || echo "R_ARC_04_FAILED"
