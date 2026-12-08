#!/usr/bin/env bash
# R-ARC-04 扩面压测（B1b）：三条写入路径同时压同一行 quota_account
#   ① 用户同步发消息（MessageService.send → QuotaService.reserve/settle）
#   ② 用户 SSE 流式消息（StreamController → ChatStreamService → 同一 reserve/settle）
#   ③ 管理员调额度（POST /admin/users/{id}/quota/adjust → AdminUserService.adjustQuota，行锁 + 乐观锁）
#
# 核心不变式：available = total_granted - used_amount - reserved_amount 恒等；
# reserved 归零；管理员正调增量之和与 tx 一致；RESERVE/SETTLE 一一配对；无重复幂等键；
# model_usage 无负 token。
#
# 与 stress_quota_concurrency.sh 的区别：那个只压同步 12 并发；这个把 SSE 异步与管理员写入
# 一起打进同一行，专门验「两条写路径从没被同时压过」这个缺口（docs/TODO.md B1b）。
cd /home/wangchong/projects/diewei || exit 1
set -u
ENVF="$PWD/docker/.env"
g() { sed -n "s/^$1=//p" "$ENVF" | head -1; }
PORT=8080
BASE="http://127.0.0.1:$PORT/api/v1"
PASS=0; FAIL=0
check() { if [ "$2" = "$3" ]; then PASS=$((PASS+1)); echo "  PASS $1 ($2)"; else FAIL=$((FAIL+1)); echo "  FAIL $1 期望[$3] 实际[$2]"; fi; }
check_true() { check "$1" "$2" "True"; }

psql() { docker exec diewei-postgres psql -U diewei -d diewei -t -A -c "$1"; }
# jget FILE PATH —— PATH 形如 ["data"]["accessToken"]，用 python 逐段取，不用 eval（eval 嵌套引号会碎）
jget() {
  python3 - "$1" "$2" <<'PY'
import json, sys
path = sys.argv[2]
try:
    d = json.load(open(sys.argv[1]))
except Exception:
    sys.exit(0)
cur = d
for key in path.replace('][', ' ').replace('[', ' ').replace(']', ' ').replace('"', ' ').split():
    try:
        cur = cur[int(key)] if isinstance(cur, list) else cur[key]
    except Exception:
        sys.exit(0)
print(cur)
PY
}

SU_NAME=$(g DIEWEI_ADMIN_USERNAME); SU_PW=$(g DIEWEI_ADMIN_PASSWORD)

echo "== 0 服务探活 =="
H=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/actuator/health" --max-time 5)
check "服务健康" "$H" "200"
if [ "$H" != "200" ]; then echo "服务未起，终止"; exit 1; fi

TS=$(date +%s)
EMAIL="b1b$TS@diewei.local"
PW="Stress12345678"

echo "== 1 注册 + 验证邮箱 + 登录 =="
curl -s -X POST "$BASE/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"B1b压测\"}" >/tmp/_b1b_reg.json
check "注册 code=0" "0" "$(jget /tmp/_b1b_reg.json '["code"]')"
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null
curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"b1bdevice0001\",\"platform\":\"WEB\"}" >/tmp/_b1b_login.json
TOKEN=$(jget /tmp/_b1b_login.json '["data"]["accessToken"]')
check_true "登录拿到 token" "$([ -n "$TOKEN" ] && echo True || echo False)"
AUTH="Authorization: Bearer $TOKEN"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized=lower('$EMAIL')")
TID=$(psql "SELECT tenant_id FROM app_user WHERE id=$UID_")
echo "  userId=$UID_ tenantId=$TID"

echo "== 2 管理员登录 =="
curl -s -X POST "$BASE/admin/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$SU_NAME\",\"password\":\"$SU_PW\"}" >/tmp/_b1b_admin.json
ADM=$(jget /tmp/_b1b_admin.json '["data"]["accessToken"]')
check_true "管理员登录拿到 token" "$([ -n "$ADM" ] && echo True || echo False)"
AAUTH="Authorization: Bearer $ADM"

echo "== 3 建 Agent + 会话 =="
curl -s -X POST "$BASE/agents" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"name":"B1b助手","identityText":"你是额度并发压测助手，回答不超过 8 字。"}' >/tmp/_b1b_agent.json
AGENT=$(jget /tmp/_b1b_agent.json '["data"]["id"]')
check_true "建 Agent" "$([ -n "$AGENT" ] && echo True || echo False)"
curl -s -X POST "$BASE/conversations" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"agentId\":$AGENT,\"title\":\"B1b压测\"}" >/tmp/_b1b_conv.json
CONV=$(jget /tmp/_b1b_conv.json '["data"]["id"]')
check_true "建会话" "$([ -n "$CONV" ] && echo True || echo False)"

# 让账户有足够额度，避免 32 并发把免费额度打穿导致全 1702，掩盖并发本身的问题
psql "UPDATE quota_account SET total_granted = total_granted + 500000, available_amount = available_amount + 500000 WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'" >/dev/null

BEFORE=$(psql "SELECT total_granted||'|'||used_amount||'|'||reserved_amount||'|'||available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
echo "  压测前 total|used|reserved|avail = $BEFORE"
TB=$(echo "$BEFORE" | cut -d'|' -f1)

# =====================================================================
# 四路并发同时开打：
#   A. 16 条同步消息
#   B. 16 条 SSE 流式消息（拿票据 → 开流消费）
#   C. 10 次管理员正调（每次 +1000）
#   D. 6 次管理员负调（每次 -500）
# 全部指向同一 (tenant,user,TOKEN) 账户行。
# =====================================================================
echo "== 4 四路并发：同步×16 + SSE×16 + 管理员正调×10 + 负调×6 =="
SYNC_N=16; SSE_N=16; ADJ_POS_N=10; ADJ_NEG_N=6
: >/tmp/_b1b_pids.txt
: >/tmp/_b1b_adj_results.txt

# A. 同步消息
for i in $(seq 1 $SYNC_N); do
  (
    curl -s -X POST "$BASE/conversations/$CONV/messages" -H "$AUTH" -H 'Content-Type: application/json' \
      -H "Idempotency-Key: b1b-sync-$TS-$i" \
      -d "{\"content\":\"同步并发第 $i 条：一句话说明配额。\",\"stream\":false}" \
      -o "/tmp/_b1b_sync_$i.json" --max-time 120
  ) &
  echo $! >>/tmp/_b1b_pids.txt
done

# B. SSE 流式消息（每条：先 stream=true 拿票据，再只凭票据开流消费到关闭）
for i in $(seq 1 $SSE_N); do
  (
    curl -s -m 60 -X POST "$BASE/conversations/$CONV/messages" -H "$AUTH" -H 'Content-Type: application/json' \
      -H "Idempotency-Key: b1b-sse-$TS-$i" \
      -d "{\"content\":\"流式并发第 $i 条：数到三。\",\"stream\":true}" \
      -o "/tmp/_b1b_sse_ticket_$i.json" --max-time 60
    SURL=$(jget "/tmp/_b1b_sse_ticket_$i.json" '["data"]["streamUrl"]' 2>/dev/null)
    if [ -n "$SURL" ] && [ "$SURL" != "None" ]; then
      # 注意：streamUrl 自带 /api/v1 前缀，而 $BASE 已含 /api/v1，故拼 $PORT 而不是 $BASE
      curl -sN -m 90 "http://127.0.0.1:$PORT$SURL" -o "/tmp/_b1b_sse_evt_$i.txt" 2>/dev/null
    fi
  ) &
  echo $! >>/tmp/_b1b_pids.txt
done

# C. 管理员正调 +1000 × 10
for i in $(seq 1 $ADJ_POS_N); do
  (
    R=$(curl -s -X POST "$BASE/admin/users/$UID_/quota/adjust" -H "$AAUTH" -H 'Content-Type: application/json' \
      -H "Idempotency-Key: b1b-adjpos-$TS-$i" \
      -d '{"quotaType":"TOKEN","amount":1000,"reason":"B1b 并发压测正调"}' --max-time 30)
    echo "$R" >>/tmp/_b1b_adj_results.txt
  ) &
  echo $! >>/tmp/_b1b_pids.txt
done

# D. 管理员负调 -500 × 6
for i in $(seq 1 $ADJ_NEG_N); do
  (
    R=$(curl -s -X POST "$BASE/admin/users/$UID_/quota/adjust" -H "$AAUTH" -H 'Content-Type: application/json' \
      -H "Idempotency-Key: b1b-adjneg-$TS-$i" \
      -d '{"quotaType":"TOKEN","amount":-500,"reason":"B1b 并发压测负调"}' --max-time 30)
    echo "$R" >>/tmp/_b1b_adj_results.txt
  ) &
  echo $! >>/tmp/_b1b_pids.txt
done

# 逐个精确等待（避免裸 wait 撞上挂住的连接导致脚本永不退出）
while read -r p; do wait "$p" 2>/dev/null; done </tmp/_b1b_pids.txt
echo "  四路并发已全部返回"

echo "== 5 统计响应 =="
SYNC_OK=0
for i in $(seq 1 $SYNC_N); do
  C=$(jget "/tmp/_b1b_sync_$i.json" '["code"]' 2>/dev/null || echo ERR)
  [ "$C" = "0" ] && SYNC_OK=$((SYNC_OK+1))
done
echo "  同步成功=$SYNC_OK / $SYNC_N"

SSE_TICKET_OK=0; SSE_DONE=0
for i in $(seq 1 $SSE_N); do
  T=$(jget "/tmp/_b1b_sse_ticket_$i.json" '["code"]' 2>/dev/null || echo ERR)
  [ "$T" = "0" ] && SSE_TICKET_OK=$((SSE_TICKET_OK+1))
  if [ -f "/tmp/_b1b_sse_evt_$i.txt" ] && grep -q '^event:done' "/tmp/_b1b_sse_evt_$i.txt" 2>/dev/null; then
    SSE_DONE=$((SSE_DONE+1))
  fi
done
echo "  SSE 发票据成功=$SSE_TICKET_OK / $SSE_N，消费到 done=$SSE_DONE / $SSE_N"

ADJ_OK=0; ADJ_CONFLICT=0; ADJ_RATELIMIT=0; ADJ_OTHER=0
while read -r line; do
  [ -z "$line" ] && continue
  C=$(printf '%s' "$line" | python3 -c 'import json,sys;print(json.load(sys.stdin).get("code"))' 2>/dev/null || echo ERR)
  case "$C" in
    0) ADJ_OK=$((ADJ_OK+1)) ;;
    1105) ADJ_CONFLICT=$((ADJ_CONFLICT+1)) ;;   # CONFLICT 乐观锁冲突（预期可能发生，正常）
    1005) ADJ_RATELIMIT=$((ADJ_RATELIMIT+1)) ;; # 后台写接口限流（预期：并发打后台写会触发，正常）
    *) ADJ_OTHER=$((ADJ_OTHER+1)); echo "    非预期调整响应 code=$C: $(printf '%s' "$line" | head -c 160)" ;;
  esac
done </tmp/_b1b_adj_results.txt
echo "  管理员调整 成功=$ADJ_OK 冲突=$ADJ_CONFLICT 限流=$ADJ_RATELIMIT 其他=$ADJ_OTHER / 共 $((ADJ_POS_N+ADJ_NEG_N))"

# 并发下只允许：成功 / 乐观锁冲突(1105) / 后台写限流(1005)。出现 500 或其它错误码即失败。
check "管理员调整无 500/未知错误（允许 1105 冲突、1005 限流）" "$ADJ_OTHER" "0"
check_true "至少有一条同步成功" "$([ "$SYNC_OK" -ge 1 ] && echo True || echo False)"
check_true "至少有一条 SSE 消费到 done" "$([ "$SSE_DONE" -ge 1 ] && echo True || echo False)"
# SSE 并发上限是 3：16 条里应恰有不少于 1 条跑完，其余 1310 被拒
check_true "SSE 消费到 done 至少 1 条（并发上限 3 下正常）" "$([ "$SSE_DONE" -ge 1 ] && echo True || echo False)"
# 成功的调整次数决定 total_granted / used_amount 的期望增量
echo "  （成功调整=$ADJ_OK）"

echo "== 6 核对不变式 =="
ROW=$(psql "SELECT total_granted||'|'||used_amount||'|'||reserved_amount||'|'||available_amount||'|'||version_no FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
TOT=$(echo "$ROW" | cut -d'|' -f1); USED=$(echo "$ROW" | cut -d'|' -f2)
RES=$(echo "$ROW" | cut -d'|' -f3); AVAIL=$(echo "$ROW" | cut -d'|' -f4); VER=$(echo "$ROW" | cut -d'|' -f5)
echo "  total=$TOT used=$USED reserved=$RES available=$AVAIL version=$VER"
CALC=$((TOT - USED - RES))
check "available = total - used - reserved（恒等式）" "$AVAIL" "$CALC"
check "reserved 归零（无悬挂预扣）" "$RES" "0"
check_true "used 非负" "$([ "$USED" -ge 0 ] && echo True || echo False)"
check_true "available 非负" "$([ "$AVAIL" -ge 0 ] && echo True || echo False)"

echo "== 7 管理员调整的增量与流水一致 =="
# 成功落库的 ADMIN_ADJUST 流水：正调之和、负调之和
ADJ_POS_SUM=$(psql "SELECT COALESCE(sum(amount),0) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='ADJUST' AND amount > 0 AND idempotency_key LIKE 'admin:adjust:b1b-adjpos-$TS%'")
ADJ_NEG_SUM=$(psql "SELECT COALESCE(sum(amount),0) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='ADJUST' AND amount < 0 AND idempotency_key LIKE 'admin:adjust:b1b-adjneg-$TS%'")
DOCTYPE=$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='ADJUST' AND idempotency_key LIKE 'admin:adjust:b1b-adj%-$TS%'")
echo "  已落库调整流水条数=$DOCTYPE 正调之和=$ADJ_POS_SUM 负调之和=$ADJ_NEG_SUM"
# 每个 idempotency_key 只能有一条（ux_quota_tx_idem 保证，但要显式验）
DUPADJ=$(psql "SELECT count(*) FROM (SELECT idempotency_key FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key LIKE 'admin:adjust:b1b-%' GROUP BY idempotency_key HAVING count(*)>1) t")
check "无重复调整幂等键（ux_quota_tx_idem 生效）" "$DUPADJ" "0"
# 落库调整条数 == 响应成功条数（没有「响应说成功但流水没写」或反之）
check "落库调整条数 = 响应成功条数" "$DOCTYPE" "$ADJ_OK"
# total_granted 的净增量 = 正调之和（负调走 used_amount，不动 total_granted）
EXPECTED_TOTAL=$((TB + ADJ_POS_SUM))
check "total_granted = 初值 + 正调之和（负调不动授予额）" "$TOT" "$EXPECTED_TOTAL"

echo "== 8 流水配对 + 无重复键 + 无负 token =="
NRS=$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND tx_type='RESERVE'")
NST=$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND tx_type='SETTLE'")
echo "  RESERVE=$NRS SETTLE=$NST"
# 每条成功同步/流式消息都应产生一对 RESERVE+SETTLE；允许因上游抖动失败的条目没有 SETTLE
check_true "RESERVE≥SETTLE（失败轮只有预扣没有结算）" "$([ "$NRS" -ge "$NST" ] && echo True || echo False)"
DUPTX=$(psql "SELECT count(*) FROM (SELECT idempotency_key FROM quota_transaction WHERE tenant_id=$TID AND idempotency_key IS NOT NULL GROUP BY idempotency_key HAVING count(*)>1) t")
check "全表无重复幂等键" "$DUPTX" "0"
BAD=$(psql "SELECT count(*) FROM model_usage WHERE tenant_id=$TID AND user_id=$UID_ AND (total_tokens < 0 OR prompt_tokens < 0 OR completion_tokens < 0)")
check "model_usage 无负 token" "$BAD" "0"

echo "== 9 悬挂预扣核查（PEL/事务视角无法直接查，退化为 reserved 恒 0 已验）=="
# 额外：并发结束后再发一条同步消息，确认账户仍可用（没有因并发损坏而永久 1702/500）
sleep 1
curl -s -X POST "$BASE/conversations/$CONV/messages" -H "$AUTH" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: b1b-after-$TS" \
  -d '{"content":"并发结束后健康检查","stream":false}' -o /tmp/_b1b_after.json --max-time 120
AFTER_CODE=$(jget /tmp/_b1b_after.json '["code"]')
AFTER_ROW=$(psql "SELECT total_granted||'|'||used_amount||'|'||reserved_amount||'|'||available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
echo "  并发后再发一条 code=$AFTER_CODE；账户=$AFTER_ROW"
check "并发后账户仍可用（code=0 或额度类明确码，不是 500）" "$( [ "$AFTER_CODE" = "0" ] || [ "$AFTER_CODE" = "1702" ] && echo True || echo False )" "True"
A_ROW=$AFTER_ROW
A_TOT=$(echo "$A_ROW" | cut -d'|' -f1); A_USED=$(echo "$A_ROW" | cut -d'|' -f2)
A_RES=$(echo "$A_ROW" | cut -d'|' -f3); A_AVAIL=$(echo "$A_ROW" | cut -d'|' -f4)
check "收尾后恒等式仍成立" "$A_AVAIL" "$((A_TOT - A_USED - A_RES))"
check "收尾后 reserved 仍 0" "$A_RES" "0"

echo
echo "PASS=$PASS FAIL=$FAIL"
[ "$FAIL" = "0" ] && echo "R_ARC_04_B1B_PASSED" || echo "R_ARC_04_B1B_FAILED"
