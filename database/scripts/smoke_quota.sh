#!/usr/bin/env bash
# 额度预扣终结的唯一性冒烟（D-116）。
#
# 覆盖的四个场景，每一个都对应一个真实踩到的缺陷：
#   1. PENDING 取消 → 恰好一次 RELEASE（不是两次，也不是 settle）
#   2. 连上 SSE 后取消 → 恰好一次 SETTLE（取消不等于退款）
#   3. 卡在 STREAMING 的陈旧消息被回收器接管 → FAILED + 1305 + 恰好一次终结
#   4. 修复之后全库不存在「同一笔预扣被终结两次」
#
# 断言口径一律落到 quota_transaction 的 idempotency_key 后缀（:settle / :release），
# 不看 ref_type/ref_id —— 见 D-116 对账口径的说明。
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1

B="${DIEWEI_BASE_URL:-http://127.0.0.1:8080}/api/v1"
DB_USER="${DB_USER:-diewei}"
DB_NAME="${DB_NAME:-diewei}"
if [ -z "${PASS:-}" ]; then PASS=0; FAIL=0; fi
ok()  { echo "PASS  $1"; PASS=$((PASS+1)); }
no()  { echo "FAIL  $1  (实际：$2)"; FAIL=$((FAIL+1)); }
chk() { [ "$2" = "$3" ] && ok "$1  ($2)" || no "$1" "$2 != $3"; }

PSQL() { docker exec diewei-postgres psql -U "$DB_USER" -d "$DB_NAME" -tAc "$1" 2>/dev/null; }
# 从 JSON 里按路径取值；路径分段作为 argv 传，避免嵌套引号
jget() {
  python3 -c '
import sys, json
d = json.load(sys.stdin)
for k in sys.argv[1:]:
    d = d[int(k)] if k.lstrip("-").isdigit() else d[k]
print(d)
' "$@" 2>/dev/null
}

echo "=== 0 登录与身份 ==="
TOKEN=""
for i in 1 2 3 4 5; do
  RESP=$(curl -s -X POST "$B/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"demo@diewei.local\",\"password\":\"demo12345678\",\"deviceId\":\"smoke-quota-$i-0001\",\"deviceName\":\"smoke\",\"platform\":\"WEB\"}")
  TOKEN=$(printf '%s' "$RESP" | jget data accessToken)
  [ -n "$TOKEN" ] && break
  sleep 3
done
[ -n "$TOKEN" ] || { echo "FATAL 登录失败：$RESP"; exit 1; }
H="Authorization: Bearer $TOKEN"
ME=$(curl -s "$B/me" -H "$H")
UID_=$(printf '%s' "$ME" | jget data user id)
TID=$(printf '%s' "$ME" | jget data user tenantId)
AGENT=$(curl -s "$B/agents" -H "$H" | jget data items 0 id)
[ -n "${AGENT:-}" ] || { echo "FATAL 演示账号没有 Agent"; exit 1; }
echo "user=$UID_ tenant=$TID agent=$AGENT"

reserved() { PSQL "SELECT reserved_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'"; }
term_count() { PSQL "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key IN ('chat:$1:settle','chat:$1:release')"; }
term_keys() { PSQL "SELECT coalesce(string_agg(idempotency_key, ','),'-') FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key LIKE 'chat:$1:%'"; }
newconv() {
  curl -s -X POST "$B/conversations" -H "$H" -H 'Content-Type: application/json' \
    -d "{\"agentId\":$AGENT,\"title\":\"$1\"}" | jget data id
}
send() {
  curl -s -X POST "$B/conversations/$1/messages" -H "$H" -H 'Content-Type: application/json' \
    -H "Idempotency-Key: $2" -d "{\"content\":\"$3\",\"stream\":true}"
}

# 基线：先把之前跑剩的陈旧预扣清掉，否则 reserved 不为 0，后面所有「回到基线」都无从判断
bash database/scripts/reconcile_quota_reservations.sh --apply --max-age-minutes 30 > /tmp/smoke_quota_reconcile.txt 2>&1
BASE=$(reserved)
chk "基线 reserved=0（陈旧预扣已对账）" "$BASE" "0"
WATERMARK=$(PSQL "SELECT coalesce(max(id), 0) FROM quota_transaction")
echo "流水水位 id=$WATERMARK"

echo
echo "=== 1 PENDING 取消：恰好一次 RELEASE ==="
K1="sq1-$(date +%s)"
C1=$(newconv "smoke-quota-1")
A1=$(send "$C1" "$K1" "这条只取票据不消费，用来验证取消退额度" | jget data assistantMessageId)
chk "预扣已产生" "$(PSQL "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key='chat:$K1'")" "1"
chk "预扣确实占住了额度" "$(reserved)" "2048"
chk "取消返回 200" "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$B/messages/$A1/cancel" -H "$H")" "200"
sleep 1
chk "消息落 CANCELLED" "$(PSQL "SELECT status FROM message WHERE id=$A1 AND tenant_id=$TID")" "CANCELLED"
chk "终态流水恰好 1 条" "$(term_count "$K1")" "1"
chk "是 RELEASE 不是 SETTLE" "$(PSQL "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key='chat:$K1:release'")" "1"
chk "重复取消幂等（仍 200）" "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$B/messages/$A1/cancel" -H "$H")" "200"
sleep 1
chk "重复取消未多写流水" "$(term_count "$K1")" "1"
chk "reserved 回到基线" "$(reserved)" "$BASE"

echo
echo "=== 2 连上 SSE 后取消：恰好一次 SETTLE（取消不等于退款）==="
K2="sq2-$(date +%s)"
C2=$(newconv "smoke-quota-2")
J2=$(send "$C2" "$K2" "请写一段两百字左右的散文，主题是秋天的傍晚，要具体一点")
A2=$(printf '%s' "$J2" | jget data assistantMessageId)
TK=$(printf '%s' "$J2" | jget data streamTicket)
[ -n "${TK:-}" ] || { echo "FATAL 没拿到票据：$J2"; exit 1; }
curl -s -N --max-time 4 "$B/conversations/$C2/messages/stream?ticket=$TK" > /tmp/smoke_quota_sse.txt 2>&1 &
SPID=$!
sleep 1.2
curl -s -X POST "$B/messages/$A2/cancel" -H "$H" > /dev/null
wait $SPID 2>/dev/null
sleep 3
chk "消息落 CANCELLED" "$(PSQL "SELECT status FROM message WHERE id=$A2 AND tenant_id=$TID")" "CANCELLED"
chk "终态流水恰好 1 条" "$(term_count "$K2")" "1"
chk "是 SETTLE（按实际用量结算，不退款）" "$(PSQL "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key='chat:$K2:settle'")" "1"
chk "reserved 回到基线" "$(reserved)" "$BASE"

echo
echo "=== 3 陈旧 STREAMING 被回收器接管 ==="
K3="sq3-$(date +%s)"
C3=$(newconv "smoke-quota-3")
A3=$(send "$C3" "$K3" "这条会被伪造成卡死" | jget data assistantMessageId)
chk "预扣已产生" "$(reserved)" "2048"
# trg_message_updated_at 是 BEFORE UPDATE，会把 updated_at 强行改成 now()，
# 所以要把时间戳倒退必须临时停掉它。这是测试环境专有的手法，不进生产路径。
PSQL "ALTER TABLE message DISABLE TRIGGER trg_message_updated_at" > /dev/null
PSQL "UPDATE message SET status='STREAMING', updated_at = now() - interval '20 minutes' WHERE id=$A3 AND tenant_id=$TID" > /dev/null
PSQL "ALTER TABLE message ENABLE TRIGGER trg_message_updated_at" > /dev/null
chk "已伪造成 20 分钟前卡在 STREAMING" \
  "$(PSQL "SELECT status FROM message WHERE id=$A3 AND tenant_id=$TID")" "STREAMING"
REAPED=0
for i in $(seq 1 120); do
  [ "$(PSQL "SELECT status FROM message WHERE id=$A3 AND tenant_id=$TID")" = "FAILED" ] && { REAPED=1; echo "  第 ${i}s 被回收"; break; }
  sleep 1
done
chk "陈旧 STREAMING 已被回收" "$REAPED" "1"
chk "回收写了错误码 1305" "$(PSQL "SELECT error_code FROM message WHERE id=$A3 AND tenant_id=$TID")" "1305"
chk "终态流水恰好 1 条" "$(term_count "$K3")" "1"
chk "reserved 回到基线" "$(reserved)" "$BASE"

echo
echo "=== 4 本次运行内不存在「同一笔预扣被终结两次」 ==="
# 只看本次运行产生的流水：quota_transaction 是只追加表（trg_quota_transaction_append_only），
# 修复前留下的那条历史双重终结（276 RELEASE + 277 SETTLE）删不掉也改不了，
# 把它算进来会让这条断言永远红——那是在测历史，不是在测代码。
WATERMARK=${WATERMARK:-0}
echo "  本次运行流水水位 id > $WATERMARK"
DUP=$(PSQL "SELECT count(*) FROM (SELECT tenant_id, regexp_replace(idempotency_key, ':(settle|release)\$', '') AS base, count(*) AS c FROM quota_transaction WHERE tx_type IN ('SETTLE','RELEASE') AND id > $WATERMARK GROUP BY 1,2 HAVING count(*)>1) t")
chk "本次运行无重复终结" "$DUP" "0"
LEGACY=$(PSQL "SELECT count(*) FROM (SELECT tenant_id, regexp_replace(idempotency_key, ':(settle|release)\$', '') AS base, count(*) AS c FROM quota_transaction WHERE tx_type IN ('SETTLE','RELEASE') AND id <= $WATERMARK GROUP BY 1,2 HAVING count(*)>1) t")
echo "  提示：历史遗留的重复终结 $LEGACY 笔（只追加表不可改，已在 D-116 记录成因，账户口径由对账脚本校正）"
chk "全库 available 自洽" "$(PSQL "SELECT count(*) FROM quota_account WHERE available_amount <> total_granted - used_amount - reserved_amount")" "0"

echo
echo "==== 结果 PASS=$PASS FAIL=$FAIL ===="
chmod +x "$0" 2>/dev/null || true
[ "$FAIL" = "0" ] || exit 1
echo "SMOKE_QUOTA_PASSED"