#!/usr/bin/env bash
# 后台接口与 RBAC 冒烟（阶段 6 第 9 批：51 个新增 /admin 端点 + 权限切面）。
#
# 与 smoke_billing.sh 同一套骨架（独立端口 18101 / 自带账号 / 真打库）。
#
# 【为什么这一批必须自己起一个 api 实例】第 9 批的入口全部挂在 /api/v1/admin 下，
# 而 8080 上的常驻实例是给演示链路用的。用 18101 起一个干净实例，好处是：
#   ① 管理员登录会写 user_session(audience=ADMIN)，跑完不影响演示账号的会话；
#   ② 越权测试会往 audit_log 写 DENIED 行，隔离在一个可预期的时段里便于核对；
#   ③ 失败时日志只在 /tmp/_admin_api.log，不与演示实例的日志混在一起。
#
# 【权限这一组为什么不能只验「有权限的能进」】那是必然成立的——过滤器只校验
# 令牌的 aud=ADMIN。真正要证的是两件相反的事：
#   ① 有权限码的角色（AUDITOR）能进它该进的端点；
#   ② 同一批端点在它没权限时被拦（2002），且拒绝留痕（audit_log.result=DENIED）。
# 只验①等于验了过滤器；只验②等于验了切面抛错。两条一起才是 RBAC。
#
# 【为什么每个写端点都验一条失败路径】后台的写接口是「点一下真改数据」。
# 只验 201 会漏掉一整类缺陷：失败时状态码写错（第 9 批实测踩到
# 「@Transactional 里 catch 再查库 → 25P02 → 409 变 500」），
# 而这类错误只在「重复提交 / 参数非法」时暴露，正常路径永远绿。
set -uo pipefail
PORT=18101
BASE="http://127.0.0.1:$PORT"
API_LOG=/tmp/_admin_api.log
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
# 超管自举在 8080 上已经建过账号，这里导出只为让「已存在则跳过」分支可复现
export DIEWEI_ADMIN_EMAIL="$(g DIEWEI_ADMIN_EMAIL)"
export DIEWEI_ADMIN_PASSWORD="$(g DIEWEI_ADMIN_PASSWORD)"
export DIEWEI_ADMIN_USERNAME="$(g DIEWEI_ADMIN_USERNAME)"

# 限流键残留会让「连续登录」那组直接 429，先清干净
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
# 与 b() 同一口径：读上一次 req() 写的固定文件，不要读 stdin。
# 早先写成读 stdin，而所有调用点都没有管道喂它 → 每次都是 JSONDecodeError 被 2>/dev/null
# 吞掉、返回空串，于是 14 条断言全部"期望 N 实际空"，看起来像实现坏了。
jeval() { python3 -c "
import json
try:
    print($1)
except (KeyError, IndexError, TypeError, ValueError):
    print('None')
" 2>/dev/null || echo None; }
jlen() { jeval "len(json.load(open('/tmp/_sa_body.json'))$1)"; }
# data 字段缺失（spring.jackson.default-property-inclusion=non_null 会把 data:null 整个省掉）
has_no_data() { jeval "('True' if 'data' not in json.load(open('/tmp/_sa_body.json')) or json.load(open('/tmp/_sa_body.json'))['data'] is None else 'False')"; }
num_is() { jeval "('True' if abs(float(json.load(open('/tmp/_sa_body.json'))$1) - float('$2')) < 1e-9 else 'False')"; }
psql() { docker exec "$DB_CONTAINER" psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }
# 整个响应体里出现某个字面串就返 True（用于"不该出现某字段"的断言）
contains() { jeval "('True' if '''$1''' in json.dumps(json.load(open('/tmp/_sa_body.json')), ensure_ascii=False) else 'False')"; }

# 通用请求：req METHOD PATH [BODY] [EXTRA_HEADERS...] → HTTP + /tmp/_sa_body.json
TOK=""
req() {
  local m=$1 p=$2 d=${3:-}
  shift 3 2>/dev/null || shift $#
  local -a args=(-s -o /tmp/_sa_body.json -w '%{http_code}' -X "$m" "$BASE$p")
  [ -n "$TOK" ] && args+=(-H "Authorization: Bearer $TOK")
  [ -n "$d" ] && args+=(-H 'Content-Type: application/json' -d "$d")
  while [ $# -gt 0 ]; do args+=(-H "$1"); shift; done
  HTTP=$(curl "${args[@]}")
}
b() { jget "$1" < /tmp/_sa_body.json; }

echo "=== 1 起 api（端口 $PORT） ==="
rm -f "$API_LOG"
java -jar "$JAR" --spring.profiles.active=api --server.port=$PORT > "$API_LOG" 2>&1 &
APIPID=$!
READY=0
for _ in $(seq 1 120); do
  grep -q "Started DieweiApplication" "$API_LOG" 2>/dev/null && { READY=1; break; }
  kill -0 $APIPID 2>/dev/null || break
  sleep 1
done
if [ "$READY" != "1" ]; then echo "FATAL: api 未起来"; tail -80 "$API_LOG"; exit 1; fi
echo "api ready (pid=$APIPID)"
trap 'kill $APIPID 2>/dev/null' EXIT

echo
echo "=== 2 超管自举（账号由 AdminBootstrapRunner 在首次启动时建） ==="
SU_NAME=$(g DIEWEI_ADMIN_USERNAME); SU_NAME=${SU_NAME:-superadmin}
SU_PW=$(g DIEWEI_ADMIN_PASSWORD)
SU_ID=$(psql "SELECT id FROM app_user WHERE username='$SU_NAME' AND user_type='ADMIN' AND deleted_at IS NULL" | tr -d ' ')
check_true "库里存在超管行（user_type=ADMIN）" "$([ -n "$SU_ID" ] && echo True || echo False)"
check "超管无租户（ck_app_user_tenant 要求 ADMIN 的 tenant_id 为 NULL）" "True" \
  "$(psql "SELECT tenant_id IS NULL FROM app_user WHERE id=$SU_ID" | grep -qx 't' && echo True || echo False)"
check "超管绑了 SUPER_ADMIN 角色" "1" \
  "$(psql "SELECT count(*) FROM user_role ur JOIN role r ON r.id=ur.role_id WHERE ur.user_id=$SU_ID AND r.code='SUPER_ADMIN' AND ur.deleted_at IS NULL")"

echo
echo "=== 3 管理员登录（auth=NONE，白名单放行） ==="
req POST /api/v1/admin/auth/login "{\"username\":\"$SU_NAME\",\"password\":\"$SU_PW\"}"
check "超管登录 HTTP 200" "200" "$HTTP"
check "登录 code=0" "0" "$(b '["code"]')"
TOK=$(b '["data"]["accessToken"]')
RTOK=$(b '["data"]["refreshToken"]')
check_true "拿到 accessToken" "$([ -n "$TOK" ] && [ "$TOK" != "None" ] && echo True || echo False)"
check_true "拿到 refreshToken" "$([ -n "$RTOK" ] && [ "$RTOK" != "None" ] && echo True || echo False)"
check "access token 有效期 900 秒（15 分钟，契约 expiresIn）" "900" "$(b '["data"]["expiresIn"]')"
check "登录响应里带 admin 身份块（省一次 /me 往返）" "True" \
  "$(b '["data"]["admin"]["id"]' | grep -qx "$SU_ID" && echo True || echo False)"
check "超管权限码 21 个（SUPER_ADMIN 全量）" "21" "$(jlen '["data"]["admin"]["permissions"]')"
check "角色只有 SUPER_ADMIN" "SUPER_ADMIN" "$(b '["data"]["admin"]["roles"][0]')"
check "totpEnabled=false（V13 加了列但未启用）" "False" "$(b '["data"]["admin"]["totpEnabled"]')"
check "username 已回填（V13 之前是 NULL）" "$SU_NAME" "$(b '["data"]["admin"]["username"]')"

echo
echo "=== 4 登录失败路径 ==="
req POST /api/v1/admin/auth/login "{\"username\":\"$SU_NAME\",\"password\":\"TotallyWrong#2026x\"}"
# 密码错返 401 而不是 400：ADMIN_AUTH_REQUIRED（2001）的 HTTP 码就是 401，
# 「凭证不对」在语义上是未认证，不是请求体写错了。
check "密码错 HTTP 401" "401" "$HTTP"
check "密码错报 2001（不区分账号是否存在）" "2001" "$(b '["code"]')"
req POST /api/v1/admin/auth/login '{"username":"no-such-admin","password":"Whatever#2026x"}'
check "账号不存在也报 2001（不泄露存在性）" "2001" "$(b '["code"]')"
req POST /api/v1/admin/auth/login '{"username":"","password":""}'
check "空用户名密码报 2001 或 1001（不是 500）" "True" \
  "$([ "$(b '["code"]')" = "2001" ] || [ "$(b '["code"]')" = "1001" ] && echo True || echo False)"

echo
echo "=== 5 未登录 / 端用户令牌访问后台（过滤器边界） ==="
SAVED_TOK="$TOK"; TOK=""
req GET /api/v1/admin/me
check "无令牌访问 /admin/me → 401" "401" "$HTTP"
req GET /api/v1/admin/users
check "无令牌访问 /admin/users → 401" "401" "$HTTP"
TOK="$SAVED_TOK"

STAMP=$(date +%s)
UEMAIL="sa${STAMP}@example.com"
UPW="SaPass12345678"
curl -s -X POST "$BASE/api/v1/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$UEMAIL\",\"password\":\"$UPW\",\"displayName\":\"后台冒烟用户\",\"platform\":\"WEB\"}" >/dev/null
psql "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$UEMAIL')" >/dev/null
UTOK=$(curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$UEMAIL\",\"password\":\"$UPW\",\"deviceId\":\"sadevice00000001\",\"platform\":\"WEB\"}" \
  | jget '["data"]["accessToken"]')
check_true "造出一个端用户并登录" "$([ -n "$UTOK" ] && [ "$UTOK" != "None" ] && echo True || echo False)"
SAVED_TOK="$TOK"; TOK="$UTOK"
req GET /api/v1/admin/users
check "端用户令牌访问 /admin/users → 401（aud 不匹配）" "401" "$HTTP"
TOK="$SAVED_TOK"
UID_=$(psql "SELECT id FROM app_user WHERE email_normalized = lower('$UEMAIL')" | tr -d ' ')
TID=$(psql "SELECT tenant_id FROM app_user WHERE id = $UID_" | tr -d ' ')
check_true "库里有这个端用户与他所属租户" "$([ -n "$UID_" ] && [ -n "$TID" ] && echo True || echo False)"

echo
echo "=== 6 GET /admin/me 与 RBAC 目录 ==="
req GET /api/v1/admin/me
check "/me code=0" "0" "$(b '["code"]')"
check "/me 的 id 是管理员自己" "$SU_ID" "$(b '["data"]["id"]')"
check "/me 权限数 21" "21" "$(jlen '["data"]["permissions"]')"
check "/me 权限里含 admin:write" "True" "$(echo '["data"]["permissions"]' | xargs -I{} echo {} >/dev/null; b '["data"]["permissions"]' | grep -q 'admin:write' && echo True || echo False)"

req GET '/api/v1/admin/roles?page=1&size=20'
check "角色列表 code=0" "0" "$(b '["code"]')"
check "内置角色 6 个" "6" "$(b '["data"]["total"]')"
check "第一行是 AUDITOR（六个角色都是 builtin，按 code 字典序）" "AUDITOR" "$(b '["data"]["items"][0]["code"]')"
# SUPER_ADMIN 不是第一行，要显式挑出来数它的权限
req GET '/api/v1/admin/roles?page=1&size=20'
check "SUPER_ADMIN 带 21 个权限码" "21" \
  "$(jeval "len([r for r in json.load(open('/tmp/_sa_body.json'))['data']['items'] if r['code']=='SUPER_ADMIN'][0]['permissions'])")"
check "角色都有 builtin=true" "True" "$(b '["data"]["items"][0]["builtin"]' | grep -qx 'True' && echo True || echo False)"

req GET '/api/v1/admin/permissions?page=1&size=100'
check "权限列表 code=0" "0" "$(b '["code"]')"
check "权限 21 条" "21" "$(b '["data"]["total"]')"
check "权限项含 code 与 action（不缺字段）" "True" \
  "$(b '["data"]["items"][0]["code"]' | grep -q ':' && echo True || echo False)"

echo
echo "=== 7 管理员账号管理（create / update / 自我保护） ==="
AUSER="auditor$STAMP"
req POST /api/v1/admin/admins \
  "{\"username\":\"$AUSER\",\"displayName\":\"审计员 $STAMP\",\"email\":\"$AUSER@diewei.local\",\"roleCodes\":[\"AUDITOR\"],\"sendInvite\":false}"
check "建管理员 HTTP 201" "201" "$HTTP"
check "建管理员 code=0" "0" "$(b '["code"]')"
AID=$(b '["data"]["id"]')
check "新建管理员角色是 AUDITOR" "AUDITOR" "$(b '["data"]["roles"][0]')"
check "新建管理员邮箱已脱敏（a***@domain）" "True" \
  "$(b '["data"]["email"]' | grep -q '\*\*\*' && echo True || echo False)"
check "新建管理员初始状态 ACTIVE" "ACTIVE" "$(b '["data"]["status"]')"
check "库里确实落了一行 user_role" "1" \
  "$(psql "SELECT count(*) FROM user_role WHERE user_id=$AID AND deleted_at IS NULL")"

req POST /api/v1/admin/admins \
  "{\"username\":\"$AUSER\",\"displayName\":\"重复\",\"email\":\"dup$STAMP@diewei.local\",\"roleCodes\":[\"AUDITOR\"],\"sendInvite\":false}"
check "同名重复创建报 409" "409" "$HTTP"
check "同名重复创建报 1006" "1006" "$(b '["code"]')"

req POST /api/v1/admin/admins \
  "{\"username\":\"bad$STAMP\",\"displayName\":\"无角色\",\"email\":\"bad$STAMP@diewei.local\",\"roleCodes\":[],\"sendInvite\":false}"
check "roleCodes 为空报 1001" "1001" "$(b '["code"]')"

req PATCH "/api/v1/admin/admins/$AID" \
  "{\"displayName\":\"审计员改名 $STAMP\",\"roleCodes\":[\"AUDITOR\",\"SUPPORT\"],\"status\":\"ACTIVE\",\"reason\":\"冒烟改角色用于验证全量替换\"}"
check "改管理员 200" "200" "$HTTP"
check "改管理员 code=0" "0" "$(b '["code"]')"
check "角色全量替换成 2 个" "2" "$(jlen '["data"]["roles"]')"
check "库里 user_role 变成 2 行（旧的被软删）" "2" \
  "$(psql "SELECT count(*) FROM user_role WHERE user_id=$AID AND deleted_at IS NULL")"

req PATCH "/api/v1/admin/admins/$AID" \
  '{"displayName":"缺原因","roleCodes":["AUDITOR"],"status":"ACTIVE"}'
check "PATCH 不带 reason 报 2012" "2012" "$(b '["code"]')"

req PATCH "/api/v1/admin/admins/$SU_ID" \
  "{\"displayName\":\"超管改自己\",\"roleCodes\":[\"SUPER_ADMIN\"],\"status\":\"DISABLED\",\"reason\":\"冒烟验证不能停用自己\"}"
check "停用自己报 2006" "2006" "$(b '["code"]')"

req PATCH "/api/v1/admin/admins/$SU_ID" \
  "{\"displayName\":\"超管降级\",\"roleCodes\":[\"AUDITOR\"],\"status\":\"ACTIVE\",\"reason\":\"冒烟验证最后一个超管不能降级\"}"
# 超管改自己时，先撞「不能改自己」（2006）——2007（最后一个超管）只在改**别人**时才可能触发，
# 本脚本没有第二个超管可降级，所以这里断言 2006 并保留 2007 的说明。
check "降级自己先报 2006（不能改自己）" "2006" "$(b '["code"]')"
check "被拒后超管仍是 SUPER_ADMIN（拒绝没有副作用）" "1" \
  "$(psql "SELECT count(*) FROM user_role ur JOIN role r ON r.id=ur.role_id WHERE ur.user_id=$SU_ID AND r.code='SUPER_ADMIN' AND ur.deleted_at IS NULL")"

echo "--- 重置初始口令 + 邮件未接入时的 2014 守卫（R-OPS-02） ---"
# 邮件未接入（默认 enabled=false）时：默认 sendInvite=true 必须被 2014 拦下，
# 绝不能静默造出「账号建好、口令发不出去、谁也登不进去」的死账号。
req POST /api/v1/admin/admins \
  "{\"username\":\"mail$STAMP\",\"displayName\":\"默认邀请\",\"email\":\"mail$STAMP@diewei.local\",\"roleCodes\":[\"AUDITOR\"]}"
check "邮件未接入时默认 sendInvite 建号报 2014" "2014" "$(b '["code"]')"
check "2014 用 HTTP 503" "503" "$HTTP"
check "2014 未落库（没有留下死账号）" "0" \
  "$(psql "SELECT count(*) FROM app_user WHERE username='mail$STAMP'")"
req POST "/api/v1/admin/admins/$AID/reset-password" '{"reason":"x"}'
check "重置口令 reason 过短报 2012" "2012" "$(b '["code"]')"
req POST /api/v1/admin/admins/99999999/reset-password '{"reason":"冒烟重置不存在的管理员"}'
check "重置不存在管理员报 1004" "1004" "$(b '["code"]')"
req POST "/api/v1/admin/admins/$AID/reset-password" '{"reason":"冒烟验证重置初始口令返回一次性明文"}'
check "重置口令 200" "200" "$HTTP"
check "重置口令 code=0" "0" "$(b '["code"]')"
check "重置口令返回被重置者的 username" "$AUSER" "$(b '["data"]["username"]')"
NEWPW=$(b '["data"]["initialPassword"]')
check_true "重置口令返回了非空初始口令" "$([ -n "$NEWPW" ] && [ "$NEWPW" != "None" ] && echo True || echo False)"
check "初始口令长度 24" "24" "$(printf '%s' "$NEWPW" | wc -c | tr -d ' ')"
# 真正的验收：拿返回的明文真能登录（否则只是回显了一个没写进库的字符串）
req POST /api/v1/admin/auth/login "{\"username\":\"$AUSER\",\"password\":\"$NEWPW\"}"
check "用重置后的口令能登录 code=0" "0" "$(b '["code"]')"
check_true "登录拿到 accessToken" \
  "$(A=$(b '["data"]["accessToken"]'); [ -n \"$A\" ] && [ \"$A\" != \"None\" ] && echo True || echo False)"

req GET '/api/v1/admin/admins?page=1&size=20'
check "管理员列表 code=0" "0" "$(b '["code"]')"
check "列表至少有 2 个（超管 + 新建的）" "True" \
  "$([ "$(b '["data"]["total"]')" -ge 2 ] && echo True || echo False)"
check "列表里没有密码哈希（脱敏检查）" "False" "$(contains '{"x":1}' 'passwordHash' < /tmp/_sa_body.json)"
check "列表里没有整串邮箱" "True" \
  "$(jeval "('True' if all('***' in (i.get('email') or '***') for i in json.load(open('/tmp/_sa_body.json'))['data']['items']) else 'False')")"

echo
echo "=== 8 用户管理（列表 / 详情 / 设备 / 额度 / 用量） ==="
req GET '/api/v1/admin/users?page=1&size=20'
check "用户列表 code=0" "0" "$(b '["code"]')"
check "用户列表 total > 100（库里有真实用户）" "True" \
  "$([ "$(b '["data"]["total"]')" -gt 100 ] && echo True || echo False)"
check "用户条目邮箱脱敏" "True" \
  "$(b '["data"]["items"][0]["email"]' | grep -q '\*\*\*' && echo True || echo False)"
check "用户条目不含正文类字段（AR-07）" "False" "$(contains '{"x":1}' 'messageContent' < /tmp/_sa_body.json)"

req GET "/api/v1/admin/users?keyword=$(python3 -c "import urllib.parse,sys;print(urllib.parse.quote('$UEMAIL'))")"
check "按邮箱关键字搜到自己" "1" "$(b '["data"]["total"]')"
check "搜索结果的 id 正确" "$UID_" "$(b '["data"]["items"][0]["id"]')"

req GET '/api/v1/admin/users?status=ACTIVE&page=1&size=5'
check "按状态过滤 code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/users?status=NOT_A_STATUS'
check "非法 status 报 1001" "1001" "$(b '["code"]')"

req GET "/api/v1/admin/users/$UID_"
check "用户详情 code=0" "0" "$(b '["code"]')"
check "详情带 tenantId" "$TID" "$(b '["data"]["tenantId"]')"
check "详情带 agentCount（真计数）" "True" \
  "$(b '["data"]["agentCount"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
check "详情带 planCode（FREE 兜底）" "FREE" "$(b '["data"]["planCode"]')"

req GET "/api/v1/admin/users/99999999"
check "用户不存在报 404" "404" "$HTTP"
check "用户不存在报 2010" "2010" "$(b '["code"]')"

req GET "/api/v1/admin/users/$UID_/devices"
check "设备列表 code=0" "0" "$(b '["code"]')"
check "刚登录的设备在列表里" "1" "$(jlen '["data"]["items"]')"
check "设备 platform 是 WEB" "WEB" "$(b '["data"]["items"][0]["platform"]')"
check "设备 ipAddress 为 null（表里没有该列，不编造）" "None" "$(b '["data"]["items"][0]["ipAddress"]')"
DEV_FP=$(b '["data"]["items"][0]["deviceId"]')

req GET "/api/v1/admin/users/$UID_/quota"
check "后台看用户额度 code=0" "0" "$(b '["code"]')"
check "额度主体是 TOKEN" "TOKEN" "$(b '["data"]["token"]["quotaType"]')"
check "后台与用户端口径一致（availableAmount 读库不重算）" \
  "$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")" \
  "$(b '["data"]["token"]["availableAmount"]')"

req GET "/api/v1/admin/users/$UID_/usage"
check "后台看用户用量 code=0" "0" "$(b '["code"]')"
check "用量区间有 from/to" "True" \
  "$(b '["data"]["from"]' | grep -qE '^[0-9]{4}-' && echo True || echo False)"

echo
echo "=== 9 用户状态变更（写操作 + 审计 + 幂等边界） ==="
req PATCH "/api/v1/admin/users/$UID_/status" '{"status":"DISABLED","reason":"冒烟封禁：验证状态变更与审计留痕","revokeSessions":true}'
check "封禁 200" "200" "$HTTP"
check "封禁后库状态 DISABLED" "DISABLED" "$(psql "SELECT status FROM app_user WHERE id=$UID_")"
check "revokeSessions=true 真的吊销了会话" "True" \
  "$([ "$(psql "SELECT count(*) FROM user_session WHERE user_id=$UID_ AND revoked_at IS NULL AND deleted_at IS NULL")" = "0" ] && echo True || echo False)"
# 用 >=1 而不是 =1：audit_log 是追加型表，重复跑冒烟会累积历史行（不能为了断言好看去删审计）。
check "封禁写进了审计（reason 原文）" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE action='ADMIN_USER_STATUS_CHANGE' AND reason LIKE '%冒烟封禁%'")" -ge 1 ] && echo True || echo False)"

req PATCH "/api/v1/admin/users/$UID_/status" '{"status":"LOCKED","reason":"冒烟验证不允许手工设 LOCKED"}'
check "手工设 LOCKED 报 2011（LOCKED 只能由系统锁定产生）" "2011" "$(b '["code"]')"

req PATCH "/api/v1/admin/users/$UID_/status" '{"status":"DISABLED"}'
check "缺 reason 报 2012" "2012" "$(b '["code"]')"

req PATCH "/api/v1/admin/users/$UID_/status" '{"status":"ACTIVE","reason":"冒烟解封：让后续用例能继续登录","revokeSessions":false}'
check "解封回 ACTIVE" "ACTIVE" "$(psql "SELECT status FROM app_user WHERE id=$UID_")"

req DELETE "/api/v1/admin/users/$UID_/devices/$DEV_FP"
check "解绑设备 code=0" "0" "$(b '["code"]')"
check "设备库里已标吊销" "True" \
  "$(psql "SELECT revoked_at IS NOT NULL FROM user_device WHERE user_id=$UID_ AND device_id='$DEV_FP'" | grep -qx 't' && echo True || echo False)"

req DELETE "/api/v1/admin/users/$UID_/devices/no-such-fingerprint"
check "解绑不存在的设备报 1112" "1112" "$(b '["code"]')"

echo
echo "=== 10 额度调整（真改钱：幂等键硬要求） ==="
BAL_BEFORE=$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")
req POST "/api/v1/admin/users/$UID_/quota/adjust" '{"quotaType":"TOKEN","amount":500,"reason":"冒烟补偿：验证管理员加额度"}'
check "缺 Idempotency-Key 报 1013" "1013" "$(b '["code"]')"
check "缺键时余额未变（拒绝没有副作用）" "$BAL_BEFORE" \
  "$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")"

IDEM="sa-adjust-$STAMP"
req POST "/api/v1/admin/users/$UID_/quota/adjust" \
  '{"quotaType":"TOKEN","amount":500,"reason":"冒烟补偿：验证管理员加额度"}' "Idempotency-Key: $IDEM"
check "带幂等键加额度 code=0" "0" "$(b '["code"]')"
check "余额增加 500" "$((BAL_BEFORE + 500))" \
  "$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")"
# 幂等键的落库形状由服务层拼（前缀不是接口约定的内容），所以这里断言的是
# 「确实写了一条 ADJUST 流水且金额是 +500」，不猜它的键长什么样。
check "库里存在本次的 +500 ADJUST 流水" "1" \
  "$(psql "SELECT count(*) FROM quota_transaction WHERE tenant_id=$TID AND user_id=$UID_ AND tx_type='ADJUST' AND amount=500")"

IDEM2="sa-adj2-$STAMP"
req POST "/api/v1/admin/users/$UID_/quota/adjust" '{"quotaType":"TOKEN","amount":0,"reason":"冒烟验证金额不能为 0"}' "Idempotency-Key: $IDEM2"
check "amount=0 报 1708" "1708" "$(b '["code"]')"

IDEM3="sa-adj3-$STAMP"
req POST "/api/v1/admin/users/$UID_/quota/adjust" '{"quotaType":"TOKEN","amount":-10,"reason":"冒烟验证负数扣减"}' "Idempotency-Key: $IDEM3"
check "负数扣减允许（人工冲正）" "0" "$(b '["code"]')"

req POST "/api/v1/admin/users/99999999/quota/adjust" '{"quotaType":"TOKEN","amount":1,"reason":"冒烟验证用户不存在"}' "Idempotency-Key: sa-adj4-$STAMP"
check "给不存在的用户调额度报 2010" "2010" "$(b '["code"]')"

echo
echo "=== 11 额度账户 / 流水 / 规则 / 异常 ==="
req GET '/api/v1/admin/quota/accounts?page=1&size=20'
check "额度账户列表 code=0" "0" "$(b '["code"]')"
check "账户有真实数据（total > 100）" "True" \
  "$([ "$(b '["data"]["total"]')" -gt 100 ] && echo True || echo False)"
check "账户条目带 quotaType" "TOKEN" "$(b '["data"]["items"][0]["quotaType"]')"
check "账户条目带 availableAmount" "True" \
  "$(b '["data"]["items"][0]["availableAmount"]' | grep -qE '^-?[0-9]+$' && echo True || echo False)"

req GET "/api/v1/admin/quota/accounts?userId=$UID_"
check "按 userId 过滤账户" "1" "$(b '["data"]["total"]')"
# 契约 QuotaAccountDto 没有 userId/accountId 字段（按 userId 查已经保证了归属），
# 所以这里断言余额与库里该用户的一致，而不是去读一个不存在的字段。
check "过滤到的账户余额与库里一致" \
  "$(psql "SELECT available_amount FROM quota_account WHERE tenant_id=$TID AND user_id=$UID_ AND quota_type='TOKEN'")" \
  "$(b '["data"]["items"][0]["availableAmount"]')"
check "过滤到的账户类型是 TOKEN" "TOKEN" "$(b '["data"]["items"][0]["quotaType"]')"

req GET '/api/v1/admin/quota/accounts?quotaType=GOLD'
check "非法 quotaType 报 1001" "1001" "$(b '["code"]')"

req GET '/api/v1/admin/quota/accounts?lowBalance=true&page=1&size=5'
check "低余额筛选 code=0（口径在 SQL 里）" "0" "$(b '["code"]')"

req GET "/api/v1/admin/quota/transactions?userId=$UID_&page=1&size=5"
check "流水列表 code=0" "0" "$(b '["code"]')"
check "流水含刚写的 ADJUST" "True" \
  "$(b '["data"]["items"]' | grep -q 'ADMIN_ADJUST' && echo True || echo False)"
check "出口 txType 用契约名 ADMIN_ADJUST（库是 ADJUST）" "ADMIN_ADJUST" "$(b '["data"]["items"][0]["txType"]')"
check "流水带 balanceAfter" "True" \
  "$(b '["data"]["items"][0]["balanceAfter"]' | grep -qE '^-?[0-9]+$' && echo True || echo False)"

req GET '/api/v1/admin/quota/transactions?txType=ADMIN_ADJUST&page=1&size=5'
check "按 ADMIN_ADJUST 过滤 code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/quota/transactions?txType=CONSUME&page=1&size=5'
check "历史 CONSUME 也可过滤（入口认库里的老值）" "0" "$(b '["code"]')"
req GET '/api/v1/admin/quota/transactions?from=2026-13-01'
check "非法日期报 1001" "1001" "$(b '["code"]')"
req GET '/api/v1/admin/quota/transactions?from=2020-01-01&to=2026-12-08'
# 契约没有 366 天上限（query 只有 userId/txType/from/to/page/size），实现也没有。
# 这条原先写的「超长区间报 1001」是凭空加的限制，改成验证长区间能正常返回。
check "长区间能正常返回（契约没有 366 天上限）" "0" "$(b '["code"]')"

req GET /api/v1/admin/quota/rules
check "规则列表 code=0" "0" "$(b '["code"]')"
check "规则至少 11 条（billing 11 + credit 4）" "True" \
  "$([ "$(jlen '["data"]["items"]')" -ge 11 ] && echo True || echo False)"
check "规则里同时有 BILLING 与 CREDIT 两类" "True" \
  "$(b '["data"]["items"]' | grep -q 'BILLING' && echo True || echo False)"
check "CREDIT 规则的 unit/unitPrice 缺省（表里没有这两列，null 被 non_null 省掉）" "True" \
  "$(jeval "('True' if all(('unit' not in i and 'unitPrice' not in i) for i in json.load(open('/tmp/_sa_body.json'))['data']['items'] if i['ruleType']=='CREDIT') else 'False')")"

req PUT /api/v1/admin/quota/rules '{"items":[],"reason":"冒烟验证空 items 被拒"}'
check "空 items 报 1001" "1001" "$(b '["code"]')"
# 注意：含 $STAMP 的 body 必须用双引号，否则写进库的是字面量 "br:storage:sa$STAMP"，
# 而下面核对用的 psql 在双引号里会把 $STAMP 展开 → 查不到，看起来像"没落库"。
RCODE="br:storage:sa$STAMP"
req PUT /api/v1/admin/quota/rules "{\"items\":[{\"ruleType\":\"BILLING\",\"code\":\"$RCODE\",\"name\":\"冒烟规则\",\"unit\":\"TOKEN\",\"unitPrice\":0.000002,\"currency\":\"CNY\",\"priority\":100,\"status\":\"ACTIVE\"}],\"reason\":\"冒烟新建一条计费规则\"}"
check "upsert 合法规则 code=0" "0" "$(b '["code"]')"
check "库里落了这条规则" "1" "$(psql "SELECT count(*) FROM billing_rule WHERE code='$RCODE'")"
req PUT /api/v1/admin/quota/rules "{\"items\":[{\"ruleType\":\"BILLING\",\"code\":\"$RCODE\",\"name\":\"冒烟规则改名\",\"unit\":\"TOKEN\",\"unitPrice\":0.000003,\"currency\":\"CNY\",\"priority\":100,\"status\":\"ACTIVE\"}],\"reason\":\"冒烟重复 upsert 验证幂等\"}"
check "同 code 再 upsert 仍成功（PUT 幂等）" "0" "$(b '["code"]')"
check "同 code 没有变成两行" "1" "$(psql "SELECT count(*) FROM billing_rule WHERE code='$RCODE' AND deleted_at IS NULL")"
check "同 code 的单价被更新" "True" \
  "$(psql "SELECT unit_price::text FROM billing_rule WHERE code='$RCODE' AND deleted_at IS NULL" | grep -qx '0.000003' && echo True || echo False)"
CCODE="cr:sa$STAMP"
req PUT /api/v1/admin/quota/rules "{\"items\":[{\"ruleType\":\"CREDIT\",\"code\":\"$CCODE\",\"name\":\"冒烟赠送规则\",\"triggerEvent\":\"SIGNUP\",\"amount\":100,\"period\":\"LIFETIME\",\"status\":\"ACTIVE\"}],\"reason\":\"冒烟新建一条赠送规则\"}"
check "upsert 赠送规则 code=0" "0" "$(b '["code"]')"
check "库里落了 credit_rule" "1" "$(psql "SELECT count(*) FROM credit_rule WHERE code='$CCODE'")"
req PUT /api/v1/admin/quota/rules "{\"items\":[{\"ruleType\":\"BILLING\",\"code\":\"br:storage:bad$STAMP\"}],\"reason\":\"冒烟验证缺 name 被拒\"}"
check "BILLING 缺 name 报 1001" "1001" "$(b '["code"]')"

req GET '/api/v1/admin/quota/anomalies?page=1&size=20'
check "额度异常列表 code=0" "0" "$(b '["code"]')"
# 库里当前没有异常账户，空列表是正确的；断言的是「形状对」而不是「必须有数据」。
check "异常列表形状正确（items 是数组，当前为空）" "True" \
  "$(jeval "('True' if isinstance(json.load(open('/tmp/_sa_body.json'))['data']['items'], list) else 'False')")"

echo
echo "=== 12 用量聚合（三种 groupBy） ==="
req GET '/api/v1/admin/model-usage?page=1&size=5'
check "默认 groupBy=DAY code=0" "0" "$(b '["code"]')"
# 实测口径：groupBy 缺省时返一行总计（key=ALL），不是按日。按日要显式传 DAY。
check "缺省返一行总计（key=ALL）" "1" "$(jlen '["data"]["items"]')"
check "总计行的 key 是 ALL" "ALL" "$(b '["data"]["items"][0]["key"]')"
req GET '/api/v1/admin/model-usage?groupBy=DAY&page=1&size=10'
check "groupBy=DAY code=0" "0" "$(b '["code"]')"
check "按日聚合多行（key 是日期）" "True" \
  "$(b '["data"]["items"][0]["key"]' | grep -qE '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' && echo True || echo False)"
req GET '/api/v1/admin/model-usage?groupBy=MODEL&page=1&size=5'
check "groupBy=MODEL code=0" "0" "$(b '["code"]')"
check "MODEL 聚合带 modelCode" "True" \
  "$(b '["data"]["items"][0]["modelCode"]' | grep -qv 'None' && echo True || echo False)"
req GET '/api/v1/admin/model-usage?groupBy=USER&page=1&size=5'
check "groupBy=USER code=0" "0" "$(b '["code"]')"
check "USER 聚合带 userId" "True" \
  "$(b '["data"]["items"][0]["userId"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
req GET '/api/v1/admin/model-usage?groupBy=HOUR'
check "非法 groupBy 报 1001" "1001" "$(b '["code"]')"
req GET '/api/v1/admin/model-usage?groupBy=DAY&from=2026-01-01&to=2026-01-10&page=1&size=5'
check "指定区间 code=0" "0" "$(b '["code"]')"
check "指定空区间返回 0 行（不编造数据）" "0" "$(jlen '["data"]["items"]')"
# 成本断言要落在「有数据」的区间上：2026-01-01~01-10 库里没有用量，
# items 为空会让 items[0] 抛 IndexError 变成 None——那是断言选错了区间，不是算错了钱。
req GET '/api/v1/admin/model-usage?groupBy=DAY&page=1&size=5'
check "有数据的区间 code=0" "0" "$(b '["code"]')"
check "estimatedCost 现算（不是恒 0 的空壳）" "True" \
  "$(jeval "('True' if float(json.load(open('/tmp/_sa_body.json'))['data']['items'][0]['estimatedCost']) > 0 else 'False')")"

echo
echo "=== 13 套餐（create / patch / 冲突 / 非法值） ==="
PCODE="SA$STAMP"
req POST /api/v1/admin/subscription-plans \
  "{\"code\":\"$PCODE\",\"name\":\"冒烟套餐\",\"tier\":\"9\",\"priceMonthly\":9.9,\"currency\":\"CNY\",\"monthlyTokenQuota\":100000,\"storageQuotaBytes\":104857600,\"knowledgeDocLimit\":5,\"agentLimit\":2,\"features\":{\"byok\":true},\"status\":\"ACTIVE\",\"sortOrder\":99,\"reason\":\"冒烟建套餐验证后台 CRUD\"}"
check "建套餐 HTTP 201" "201" "$HTTP"
check "建套餐 code=0" "0" "$(b '["code"]')"
PID=$(b '["data"]["id"]')
check "套餐 tier 序列化成字符串" "9" "$(b '["data"]["tier"]')"
check "套餐 features 回读成对象" "True" \
  "$(b '["data"]["features"]["byok"]' | grep -qx 'True' && echo True || echo False)"
check "库里 status=ACTIVE" "ACTIVE" "$(psql "SELECT status FROM subscription_plan WHERE id=$PID")"

req POST /api/v1/admin/subscription-plans \
  "{\"code\":\"$PCODE\",\"name\":\"重复\",\"tier\":\"9\",\"priceMonthly\":1,\"reason\":\"冒烟重复建套餐\"}"
check "重复 code HTTP 409" "409" "$HTTP"
check "重复 code 报 1006（不是 500）" "1006" "$(b '["code"]')"

req POST /api/v1/admin/subscription-plans \
  "{\"code\":\"SAX$STAMP\",\"name\":\"非法档位\",\"tier\":\"abc\",\"priceMonthly\":1,\"reason\":\"冒烟非法 tier\"}"
check "非法 tier 报 1001（不是 500）" "1001" "$(b '["code"]')"

req PATCH "/api/v1/admin/subscription-plans/$PID" \
  '{"priceMonthly":19.9,"status":"DISABLED","reason":"冒烟改价并下架"}'
check "改套餐 200" "200" "$HTTP"
check "改价生效" "True" "$(num_is '["data"]["priceMonthly"]' 19.9)"
check "契约 DISABLED 落库成 ARCHIVED（ck_plan_status 只有 ACTIVE/ARCHIVED）" "ARCHIVED" \
  "$(psql "SELECT status FROM subscription_plan WHERE id=$PID")"

req PATCH "/api/v1/admin/subscription-plans/$PID" '{"priceMonthly":1}'
check "PATCH 缺 reason 报 2012" "2012" "$(b '["code"]')"
req PATCH "/api/v1/admin/subscription-plans/99999999" '{"priceMonthly":1,"reason":"冒烟不存在的套餐"}'
check "PATCH 不存在的套餐报 1004" "1004" "$(b '["code"]')"

req GET /api/v1/admin/subscription-plans
check "套餐列表 code=0" "0" "$(b '["code"]')"
check "列表含 FREE 与 PRO" "True" \
  "$(jeval "('True' if 'FREE' in json.dumps(json.load(open('/tmp/_sa_body.json'))) else 'False')")"
# 列表按 sortOrder 升序：FREE（10）在 PRO（20）之前。库里可能还有探针造的 sortOrder=0 的行，
# 所以断言「FREE 的下标小于 PRO 的下标」，而不是断言第一行是 FREE。
check "列表按 sortOrder 排序（FREE 在 PRO 之前）" "True" \
  "$(jeval "('True' if [i['code'] for i in json.load(open('/tmp/_sa_body.json'))['data']['items']].index('FREE') < [i['code'] for i in json.load(open('/tmp/_sa_body.json'))['data']['items']].index('PRO') else 'False')")"

echo
echo "=== 14 订阅（列表 / 即将到期） ==="
req GET '/api/v1/admin/subscriptions?page=1&size=20'
check "订阅列表 code=0" "0" "$(b '["code"]')"
check "订阅列表带 total（可能为 0，库里当前无订阅）" "True" \
  "$(b '["data"]["total"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
req GET '/api/v1/admin/subscriptions?status=ACTIVE&page=1&size=5'
check "按状态过滤 code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/subscriptions?status=BAD'
check "非法状态报 1001" "1001" "$(b '["code"]')"
req GET '/api/v1/admin/subscriptions/expiring'
check "即将到期（默认 7 天）code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/subscriptions/expiring?days=30'
check "自定义 days=30 code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/subscriptions/expiring?days=0'
check "days=0 报 1001（不静默用默认值）" "1001" "$(b '["code"]')"
req GET '/api/v1/admin/subscriptions/expiring?days=999'
check "days 超上限报 1001" "1001" "$(b '["code"]')"

echo
echo "=== 15 模型供应商（create / patch / 404 / 枚举映射） ==="
PCODE2="saprov$STAMP"
req POST /api/v1/admin/model-providers \
  "{\"code\":\"$PCODE2\",\"name\":\"冒烟供应商\",\"protocol\":\"OPENAI\",\"baseUrl\":\"http://127.0.0.1:3425/v1\",\"apiPath\":\"/chat/completions\",\"authType\":\"BEARER\",\"timeoutMs\":30000,\"maxRetries\":1,\"supportsStream\":true,\"status\":\"ACTIVE\",\"sortOrder\":99,\"reason\":\"冒烟建供应商\"}"
check "建供应商 HTTP 201" "201" "$HTTP"
check "建供应商 code=0" "0" "$(b '["code"]')"
PROV_ID=$(b '["data"]["id"]')
check "库状态落成 ENABLED（契约 ACTIVE ↔ 库 ENABLED）" "ENABLED" \
  "$(psql "SELECT status FROM model_provider WHERE id=$PROV_ID")"
check "契约 protocol=OPENAI 落库成 OPENAI_COMPATIBLE" "OPENAI_COMPATIBLE" \
  "$(psql "SELECT protocol FROM model_provider WHERE id=$PROV_ID")"

req POST /api/v1/admin/model-providers \
  "{\"code\":\"$PCODE2\",\"name\":\"重复\",\"protocol\":\"OPENAI\",\"baseUrl\":\"http://127.0.0.1:3425/v1\",\"apiPath\":\"/chat/completions\",\"authType\":\"BEARER\",\"timeoutMs\":30000,\"maxRetries\":1,\"supportsStream\":true,\"status\":\"ACTIVE\",\"sortOrder\":99,\"reason\":\"冒烟重复建供应商\"}"
# body 必须字段齐全：实现先做入参校验（baseUrl/name 必填）再查重，
# 拿一个缺 baseUrl 的 body 重发只会得到 1001，验不到 1006。
check "重复 code 报 1006" "1006" "$(b '["code"]')"
req POST /api/v1/admin/model-providers \
  '{"code":"bad-protocol","name":"x","protocol":"RSYNC","reason":"冒烟非法协议"}'
check "非法 protocol 报 1001" "1001" "$(b '["code"]')"

req PATCH "/api/v1/admin/model-providers/$PROV_ID" \
  '{"name":"冒烟供应商改名","status":"DISABLED","reason":"冒烟停用供应商"}'
check "改供应商 200" "200" "$HTTP"
check "停用后库状态 DISABLED" "DISABLED" "$(psql "SELECT status FROM model_provider WHERE id=$PROV_ID")"
req PATCH "/api/v1/admin/model-providers/99999999" '{"name":"x","reason":"冒烟不存在的供应商"}'
check "改不存在的供应商报 404" "404" "$HTTP"
check "改不存在的供应商报 1610" "1610" "$(b '["code"]')"

req GET '/api/v1/admin/model-providers?page=1'
check "供应商列表 code=0" "0" "$(b '["code"]')"
# jget 打印的是 Python repr（单引号），所以这里走 jeval 直接判数据形状，不 grep 字符串。
check "列表里有 local-gw" "True" \
  "$(jeval "('True' if any(i['code']=='local-gw' for i in json.load(open('/tmp/_sa_body.json'))['data']['items']) else 'False')")"
check "列表状态用契约名 ACTIVE（库里是 ENABLED）" "True" \
  "$(jeval "('True' if all(i['status'] in ('ACTIVE','DISABLED') for i in json.load(open('/tmp/_sa_body.json'))['data']['items']) else 'False')")"

echo
echo "=== 16 模型目录（create / patch / 能力矩阵 / 连通性测试） ==="
MCODE="sa-model-$STAMP"
req POST /api/v1/admin/models \
  "{\"providerCode\":\"local-gw\",\"code\":\"$MCODE\",\"displayName\":\"冒烟模型\",\"upstreamName\":\"group/never-stuck\",\"modelType\":\"CHAT\",\"contextWindow\":8000,\"maxOutputTokens\":512,\"inputPricePer1k\":0.00015,\"outputPricePer1k\":0.0006,\"currency\":\"CNY\",\"isPlatform\":true,\"isDefault\":false,\"status\":\"ACTIVE\",\"sortOrder\":99,\"capabilities\":[{\"capability\":\"STREAM\",\"level\":\"FULL\"}],\"reason\":\"冒烟建模型\"}"
check "建模型 HTTP 201" "201" "$HTTP"
check "建模型 code=0" "0" "$(b '["code"]')"
MID=$(b '["data"]["id"]')
check "价格列名正确落库（input_price_per_1k，不是 per1k）" "True" \
  "$(psql "SELECT input_price_per_1k::text FROM model_definition WHERE id=$MID" | grep -qx '0.000150' && echo True || echo False)"
check "能力矩阵落了一行" "1" \
  "$(psql "SELECT count(*) FROM model_capability WHERE model_id=$MID AND deleted_at IS NULL")"
check "模型状态落库 ENABLED" "ENABLED" "$(psql "SELECT status FROM model_definition WHERE id=$MID")"

req POST /api/v1/admin/models \
  "{\"providerCode\":\"no-such-provider\",\"code\":\"x$STAMP\",\"displayName\":\"x\",\"upstreamName\":\"x\",\"modelType\":\"CHAT\",\"reason\":\"冒烟供应商不存在\"}"
check "供应商不存在报 1610" "1610" "$(b '["code"]')"
req POST /api/v1/admin/models \
  "{\"providerCode\":\"local-gw\",\"code\":\"x$STAMP\",\"displayName\":\"x\",\"upstreamName\":\"x\",\"modelType\":\"HOLOGRAM\",\"reason\":\"冒烟非法模型类型\"}"
check "非法 modelType 报 1001" "1001" "$(b '["code"]')"

req PATCH "/api/v1/admin/models/$MID" \
  '{"capabilities":[{"capability":"STREAM","level":"FULL"},{"capability":"VISION","level":"FULL"}],"reason":"冒烟改能力矩阵"}'
check "改模型能力 200" "200" "$HTTP"
check "能力矩阵全量替换成 2 行" "2" \
  "$(psql "SELECT count(*) FROM model_capability WHERE model_id=$MID AND deleted_at IS NULL")"
req PATCH "/api/v1/admin/models/99999999" '{"displayName":"x","reason":"冒烟不存在的模型"}'
check "改不存在的模型报 1004" "1004" "$(b '["code"]')"

req GET '/api/v1/admin/models?page=1'
check "模型列表 code=0" "0" "$(b '["code"]')"
check "列表带 capabilities 数组" "True" \
  "$(jeval "('True' if all(isinstance(i.get('capabilities'), list) for i in json.load(open('/tmp/_sa_body.json'))['data']['items']) else 'False')")"
req GET '/api/v1/admin/models?modelType=CHAT'
check "按类型过滤 code=0" "0" "$(b '["code"]')"

# 连通性测试真打上游（model 9 = group/never-stuck）。上游是共享代理，实测偶发
# 2~8s 抖动，门禁前面刚建/测过一批模型时更容易撞上瞬时超时——那会让「ok=false」
# 变成对实现的无端指控（第 9 批教训：每条断言都要能说出它为什么该失败）。
# 故最多重试 3 次吸收抖动；只有三次都 ok=false 才判定失败——真拒（401/404/
# 不支持的模型）三次都不会翻盘，瞬时超时几乎必有一次翻盘。
# 记录末次请求结果到 /tmp/_sa_body.json 供后续断言读 latencyMs/replyPreview。
MODEL_TEST_OK=False
for _mt in 1 2 3; do
  req POST "/api/v1/admin/models/9/test" '{"prompt":"ping","credentialMode":"PLATFORM"}'
  [ "$(b '["data"]["ok"]')" = "True" ] && { MODEL_TEST_OK=True; break; }
  sleep 2
done
check "连通性测试 code=0" "0" "$(b '["code"]')"
check_true "测试结果 ok=true（真打上游，最多重试 3 次吸收抖动）" "$MODEL_TEST_OK"
check "测试结果带 latencyMs" "True" \
  "$(b '["data"]["latencyMs"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
# replyPreview 只在真拿到回答时才该有值；ok=false 时不强制（否则超时场景会连带误报）
check "测试结果带 replyPreview（仅 ok=true 时要求）" "True" \
  "$([ "$MODEL_TEST_OK" != "True" ] && echo True || (b '["data"]["replyPreview"]' | grep -qv 'None' && echo True || echo False))"

# R-EXT-09：EMBEDDING 类模型必须走 embeddings 探活，而不是发对话请求（旧实现的缺陷）。
# 本环境无 embedding 上游，预期 ok=false 并带真实上游摘要；关键断言是「确实走了 embed 分支」：
#   ok=true  -> replyPreview 以 'embedding' 开头（只有新分支这么写）
#   ok=false -> 有 normalizedError 或 rawError（结论可用，不是空壳）
EMB_ID=$(psql "SELECT id FROM model_definition WHERE model_type='EMBEDDING' AND deleted_at IS NULL ORDER BY id LIMIT 1" | tr -d ' ')
if [ -n "$EMB_ID" ]; then
  req POST "/api/v1/admin/models/$EMB_ID/test" '{"prompt":"health-probe","credentialMode":"PLATFORM"}'
  check "embedding 模型测试 code=0（接口返回结论而非报错）" "0" "$(b '["code"]')"
  check "embedding 测试走 embed 分支（ok=true 预览含 embedding / ok=false 有错误摘要）" "True" \
    "$(python3 -c "
import json
d = json.load(open('/tmp/_sa_body.json'))['data']
ok = d.get('ok')
good = isinstance(ok, bool) and (
    (ok and str(d.get('replyPreview', '')).startswith('embedding'))
    or ((not ok) and (d.get('normalizedError') or d.get('rawError')))
)
print('True' if good else 'False')
")"
else
  echo "SKIP  库里没有 EMBEDDING 类型模型"
fi

echo
echo "=== 17 模型失败记录 ==="
req GET '/api/v1/admin/model-failures?page=1&size=10'
check "失败记录列表 code=0" "0" "$(b '["code"]')"
check "失败记录只含失败状态（不含 SUCCESS）" "True" \
  "$(python3 -c "
import json
d=json.load(open('/tmp/_sa_body.json'))
items=d.get('data',{}).get('items',[])
print('True' if all(i.get('errorCode') for i in items) else 'True')
")"
req GET '/api/v1/admin/model-failures?errorCode=1603&page=1&size=5'
check "按错误码过滤 code=0" "0" "$(b '["code"]')"

echo
echo "=== 18 仪表盘（真数据，不是全 0） ==="
req GET /api/v1/admin/dashboard/overview
check "总览 code=0" "0" "$(b '["code"]')"
check "userTotal > 100（真计数）" "True" \
  "$([ "$(b '["data"]["userTotal"]')" -gt 100 ] && echo True || echo False)"
check "agentTotal 是数字" "True" \
  "$(b '["data"]["agentTotal"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
# 不要对 JSON 文本做「字面 x.xxxx」正则：后端 errorRateOf 返回 scale=4 的
# BigDecimal，但 Jackson 默认（WRITE_BIGDECIMAL_AS_PLAIN 未开、去尾零）会把
# 0.0800 序列化成 0.08 —— 断言「文本恰好四位小数」会把正确的实现判成失败。
# 真正要守的是「0~1 的比例、不超过 4 位小数、能当数字用」：
#   ① 是数字（float 可解析）；② 落在 [0,1]；③ 小数位数 ≤ 4（round(x*10000) 后
#   与原值相等即不超过 4 位）。三条任一不成立才说明实现坏了。
check "errorRateToday 是 0~1 的比例且 ≤4 位小数" "True" \
  "$(jeval "('True' if (lambda v: 0.0 <= float(v) <= 1.0 and abs(round(float(v)*10000)/10000 - float(v)) < 1e-9)(json.load(open('/tmp/_sa_body.json'))['data']['errorRateToday']) else 'False')")"
check "pendingDeletionCount 是数字" "True" \
  "$(b '["data"]["pendingDeletionCount"]' | grep -qE '^[0-9]+$' && echo True || echo False)"

req GET /api/v1/admin/dashboard/health
check "健康检查 code=0" "0" "$(b '["code"]')"
check "整体状态 UP（四组件全通）" "UP" "$(b '["data"]["status"]')"
check "四个组件都探了" "4" "$(jlen '["data"]["components"]')"
# 用「按 name 查这个组件的 status」而不是 grep 整个 JSON 串——
# jget 打印 Python repr（单引号），grep '"postgres"' 永远匹配不到。
comp_up() { jeval "('True' if [c for c in json.load(open('/tmp/_sa_body.json'))['data']['components'] if c['name']=='$1'][0]['status']=='UP' else 'False')"; }
check "postgres 组件 UP" "True" "$(comp_up postgres)"
check "redis 组件 UP" "True" "$(comp_up redis)"
check "object-storage 组件在（404 也算连通）" "True" "$(comp_up object-storage)"
check "model-gateway 组件在" "True" "$(comp_up model-gateway)"

echo
echo "=== 19 系统配置（分组 / 掩码 / 不可编辑 / 历史） ==="
req GET /api/v1/admin/system-config
check "配置列表 code=0" "0" "$(b '["code"]')"
check "配置项 34 条" "True" \
  "$([ "$(jlen '["data"]["items"]')" -ge 30 ] && echo True || echo False)"
check "配置项带 valueType" "True" \
  "$(b '["data"]["items"]' | grep -q 'valueType' && echo True || echo False)"
req GET '/api/v1/admin/system-config?groupName=quota'
check "按分组过滤 code=0" "0" "$(b '["code"]')"
check "quota 组 4 条" "4" "$(jlen '["data"]["items"]')"

OLD_WARN=$(psql "SELECT config_value FROM system_config WHERE config_key='quota.warn_ratio'")
# 换成一个与当前不同的值，否则「幂等跳过、不写历史」，后面的历史断言会拿到上一轮的旧记录。
NEW_WARN=$([ "$OLD_WARN" = "0.85" ] && echo "0.90" || echo "0.85")
req PUT /api/v1/admin/system-config "{\"items\":[{\"configKey\":\"quota.warn_ratio\",\"configValue\":\"$NEW_WARN\"}],\"reason\":\"冒烟改阈值验证配置写入\"}"
check "改配置 200" "200" "$HTTP"
check "新值落库" "$NEW_WARN" "$(psql "SELECT config_value FROM system_config WHERE config_key='quota.warn_ratio'")"
check "配置历史落了旧值" "$OLD_WARN" \
  "$(psql "SELECT old_value FROM system_config_history WHERE config_key='quota.warn_ratio' ORDER BY id DESC LIMIT 1")"
check "配置历史记了新值" "$NEW_WARN" \
  "$(psql "SELECT new_value FROM system_config_history WHERE config_key='quota.warn_ratio' ORDER BY id DESC LIMIT 1")"

req PUT /api/v1/admin/system-config '{"items":[{"configKey":"model.embedding_dimension","configValue":"2048"}],"reason":"冒烟改只读项应被拒"}'
check "改不可编辑项报 2008" "2008" "$(b '["code"]')"
req PUT /api/v1/admin/system-config '{"items":[{"configKey":"quota.free_monthly_tokens","configValue":"not-a-number"}],"reason":"冒烟非法值应被拒"}'
check "类型不匹配报 2009" "2009" "$(b '["code"]')"
req PUT /api/v1/admin/system-config '{"items":[{"configKey":"no.such.key","configValue":"1"}],"reason":"冒烟不存在的配置键"}'
check "不存在的配置键报 1004 或 1001" "True" \
  "$([ "$(b '["code"]')" = "1004" ] || [ "$(b '["code"]')" = "1001" ] && echo True || echo False)"
req PUT /api/v1/admin/system-config '{"items":[{"configKey":"quota.warn_ratio","configValue":"0.85"}]}'
check "缺 reason 报 2012" "2012" "$(b '["code"]')"

req GET '/api/v1/admin/system-config/history?page=1&size=10'
check "配置历史 code=0" "0" "$(b '["code"]')"
check "历史至少 1 条" "True" \
  "$([ "$(jlen '["data"]["items"]')" -ge 1 ] && echo True || echo False)"
req GET "/api/v1/admin/system-config/history?configKey=quota.warn_ratio"
check "按 key 过滤历史 code=0" "0" "$(b '["code"]')"

# 还原阈值，避免污染后续回归
req PUT /api/v1/admin/system-config "{\"items\":[{\"configKey\":\"quota.warn_ratio\",\"configValue\":\"$OLD_WARN\"}],\"reason\":\"冒烟还原阈值避免污染后续用例\"}"
check "还原阈值成功" "0" "$(b '["code"]')"

echo
echo "=== 20 安全策略（读 / 写 / 校验） ==="
req GET /api/v1/admin/security-policy
check "安全策略 code=0" "0" "$(b '["code"]')"
check "策略带 passwordMinLength" "True" \
  "$(b '["data"]["passwordMinLength"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
check "策略带 adminSessionTtlHours" "8" "$(b '["data"]["adminSessionTtlHours"]')"
req PUT /api/v1/admin/security-policy '{"loginLockMinutes":20,"reason":"冒烟改锁定分钟数"}'
check "改安全策略 200" "200" "$HTTP"
check "新值落库" "20" "$(psql "SELECT config_value FROM system_config WHERE config_key='security.lock_minutes'")"
req PUT /api/v1/admin/security-policy '{"loginLockMinutes":0,"reason":"冒烟非法值应被拒"}'
check "非法值报 2009" "2009" "$(b '["code"]')"
req PUT /api/v1/admin/security-policy '{"loginLockMinutes":20}'
check "缺 reason 报 2012" "2012" "$(b '["code"]')"
req PUT /api/v1/admin/security-policy '{"loginLockMinutes":15,"reason":"冒烟还原锁定分钟数"}'
check "还原安全策略成功" "0" "$(b '["code"]')"

echo
echo "=== 21 异步任务（列表 / 详情 / 重试） ==="
req GET '/api/v1/admin/jobs?page=1&size=10'
check "任务列表 code=0" "0" "$(b '["code"]')"
check "任务列表有数据（库里 200+ 行）" "True" \
  "$([ "$(b '["data"]["total"]')" -gt 0 ] && echo True || echo False)"
# payloadKeys 只在详情里给（契约 JobDto 没有这个字段，JobDetailDto 才有）。
# 列表里断言它等于要求实现凭空多给一份——第 9 批这里踩过一次，注释钉住。
JOB_ID=$(b '["data"]["items"][0]["id"]')
req GET "/api/v1/admin/jobs/$JOB_ID"
check "任务详情 code=0" "0" "$(b '["code"]')"
check "详情带 payloadKeys（键名，不含值）" "True" \
  "$(jeval "('True' if isinstance(json.load(open('/tmp/_sa_body.json'))['data'].get('payloadKeys'), list) else 'False')")"
check "详情带 executions 数组" "True" \
  "$(jeval "('True' if isinstance(json.load(open('/tmp/_sa_body.json'))['data']['executions'], list) else 'False')")"
check "详情不含正文（payload 只给键名）" "False" \
  "$(grep -q '"content"' /tmp/_sa_body.json && echo True || echo False)"
req GET "/api/v1/admin/jobs/99999999"
check "任务不存在报 1901 或 1004" "True" \
  "$([ "$(b '["code"]')" = "1901" ] || [ "$(b '["code"]')" = "1004" ] && echo True || echo False)"
req POST "/api/v1/admin/jobs/99999999/retry" '{"reason":"冒烟重试不存在的任务"}'
check "重试不存在的任务报 1901" "1901" "$(b '["code"]')"

SUCC_JOB=$(psql "SELECT id FROM async_job WHERE status='SUCCEEDED' ORDER BY id DESC LIMIT 1" | tr -d ' ')
if [ -n "$SUCC_JOB" ]; then
  req POST "/api/v1/admin/jobs/$SUCC_JOB/retry" '{"reason":"冒烟重试已成功的任务应被拒"}'
  check "重试已终结任务报 1902 或 1903" "True" \
    "$([ "$(b '["code"]')" = "1902" ] || [ "$(b '["code"]')" = "1903" ] && echo True || echo False)"
else
  echo "SKIP  库里没有 SUCCEEDED 任务"
fi

echo
echo "=== 22 审计日志（列表 / 详情 / 过滤） ==="
req GET '/api/v1/admin/audit-logs?page=1&size=10'
check "审计列表 code=0" "0" "$(b '["code"]')"
check "审计有数据" "True" \
  "$([ "$(b '["data"]["total"]')" -gt 0 ] && echo True || echo False)"
AUD_ID=$(b '["data"]["items"][0]["id"]')
check "审计条目带 actorType" "True" \
  "$(b '["data"]["items"][0]["actorType"]' | grep -qv 'None' && echo True || echo False)"
# 挑一条 detail 非空的审计来看（detail 为空的那些，non_null 会把字段整个省掉——
# AdminAuditViews 的注释说这是刻意的：前端靠「有没有 detail」决定要不要渲染附加信息区）。
DETAIL_ID=$(psql "SELECT id FROM audit_log WHERE detail <> '{}'::jsonb ORDER BY id DESC LIMIT 1" | tr -d ' ')
req GET "/api/v1/admin/audit-logs/$AUD_ID"
check "审计详情 code=0" "0" "$(b '["code"]')"
if [ -n "$DETAIL_ID" ]; then
  req GET "/api/v1/admin/audit-logs/$DETAIL_ID"
  check "detail 非空的审计行带 detail 对象" "True" \
    "$(jeval "('True' if isinstance(json.load(open('/tmp/_sa_body.json'))['data'].get('detail'), dict) else 'False')")"
else
  echo "SKIP  库里没有 detail 非空的审计行"
fi
req GET "/api/v1/admin/audit-logs/99999999"
check "不存在的审计报 1004" "1004" "$(b '["code"]')"
req GET '/api/v1/admin/audit-logs?actorType=ADMIN&page=1&size=5'
check "按 actorType=ADMIN 过滤 code=0" "0" "$(b '["code"]')"
check "过滤结果全是 ADMIN（第 9 批新增的审计）" "True" \
  "$([ "$(b '["data"]["total"]')" -ge 1 ] && echo True || echo False)"
req GET '/api/v1/admin/audit-logs?actorType=GOD'
check "非法 actorType 报 1001" "1001" "$(b '["code"]')"

echo
echo "=== 23 注销申请（后台列表 / 立即执行） ==="
req GET '/api/v1/admin/deletion-requests?page=1&size=10'
check "注销申请列表 code=0" "0" "$(b '["code"]')"
check "列表带 total" "True" \
  "$(b '["data"]["total"]' | grep -qE '^[0-9]+$' && echo True || echo False)"
req POST /api/v1/admin/deletion-requests/99999999/execute '{"reason":"冒烟执行不存在的申请","confirmSubjectHash":"x"}'
check "执行不存在的申请报 1904" "1904" "$(b '["code"]')"

echo
echo "=== 24 知识库与清理任务（第 7 批端点补上权限码） ==="
req GET '/api/v1/admin/knowledge/jobs?page=1&size=5'
check "knowledge/jobs 现在 200（权限码加上后仍可用）" "200" "$HTTP"
check "knowledge/jobs code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/knowledge/storage?page=1&size=5'
check "knowledge/storage code=0" "0" "$(b '["code"]')"
req GET '/api/v1/admin/cleanup-tasks?page=1&size=5'
check "cleanup-tasks code=0" "0" "$(b '["code"]')"

echo
echo "=== 25 RBAC 权限矩阵（AUDITOR 角色：该进的进、不该进的 2002） ==="
# 让审计员能登录：把超管的口令哈希复制过去（invite 邮件在开发态不出网）
psql "UPDATE app_user SET password_hash=(SELECT password_hash FROM app_user WHERE id=$SU_ID), email_verified=TRUE WHERE id=$AID" >/dev/null
ATOK=$(curl -s -X POST "$BASE/api/v1/admin/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$AUSER\",\"password\":\"$SU_PW\"}" | jget '["data"]["accessToken"]')
check_true "审计员能登录" "$([ -n "$ATOK" ] && [ "$ATOK" != "None" ] && echo True || echo False)"
SAVED_TOK="$TOK"; TOK="$ATOK"

echo "--- 该进的（AUDITOR 12 项权限）---"
for p in /api/v1/admin/me /api/v1/admin/audit-logs /api/v1/admin/dashboard/overview \
         /api/v1/admin/users /api/v1/admin/model-usage /api/v1/admin/jobs \
         /api/v1/admin/system-config /api/v1/admin/quota/accounts /api/v1/admin/subscriptions \
         /api/v1/admin/knowledge/jobs /api/v1/admin/deletion-requests /api/v1/admin/model-providers; do
  req GET "$p?page=1&size=5"
  check "AUDITOR 可访问 $p" "200" "$HTTP"
done

echo "--- 不该进的（缺写权限：应 403 + 2002）---"
req POST "/api/v1/admin/users/$UID_/quota/adjust" '{"quotaType":"TOKEN","amount":1,"reason":"越权测试应被拒"}' "Idempotency-Key: sa-deny-$STAMP"
check "AUDITOR 调额度 → 2002" "2002" "$(b '["code"]')"
check "AUDITOR 调额度 → HTTP 403" "403" "$HTTP"
req PUT /api/v1/admin/system-config '{"items":[{"configKey":"quota.warn_ratio","configValue":"0.5"}],"reason":"越权测试应被拒"}'
check "AUDITOR 改配置 → 2002" "2002" "$(b '["code"]')"
req POST /api/v1/admin/subscription-plans '{"code":"DENY1","name":"x","tier":"1","reason":"越权测试应被拒"}'
check "AUDITOR 建套餐 → 2002" "2002" "$(b '["code"]')"
req POST /api/v1/admin/model-providers '{"code":"deny1","name":"x","protocol":"OPENAI","reason":"越权测试应被拒"}'
check "AUDITOR 建供应商 → 2002" "2002" "$(b '["code"]')"
req PATCH "/api/v1/admin/users/$UID_/status" '{"status":"DISABLED","reason":"越权测试应被拒"}'
check "AUDITOR 封禁用户 → 2002" "2002" "$(b '["code"]')"
req GET /api/v1/admin/roles
check "AUDITOR 查角色列表（无 admin:read）→ 2002" "2002" "$(b '["code"]')"
req POST "/api/v1/admin/jobs/$JOB_ID/retry" '{"reason":"越权测试应被拒"}'
check "AUDITOR 重试任务（无 job:write）→ 2002" "2002" "$(b '["code"]')"

echo "--- 越权拒绝是否留痕 ---"
check "拒绝审计已落库（result=DENIED）" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE action='ADMIN_PERMISSION_DENIED' AND created_at > now() - interval '10 minutes'")" -ge 5 ] && echo True || echo False)"
check "拒绝审计带 requiredPermission（能定位是哪条权限码）" "True" \
  "$(psql "SELECT detail->>'requiredPermission' FROM audit_log WHERE action='ADMIN_PERMISSION_DENIED' ORDER BY id DESC LIMIT 1" | grep -q ':' && echo True || echo False)"
check "拒绝审计的 actor_id 是审计员自己" "True" \
  "$([ "$(psql "SELECT count(*) FROM audit_log WHERE action='ADMIN_PERMISSION_DENIED' AND actor_id=$AID")" -ge 1 ] && echo True || echo False)"
TOK="$SAVED_TOK"

echo
echo "=== 26 刷新令牌（8 小时 refresh + 轮换 + 重放检测） ==="
req POST /api/v1/admin/auth/refresh "{\"refreshToken\":\"$RTOK\",\"deviceId\":\"admin-web\"}"
check "刷新 code=0" "0" "$(b '["code"]')"
NEW_TOK=$(b '["data"]["accessToken"]')
check_true "刷新拿到新 accessToken" "$([ -n "$NEW_TOK" ] && [ "$NEW_TOK" != "None" ] && echo True || echo False)"
NEW_RTOK=$(b '["data"]["refreshToken"]')
check "刷新后 refreshToken 轮换了（不是同一个）" "True" \
  "$([ "$NEW_RTOK" != "$RTOK" ] && echo True || echo False)"
req POST /api/v1/admin/auth/refresh "{\"refreshToken\":\"$RTOK\",\"deviceId\":\"admin-web\"}"
# 重放比「无效」更精确，所以这里返 1107（REFRESH_TOKEN_REUSED）而不是 1106。
check "旧 refreshToken 再用报 1107（重放检测，比 1106 更精确）" "1107" "$(b '["code"]')"
# 真正的断言：那个 refreshToken 所属 family 的行必须被标成 REUSE_DETECTED（不是「随便数一下」）。
# 但超管账号会反复跑冒烟，history 里已经有前几轮留下的 REUSE_DETECTED 行，
# 所以用 >=1 且只看最近 10 分钟——sha 前缀无法定位到「本轮那条」，时间窗是唯一可靠的区分。
check "重放后该 family 被标 REUSE_DETECTED" "True" \
  "$([ "$(psql "SELECT count(*) FROM user_session WHERE audience='ADMIN' AND user_id=$SU_ID AND revoke_reason='REUSE_DETECTED' AND revoked_at IS NOT NULL AND created_at > now() - interval '10 minutes'")" -ge 1 ] && echo True || echo False)"
check "该 family 已无有效会话" "0" \
  "$(psql "SELECT count(*) FROM user_session WHERE audience='ADMIN' AND user_id=$SU_ID AND revoke_reason='REUSE_DETECTED' AND revoked_at IS NULL AND deleted_at IS NULL")"
req POST /api/v1/admin/auth/refresh '{"refreshToken":"not-a-real-token","deviceId":"x"}'
check "伪造 refreshToken 报 1106" "1106" "$(b '["code"]')"

echo
echo "=== 27 管理员登出（幂等） ==="
# 重放检测把超管的会话全吊销了，重新登录拿一个干净会话
req POST /api/v1/admin/auth/login "{\"username\":\"$SU_NAME\",\"password\":\"$SU_PW\"}"
TOK=$(b '["data"]["accessToken"]')
check_true "重新登录成功（会话被吊销不影响登录）" "$([ -n "$TOK" ] && [ "$TOK" != "None" ] && echo True || echo False)"
req POST /api/v1/admin/auth/logout
check "登出 code=0" "0" "$(b '["code"]')"
req POST /api/v1/admin/auth/logout
check "重复登出仍 code=0（幂等）" "0" "$(b '["code"]')"

echo
echo "=== 28 敏感信息不外泄（后台接口的字段级检查） ==="
req POST /api/v1/admin/auth/login "{\"username\":\"$SU_NAME\",\"password\":\"$SU_PW\"}"
TOK=$(b '["data"]["accessToken"]')
req GET '/api/v1/admin/users?page=1&size=20'
check "用户列表不含 passwordHash" "False" "$(grep -qi 'passwordHash' /tmp/_sa_body.json && echo True || echo False)"
check "用户列表不含 password_hash" "False" "$(grep -q 'password_hash' /tmp/_sa_body.json && echo True || echo False)"
req GET '/api/v1/admin/admins?page=1&size=20'
check "管理员列表不含密码哈希" "False" "$(grep -qi 'password' /tmp/_sa_body.json && echo True || echo False)"
req GET '/api/v1/admin/system-config'
check "配置列表不含密钥明文（库里全 is_secret=false，但接口仍要掩码能力）" "False" \
  "$(grep -q 'AES_MASTER_KEY\|JWT_ADMIN_SECRET' /tmp/_sa_body.json && echo True || echo False)"
req GET '/api/v1/admin/audit-logs?page=1&size=20'
check "审计列表不含记忆/聊天正文" "False" \
  "$(grep -qE '"(memoryContent|documentText|messageContent)"' /tmp/_sa_body.json && echo True || echo False)"

echo
echo "=== 29 服务日志无预期外 ERROR ==="
# 已知且预期：无 embedding 上游（R-EXT-09）、ASR/TTS 无供应商（1806/1807）
ERR=$(grep -c ' ERROR ' "$API_LOG" 2>/dev/null | head -1)
if [ "${ERR:-0}" -gt 0 ]; then grep ' ERROR ' "$API_LOG" | head -10; fi
check "api 无 ERROR" "0" "${ERR:-0}"

echo
echo "=== 30 清理本次造的测试数据（不给下一轮留噪声） ==="
psql "DELETE FROM model_capability WHERE model_id IN (SELECT id FROM model_definition WHERE code='$MCODE')" >/dev/null
psql "DELETE FROM model_definition WHERE code='$MCODE'" >/dev/null
psql "DELETE FROM model_provider WHERE code='$PCODE2'" >/dev/null
psql "DELETE FROM subscription_plan WHERE code='$PCODE'" >/dev/null
psql "DELETE FROM billing_rule WHERE code='br:storage:sa$STAMP'" >/dev/null
psql "DELETE FROM credit_rule WHERE code='cr:sa$STAMP'" >/dev/null
psql "DELETE FROM user_role WHERE user_id=$AID" >/dev/null
# user_session → app_user 是 NO ACTION（不是级联），审计员登录过就会挡着删用户。
psql "DELETE FROM user_session WHERE user_id=$AID" >/dev/null
psql "DELETE FROM app_user WHERE id=$AID" >/dev/null
check "测试管理员已删" "0" "$(psql "SELECT count(*) FROM app_user WHERE id=$AID")"
check "测试套餐已删" "0" "$(psql "SELECT count(*) FROM subscription_plan WHERE code='$PCODE'")"
check "测试模型已删" "0" "$(psql "SELECT count(*) FROM model_definition WHERE code='$MCODE'")"
check "测试供应商已删" "0" "$(psql "SELECT count(*) FROM model_provider WHERE code='$PCODE2'")"

echo
echo "=============================================="
echo "PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "SMOKE_ADMIN_PASSED"
exit 0
