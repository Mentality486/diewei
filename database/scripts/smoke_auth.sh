#!/usr/bin/env bash
# 认证纵向切片冒烟（阶段 6 第 1 批）。
# 端口刻意用 18099：18080 被本机另一个 Java 应用占用过，
# 探活请求会打到别人身上并返回 404/401，看起来像自己的服务坏了。
set -uo pipefail
PORT=18099
BASE="http://127.0.0.1:$PORT"
LOG=/tmp/_auth_smoke.log
cd /home/wangchong/projects/diewei/diewei-server || exit 1

if ss -lnt "sport = :$PORT" 2>/dev/null | grep -q LISTEN; then
  echo "FATAL: 端口 $PORT 已被占用，先换一个端口再跑"
  exit 1
fi

rm -f "$LOG"
# 密钥与数据库口令一律走环境变量，不在脚本里写死（AGENTS.md §5.6）；
# 本地值从 docker/.env 读，那份文件本身已被 .gitignore 排除。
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

# 开测前清掉所有限流计数键。
#
# 不清的后果：auth.register 是 10 次/小时/IP，连跑两轮同一台机器就会在第 2 轮被挡住，
# 表现为「注册失败 1005」——限流本身工作正常，但整条认证链路的断言全部连锁失败，
# 看起来像是账号体系坏了。限流状态属于测试夹具，不是业务数据；
# 只删 diewei:rl: 前缀，不 FLUSHDB（开发库里还有验证码、会话等真实业务键）。
RL_CLEARED=0
while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
  RL_CLEARED=$((RL_CLEARED+1))
done < <(docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
           --scan --pattern 'diewei:rl:*' 2>/dev/null)
echo "已清理限流键：$RL_CLEARED 个"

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

pass=0; fail=0
check() { # name expected actual
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}

echo "=== 1 健康检查 ==="
# "Started DieweiApplication" 打出后健康端点还有极短的瞬时 503（Web 服务器已接流量，
# 但就绪探针的下游依赖检查尚未全部完成）。这里最多等 15 秒，而不是把瞬时状态当失败。
HEALTH=0
for i in $(seq 1 15); do
  HEALTH=$(curl -s -o /tmp/_health.json -w '%{http_code}' "$BASE/actuator/health")
  [ "$HEALTH" = "200" ] && break
  sleep 1
done
check "actuator/health" 200 "$HEALTH"
if [ "$HEALTH" != "200" ]; then cat /tmp/_health.json; echo; fi

EMAIL="smoke$(date +%s)@example.com"
PW="SmokePass123"
# 取脚本开始的 UTC 时刻作为审计行的下界：只校验本次运行产生的行，
# 不追改历史（第 1 批漏写 request_id 的 39 行属数据修复，不在代码修复范围内）。
SMOKE_SINCE=$(date -u +'%Y-%m-%d %H:%M:%S')

echo "=== 2 注册 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"冒烟用户\",\"deviceName\":\"wsl\",\"platform\":\"WEB\"}")
echo "$BODY"
check "注册 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "注册 needEmailVerify=true" "True" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["needEmailVerify"])' 2>/dev/null)"
check "注册 verifyExpiresIn=600" "600" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["verifyExpiresIn"])' 2>/dev/null)"

echo "=== 3 重复注册应 1101 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"displayName\":\"冒烟用户\"}")
check "重复注册 1101" "1101" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 4 弱密码：1001（DTO 长度校验先拦）或 1102（应用中强度规则）都算通过 ==="
# 契约 1102 只规定「少于 10 位、或不同时含字母与数字」，没要求必须走 1102；
# @Size(min=10) 在 DTO 层先命中就返回 1001，两者都在契约允许范围内。
BODY=$(curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d '{"email":"weak@example.com","password":"short1","displayName":"弱"}')
WEAK_CODE=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)
if [ "$WEAK_CODE" = "1001" ] || [ "$WEAK_CODE" = "1102" ]; then
  echo "PASS  弱密码  (${WEAK_CODE})"
  pass=$((pass+1))
else
  echo "FAIL  弱密码  期望 1001/1102 实际 ${WEAK_CODE}"
  fail=$((fail+1))
fi

echo "=== 5 未验证邮箱登录应 1105 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"smokedevice0001\",\"platform\":\"WEB\"}")
echo "$BODY"
check "未验证登录 1105" "1105" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 6 错误密码应 1002 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"WrongPass123\",\"deviceId\":\"smokedevice0001\",\"platform\":\"WEB\"}")
check "错误密码 1002" "1002" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 7 不存在的邮箱登录应 1002（不区分） ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d '{"email":"nobody@example.com","password":"WrongPass123"}')
check "不存在邮箱 1002" "1002" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 8 未登录访问 /me 应 401 ==="
check "/me 未登录" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/v1/me")"

echo "=== 9 直接从库里取验证码（开发态 mail_send_log 不含码，只能查 Redis 无果则跳过） ==="
echo "（验证码只存在 Redis，本脚本不解密，改由第 10 步用 SQL 直置 email_verified 继续链路）"

echo "=== 10 直接把该用户置为已验证，然后登录 ==="
docker exec diewei-postgres psql -U diewei -d diewei -c \
  "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL')" >/dev/null 2>&1
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"smokedevice0001\",\"deviceName\":\"wsl\",\"platform\":\"WEB\"}")
echo "$BODY"
ACC=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["accessToken"])' 2>/dev/null)
REF=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["refreshToken"])' 2>/dev/null)
check "登录成功 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "登录 expiresIn=900" "900" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["expiresIn"])' 2>/dev/null)"
check "登录 tokenType=Bearer" "Bearer" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["tokenType"])' 2>/dev/null)"

echo "=== 11 带 token 取 /me ==="
BODY=$(curl -s "$BASE/api/v1/me" -H "Authorization: Bearer $ACC")
echo "$BODY" | head -c 800; echo
check "/me code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "/me 有 user.email" "$EMAIL" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["user"]["email"])' 2>/dev/null)"
check "/me 有 settings.themeMode" "SYSTEM" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["settings"]["themeMode"])' 2>/dev/null)"

echo "=== 12 额度摘要（注册赠送 = FREE 套餐月配额，D-089） ==="
# 期望值从库里读，不写死数字：赠送口径按 D-089 改为 subscription_plan(FREE).monthly_token_quota，
# 把 200000 硬编码进脚本的话，以后调套餐档位会连带让这条断言失败，而失败原因看起来像「注册没送额度」。
EXPECT_QUOTA=$(docker exec -i diewei-postgres psql -U diewei -d diewei -t -A \
  -c "SELECT monthly_token_quota FROM subscription_plan WHERE code='FREE' AND deleted_at IS NULL" 2>/dev/null | head -1)
check "/me quota.token.totalGranted=FREE 套餐月配额($EXPECT_QUOTA)" "$EXPECT_QUOTA" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["quota"]["token"]["totalGranted"])' 2>/dev/null)"
check "/me quota.token.availableAmount=FREE 套餐月配额" "$EXPECT_QUOTA" \
  "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["quota"]["token"]["availableAmount"])' 2>/dev/null)"

echo "=== 13 刷新令牌轮换 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/refresh" -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$REF\",\"deviceId\":\"smokedevice0001\"}")
NEWREF=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["refreshToken"])' 2>/dev/null)
check "刷新 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
if [ "$REF" != "$NEWREF" ]; then echo "PASS  刷新后 refreshToken 已轮换"; pass=$((pass+1));
else echo "FAIL  刷新后 refreshToken 未变"; fail=$((fail+1)); fi

echo "=== 14 重放旧 refresh 应 1107 且吊销整族 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/refresh" -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$REF\",\"deviceId\":\"smokedevice0001\"}")
check "重放旧票 1107" "1107" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 15 重放后新票也应失效（整族吊销） ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/refresh" -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$NEWREF\",\"deviceId\":\"smokedevice0001\"}")
check "整族已吊销 1106" "1106" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 16 会话列表 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"smokedevice0001\",\"platform\":\"WEB\"}")
ACC=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["accessToken"])' 2>/dev/null)
BODY=$(curl -s "$BASE/api/v1/auth/sessions" -H "Authorization: Bearer $ACC")
echo "$BODY"
SID=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["items"][0]["id"])' 2>/dev/null)
check "会话列表 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "首条 current=true" "True" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["items"][0]["current"])' 2>/dev/null)"

echo "=== 17 吊销当前会话应 1006 ==="
BODY=$(curl -s -X DELETE "$BASE/api/v1/auth/sessions/$SID" -H "Authorization: Bearer $ACC")
check "吊销当前会话 1006" "1006" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 18 改资料 ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/me/profile" -H "Authorization: Bearer $ACC" \
  -H 'Content-Type: application/json' -d '{"nickname":"小冒","bio":"冒烟测试"}')
check "改资料 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "改资料 nickname" "小冒" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["nickname"])' 2>/dev/null)"

echo "=== 19 改设置（越界应 1001） ==="
BODY=$(curl -s -X PATCH "$BASE/api/v1/me/settings" -H "Authorization: Bearer $ACC" \
  -H 'Content-Type: application/json' -d '{"contextMessageLimit":999}')
check "设置越界 1001" "1001" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
BODY=$(curl -s -X PATCH "$BASE/api/v1/me/settings" -H "Authorization: Bearer $ACC" \
  -H 'Content-Type: application/json' -d '{"themeMode":"DARK","contextMessageLimit":42}')
check "改设置 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "改设置 themeMode" "DARK" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["themeMode"])' 2>/dev/null)"

echo "=== 20 设备注册与列表 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/devices" -H "Authorization: Bearer $ACC" \
  -H 'Content-Type: application/json' \
  -d '{"deviceId":"smokedevice0001","platform":"WEB","deviceModel":"WSL","osVersion":"24.04","appVersion":"1.0.0"}')
echo "$BODY"
check "设备注册 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
DEVID=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["id"])' 2>/dev/null)
BODY=$(curl -s "$BASE/api/v1/devices" -H "Authorization: Bearer $ACC")
check "设备列表 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
check "设备列表条数>=1" "True" "$(echo "$BODY" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["data"]["items"])>=1)')"

echo "=== 21 解绑设备（幂等：再解一次也成功） ==="
BODY=$(curl -s -X DELETE "$BASE/api/v1/devices/$DEVID" -H "Authorization: Bearer $ACC")
check "解绑 code=0" "0" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"
BODY=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/v1/devices/$DEVID" -H "Authorization: Bearer $ACC")
check "重复解绑仍 200" 200 "$BODY"

echo "=== 22 登出后 refresh 失效 ==="
BODY=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PW\",\"deviceId\":\"smokedevice0001\",\"platform\":\"WEB\"}")
ACC2=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["accessToken"])' 2>/dev/null)
REF2=$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["refreshToken"])' 2>/dev/null)
curl -s -X POST "$BASE/api/v1/auth/logout" -H "Authorization: Bearer $ACC2" \
  -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REF2\"}" >/dev/null
BODY=$(curl -s -X POST "$BASE/api/v1/auth/refresh" -H 'Content-Type: application/json' \
  -d "{\"refreshToken\":\"$REF2\"}")
check "登出后刷新 1106" "1106" "$(echo "$BODY" | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)"

echo "=== 23 限流：auth.forgot 5 次/小时/IP，第 6 次必须 429 + Retry-After ==="
# 每次换一个不存在的邮箱，避开 service 层「同邮箱 60 秒一次」的独立限制，
# 这样测的就是限流过滤器本身（按 IP 计数），而不是业务侧的冷却。
#
# 前置清理：限流计数器活在 Redis 里的 1 小时窗口内，脚本连跑两次时第二轮
# 一上来就撞上一轮耗光的桶 —— 那是限流正确工作的表现，但会让断言无法复现。
# 故开测前只删本策略的键（不 FLUSHDB：开发库的 Redis 还有验证码/会话等业务键）。
docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:auth.forgot:*' 2>/dev/null \
  | while read -r k; do
      [ -n "$k" ] && docker exec diewei-redis redis-cli -a "$REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null
    done
RL_LAST=""
RL_CODE=""
for i in 1 2 3 4 5 6; do
  RL_OUT=$(curl -s -D /tmp/_rl_hdr.txt -w '\n%{http_code}' -X POST \
    "$BASE/api/v1/auth/forgot-password" -H 'Content-Type: application/json' \
    -d "{\"email\":\"rl-probe-$i-$(date +%s%N)@example.com\"}")
  RL_LAST=$(echo "$RL_OUT" | tail -1)
  RL_CODE=$(echo "$RL_OUT" | head -n -1 | python3 -c 'import sys,json;print(json.load(sys.stdin)["code"])' 2>/dev/null)
  if [ "$i" -lt 6 ]; then
    check "限流第 $i 次放行(code=0)" "0" "$RL_CODE"
  fi
done
check "第 6 次被限流 HTTP 429" "429" "$RL_LAST"
check "第 6 次错误码 1005" "1005" "$RL_CODE"
RL_RETRY=$(grep -i '^Retry-After:' /tmp/_rl_hdr.txt | tr -d '\r' | awk '{print $2}')
if [ -n "$RL_RETRY" ] && [ "$RL_RETRY" -ge 1 ] 2>/dev/null; then
  echo "PASS  Retry-After 存在且 >=1  (${RL_RETRY}s)"
  pass=$((pass+1))
else
  echo "FAIL  Retry-After 缺失或非法  (${RL_RETRY})"
  fail=$((fail+1))
fi

echo "=== 24 落库核对 ==="
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT 'user='||count(*) FROM app_user WHERE email_normalized=lower('$EMAIL')"
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT 'session_rows='||count(*) FROM user_session WHERE user_id=(SELECT id FROM app_user WHERE email_normalized=lower('$EMAIL'))"
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT 'audit_rows='||count(*) FROM audit_log WHERE action LIKE 'auth.%'"
docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT 'quota_tx='||count(*) FROM quota_transaction WHERE ref_type='SIGNUP'"
# AGENTS.md §6.5 要求 request_id 贯穿日志、model_usage、audit_log。
# 第 1 批漏了这条，历史 39 行全为 NULL —— 这里只查「本次运行产生的行」，
# 把它钉成回归项（历史行不追溯修改，那属于数据修复而非代码修复）。
RID_NULL=$(docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT count(*) FROM audit_log WHERE action LIKE 'auth.%' AND request_id IS NULL AND created_at >= '$SMOKE_SINCE'::timestamptz - interval '5 seconds'")
check "本次审计行 request_id 全部非空" "0" "$RID_NULL"

# V8：会话行必须记下来源。只校验本次运行 Created 的会话，
# 且只要求 ip_address 非空（UA 可能来自 curl 之外的客户端，某些代理不转发）。
IP_NULL=$(docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT count(*) FROM user_session WHERE user_id=(SELECT id FROM app_user WHERE email_normalized=lower('$EMAIL')) AND created_at >= '$SMOKE_SINCE'::timestamptz - interval '5 seconds' AND ip_address IS NULL")
check "本次会话行 ip_address 全部非空" "0" "$IP_NULL"

IP_VALUE=$(docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT coalesce(max(host(ip_address)),'(none)') FROM user_session WHERE user_id=(SELECT id FROM app_user WHERE email_normalized=lower('$EMAIL'))")
check "会话行 IP 是合法地址而非 unknown 占位" "1" "$([ "$IP_VALUE" != "unknown" ] && [ "$IP_VALUE" != "(none)" ] && echo 1 || echo 0)"
echo "SAMPLE_IP=$IP_VALUE"

UA_VALUE=$(docker exec diewei-postgres psql -U diewei -d diewei -tAc \
  "SELECT coalesce(max(user_agent),'(none)') FROM user_session WHERE user_id=(SELECT id FROM app_user WHERE email_normalized=lower('$EMAIL'))")
check "会话行记录了 User-Agent" "1" "$([ "$UA_VALUE" != "(none)" ] && echo 1 || echo 0)"
echo "SAMPLE_UA=$UA_VALUE"

kill $PID 2>/dev/null
wait $PID 2>/dev/null

echo
echo "=== 结果：PASS=$pass FAIL=$fail ==="
if grep -qE "ERROR|Exception" "$LOG"; then
  echo "=== 日志中的异常（前 20 行） ==="
  grep -E "ERROR|Exception" "$LOG" | head -20
fi
exit $fail
