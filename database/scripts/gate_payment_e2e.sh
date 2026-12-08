#!/usr/bin/env bash
# 支付通道端到端验证（D-160）：本地 mock 渠道 + 真后端 + 真签名回调。
# 起点：后端已打包；本脚本自己起一个 18103 实例与两个 mock 渠道，结束清理。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
set -a; . ./docker/.env; set +a
export DIEWEI_DB_PASSWORD="${DB_PASSWORD:-$DIEWEI_DB_PASSWORD}"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"
export AES_MASTER_KEY="$AES_MASTER_KEY"

JAR=diewei-server/diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
PORT=18103
BASE="http://127.0.0.1:$PORT"
PP=/tmp/pp
PASS=0; FAIL=0
ok(){ PASS=$((PASS+1)); echo "  ✔ $1"; }
no(){ FAIL=$((FAIL+1)); echo "  ✘ $1"; }
chk(){ if [ "$2" = "$3" ]; then ok "$1 ($3)"; else no "$1 期望[$3] 实际[$2]"; fi; }
jget(){ python3 - "$1" "$2" <<'PY' 2>/dev/null
import json, sys, re
d = json.load(open(sys.argv[1]))
for key, idx in re.findall(r"\['([^']+)'\]|\[(\d+)\]", sys.argv[2]):
    d = d[int(idx)] if idx else d[key]
print(d)
PY
}

cleanup(){
  [ -n "${SRV:-}" ] && kill "$SRV" 2>/dev/null
  [ -n "${MW:-}" ] && kill "$MW" 2>/dev/null
  [ -n "${MA:-}" ] && kill "$MA" 2>/dev/null
  sleep 1
}
trap cleanup EXIT

echo "== 1. 准备密钥 =="
rm -rf "$PP"; mkdir -p "$PP"
openssl genrsa -out "$PP/merchant_priv.pem" 2048 2>/dev/null
openssl rsa -in "$PP/merchant_priv.pem" -pubout -out "$PP/merchant_pub.pem" 2>/dev/null
openssl genrsa -out "$PP/platform_priv.pem" 2048 2>/dev/null
openssl rsa -in "$PP/platform_priv.pem" -pubout -out "$PP/platform_pub.pem" 2>/dev/null
openssl genrsa -out "$PP/alipay_priv.pem" 2048 2>/dev/null
openssl rsa -in "$PP/alipay_priv.pem" -pubout -out "$PP/alipay_pub.pem" 2>/dev/null
APIV3=$(python3 -c "import secrets,string;print(''.join(secrets.choice(string.ascii_letters+string.digits) for _ in range(32)))")
echo "  密钥就绪 apiv3=${APIV3:0:8}..."

echo "== 2. 起 mock 渠道 =="
nohup python3 database/scripts/payment_mock.py --channel wechat --port 19001 \
  --platform-key "$PP/platform_priv.pem" --apiv3-key "$APIV3" \
  --notify-url "$BASE/api/v1/payments/notify/wechat" > /tmp/mock_wechat.log 2>&1 &
MW=$!
nohup python3 database/scripts/payment_mock.py --channel alipay --port 19002 \
  --alipay-key "$PP/alipay_priv.pem" \
  --notify-url "$BASE/api/v1/payments/notify/alipay" > /tmp/mock_alipay.log 2>&1 &
MA=$!
sleep 2
grep -q listening /tmp/mock_wechat.log && ok "微信 mock 已启动" || no "微信 mock 未启动"
grep -q listening /tmp/mock_alipay.log && ok "支付宝 mock 已启动" || no "支付宝 mock 未启动"

echo "== 3. 起后端（支付已启用） =="
DIEWEI_PAY_NOTIFY_BASE_URL="$BASE" \
DIEWEI_WECHAT_PAY_ENABLED=true DIEWEI_WECHAT_PAY_APP_ID=wxtest DIEWEI_WECHAT_PAY_MCH_ID=1900000001 \
DIEWEI_WECHAT_PAY_SERIAL_NO=MERCHANTSERIAL DIEWEI_WECHAT_PAY_PRIVATE_KEY_PATH="$PP/merchant_priv.pem" \
DIEWEI_WECHAT_PAY_APIV3_KEY="$APIV3" DIEWEI_WECHAT_PAY_PLATFORM_PUBLIC_KEY_PATH="$PP/platform_pub.pem" \
DIEWEI_WECHAT_PAY_BASE_URL="http://127.0.0.1:19001" \
DIEWEI_ALIPAY_ENABLED=true DIEWEI_ALIPAY_APP_ID=alipaytest DIEWEI_ALIPAY_PRIVATE_KEY_PATH="$PP/alipay_priv.pem" \
DIEWEI_ALIPAY_PUBLIC_KEY_PATH="$PP/alipay_pub.pem" DIEWEI_ALIPAY_BASE_URL="http://127.0.0.1:19002/gateway.do" \
nohup java -jar "$JAR" --server.port=$PORT > /tmp/diewei-pay-e2e.log 2>&1 &
SRV=$!
READY=0
for i in $(seq 1 120); do
  kill -0 "$SRV" 2>/dev/null || { echo "后端进程退出"; tail -50 /tmp/diewei-pay-e2e.log; exit 1; }
  if [ "$(curl -s -o /dev/null -w '%{http_code}' $BASE/actuator/health)" = "200" ]; then READY=1; break; fi
  sleep 1
done
chk "后端就绪且 V14 已迁移" "$READY" "1"
[ "$READY" = "1" ] || { tail -60 /tmp/diewei-pay-e2e.log; exit 1; }
echo "  payment_order 表：$(docker exec diewei-postgres psql -U diewei -d diewei -At -c "SELECT to_regclass('public.payment_order');")"

echo "== 4. 登录 demo 用户 =="
curl -s -X POST $BASE/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"demo@diewei.local","password":"demo12345678"}' -o /tmp/e2e_login.json -w '%{http_code}' > /tmp/e2e_login.code
chk "登录 HTTP" "$(cat /tmp/e2e_login.code)" "200"
TOKEN=$(jget /tmp/e2e_login.json "['data']['accessToken']")
[ -n "$TOKEN" ] && ok "拿到 accessToken" || no "无 accessToken"

order_flow(){
  local CH="$1" MOCKPORT="$2" LABEL="$3"
  echo "-- $LABEL 下单 --"
  curl -s -X POST $BASE/api/v1/subscription/orders \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -H "Idempotency-Key: e2e-$CH-$(date +%s%N)" \
    -d '{"planCode":"PRO","billingCycle":"MONTHLY","channel":"'"$CH"'"}' \
    -o /tmp/e2e_order.json -w '%{http_code}' > /tmp/e2e_order.code
  chk "$LABEL 下单 HTTP" "$(cat /tmp/e2e_order.code)" "200"
  local ORDER STATUS AMT PAY
  ORDER=$(jget /tmp/e2e_order.json "['data']['orderNo']")
  STATUS=$(jget /tmp/e2e_order.json "['data']['status']")
  AMT=$(jget /tmp/e2e_order.json "['data']['amountCents']")
  PAY=$(jget /tmp/e2e_order.json "['data']['payPayload']")
  chk "$LABEL 订单状态" "$STATUS" "CREATED"
  chk "$LABEL 金额(分)" "$AMT" "3900"
  [ -n "$PAY" ] && [ "$PAY" != "None" ] && ok "$LABEL 返回支付参数" || no "$LABEL 无支付参数"
  echo "  orderNo=$ORDER"

  echo "-- $LABEL 渠道回调 --"
  curl -s -X POST http://127.0.0.1:$MOCKPORT/_mock/pay -H 'Content-Type: application/json' \
    -d "{\"out_trade_no\":\"$ORDER\",\"amount_cents\":$AMT}" -o /tmp/e2e_notify.json -w '%{http_code}' > /tmp/e2e_notify.code
  local USTAT
  USTAT=$(jget /tmp/e2e_notify.json "['upstream_status']")
  chk "$LABEL 我方回调应答 200" "$USTAT" "200"

  sleep 1
  curl -s $BASE/api/v1/subscription/orders/$ORDER -H "Authorization: Bearer $TOKEN" -o /tmp/e2e_order2.json
  chk "$LABEL 订单已支付" "$(jget /tmp/e2e_order2.json "['data']['status']")" "PAID"

  curl -s $BASE/api/v1/subscription -H "Authorization: Bearer $TOKEN" -o /tmp/e2e_sub.json
  chk "$LABEL 订阅套餐" "$(jget /tmp/e2e_sub.json "['data']['planCode']")" "PRO"
  chk "$LABEL 订阅状态" "$(jget /tmp/e2e_sub.json "['data']['status']")" "ACTIVE"
  chk "$LABEL 计费周期" "$(jget /tmp/e2e_sub.json "['data']['billingCycle']")" "MONTHLY"
  local DBCH
  DBCH=$(docker exec diewei-postgres psql -U diewei -d diewei -At -c "SELECT channel FROM payment_order WHERE order_no='$ORDER'")
  chk "$LABEL 订单落库渠道" "$DBCH" "$CH"
}

order_flow WECHAT 19001 "微信"
order_flow ALIPAY 19002 "支付宝"

echo "== 5. 后台订单列表 =="
curl -s -X POST $BASE/api/v1/admin/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"superadmin","password":"'"$DIEWEI_ADMIN_PASSWORD"'"}' -o /tmp/e2e_admin.json
ATOKEN=$(jget /tmp/e2e_admin.json "['data']['accessToken']")
curl -s "$BASE/api/v1/admin/payments/orders?limit=10" -H "Authorization: Bearer $ATOKEN" -o /tmp/e2e_admin_orders.json -w '%{http_code}' > /tmp/e2e_admin_orders.code
chk "后台订单列表 HTTP" "$(cat /tmp/e2e_admin_orders.code)" "200"
ADMIN_TOTAL=$(jget /tmp/e2e_admin_orders.json "['data']['total']")
if [ "${ADMIN_TOTAL:-0}" -ge 2 ] 2>/dev/null; then ok "后台订单数≥2 (${ADMIN_TOTAL})"; else no "后台订单数≥2 期望[>=2] 实际[$ADMIN_TOTAL]"; fi

echo "== 6. 不可用渠道诚实拒绝 =="
curl -s -X POST $BASE/api/v1/subscription/orders -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: e2e-bad-$(date +%s%N)" \
  -d '{"planCode":"PRO","billingCycle":"MONTHLY","channel":"UNIONPAY"}' \
  -o /tmp/e2e_bad.json -w '%{http_code}' > /tmp/e2e_bad.code
chk "非法渠道被拒(503)" "$(cat /tmp/e2e_bad.code)" "503"
chk "非法渠道错误码 1709" "$(jget /tmp/e2e_bad.json "['code']")" "1709"

echo
echo "===== PAYMENT_E2E PASS=$PASS FAIL=$FAIL ====="
[ "$FAIL" = "0" ] && echo PAYMENT_E2E_PASSED || echo PAYMENT_E2E_FAILED
