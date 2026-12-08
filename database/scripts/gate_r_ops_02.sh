#!/usr/bin/env bash
# R-OPS-02 真 SMTP 通道端到端验证（门禁）。
#
# 为什么必须真跑：R-OPS-02 的修复正是「管理员建号/重置口令的初始密码要真的送达」。
# 本机既没有 SMTP 服务、Python 3.12 又移除了 smtpd、且无外网，所以自带一个 60 行
# socket 实现的 smtp_sink.py（只收不发），把 SmtpMailSender 端到端跑通：
#   建号（sendInvite 默认 true）→ sink 收到含初始密码的邮件 → 用邮件里的口令能登录
#   → 重置口令 → sink 收到新口令邮件 → 旧口令失效、新口令可用。
# 这比「断言 mail_send_log 多了一行」强得多：它证明邮件里的口令不是装饰。
set -uo pipefail
PORT=18102
BASE="http://127.0.0.1:$PORT"
SINK_PORT=2525
SINK_DIR=/tmp/smtp_sink_gate
API_LOG=/tmp/_rops02_api.log
SINK_LOG=/tmp/_rops02_sink.log
DB_CONTAINER=diewei-postgres
ROOT=/home/wangchong/projects/diewei
cd "$ROOT" || exit 1

JAR=diewei-server/diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先 mvn package"; exit 1; }

pass=0; fail=0
check() {
  if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
  else echo "FAIL  $1  期望 $2 实际 $3"; fail=$((fail+1)); fi
}
check_true() { check "$1" "True" "$([ "$2" = "True" ] && echo True || echo False)"; }
jget() { python3 -c "
import sys,json
d=json.load(sys.stdin)
try: print(d$1)
except (KeyError, IndexError, TypeError): print('None')
" 2>/dev/null; }
b() { jget "$1" < /tmp/_rops02_body.json; }
psql() { docker exec "$DB_CONTAINER" psql -U diewei -d diewei -t -A -c "$1" 2>/dev/null | head -1; }

stop_por() { # 停 18102 上的一切
  for p in $(ss -lntp 2>/dev/null | grep ":$1 " | grep -oP 'pid=\K[0-9]+' | sort -u); do kill "$p" 2>/dev/null; done
  for i in $(seq 1 20); do ss -lnt 2>/dev/null | grep -q ":$1 " || return 0; sleep 1; done
  for p in $(ss -lntp 2>/dev/null | grep ":$1 " | grep -oP 'pid=\K[0-9]+' | sort -u); do kill -9 "$p" 2>/dev/null; done
}
cleanup() {
  stop_por "$PORT"
  [ -n "${SINK_PID:-}" ] && kill "$SINK_PID" 2>/dev/null
  # 把演示实例（8080，邮件关闭）拉回来，别把环境留在「只有一个门禁实例」的状态
  DIEWEI_MAIL_ENABLED=false nohup java -jar "$JAR" --server.port=8080 > /tmp/diewei-demo.log 2>&1 &
}
trap cleanup EXIT

echo "=== 0 准备：起 SMTP sink + 一个启用邮件的 api 实例（端口 $PORT） ==="
rm -rf "$SINK_DIR"; mkdir -p "$SINK_DIR"
stop_por "$PORT"
python3 "$ROOT/database/scripts/smtp_sink.py" --port "$SINK_PORT" --dir "$SINK_DIR" > "$SINK_LOG" 2>&1 &
SINK_PID=$!
for i in $(seq 1 30); do ss -lnt 2>/dev/null | grep -q ":$SINK_PORT " && break; sleep 0.5; done
if ! ss -lnt 2>/dev/null | grep -q ":$SINK_PORT "; then echo "FATAL: sink 未监听 $SINK_PORT"; tail -20 "$SINK_LOG"; exit 1; fi
echo "sink 监听 $SINK_PORT"

ENV_FILE=$ROOT/docker/.env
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
export DIEWEI_ADMIN_EMAIL="$(g DIEWEI_ADMIN_EMAIL)"
export DIEWEI_ADMIN_PASSWORD="$(g DIEWEI_ADMIN_PASSWORD)"
export DIEWEI_ADMIN_USERNAME="$(g DIEWEI_ADMIN_USERNAME)"
# 邮件通道：指向本机 sink，不开 STARTTLS/AUTH
export DIEWEI_MAIL_ENABLED=true
export DIEWEI_MAIL_HOST=127.0.0.1
export DIEWEI_MAIL_PORT="$SINK_PORT"
export DIEWEI_MAIL_FROM="noreply@diewei.local"
export DIEWEI_MAIL_STARTTLS=false
export DIEWEI_MAIL_SSL=false

# 清限流键，避免连续登录 429
docker exec diewei-redis redis-cli -a "$DIEWEI_REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern 'diewei:rl:*' 2>/dev/null | while read -r k; do
  [ -z "$k" ] && continue
  docker exec diewei-redis redis-cli -a "$DIEWEI_REDIS_PASSWORD" --no-auth-warning DEL "$k" >/dev/null 2>&1
done

rm -f "$API_LOG"
nohup java -jar "$JAR" --server.port="$PORT" > "$API_LOG" 2>&1 &
APP_PID=$!
for i in $(seq 1 120); do
  kill -0 "$APP_PID" 2>/dev/null || { echo "FATAL: api 退出"; tail -40 "$API_LOG"; exit 1; }
  c=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/actuator/health" 2>/dev/null || true)
  [ "$c" = "200" ] && break; sleep 1
done
[ "$c" = "200" ] || { echo "FATAL: api 未就绪"; tail -40 "$API_LOG"; exit 1; }
echo "api 就绪 pid=$APP_PID"

TOK=""
req() {
  local m=$1 p=$2 d=${3:-}
  local -a args=(-s -o /tmp/_rops02_body.json -w '%{http_code}' -X "$m" "$BASE$p")
  [ -n "$TOK" ] && args+=(-H "Authorization: Bearer $TOK")
  [ -n "$d" ] && args+=(-H 'Content-Type: application/json' -d "$d")
  HTTP=$(curl "${args[@]}")
}

# 取 sink 里最新一封邮件，解析 subject / body，并抽出「初始密码」
newest_mail() {
  python3 - "$SINK_DIR" "$1" <<'PY'
import sys, os, email
from email.header import decode_header, make_header
d, kind = sys.argv[1], sys.argv[2]
files = sorted(f for f in os.listdir(d) if f.endswith('.eml'))
if not files:
    print("NONE|NONE|NONE"); sys.exit(0)
raw = open(os.path.join(d, files[-1]), 'rb').read()
msg = email.message_from_bytes(raw)
subj = str(make_header(decode_header(msg.get('Subject', ''))))
if msg.is_multipart():
    body = ''
    for part in msg.walk():
        if part.get_content_type() == 'text/plain':
            body = (part.get_payload(decode=True) or b'').decode(part.get_content_charset() or 'utf-8', 'replace')
else:
    body = (msg.get_payload(decode=True) or b'').decode(msg.get_content_charset() or 'utf-8', 'replace')
import re
pw = 'NONE'
if kind == 'invite':
    m = re.search(r'初始密码：(\S+)', body)
elif kind == 'reset':
    m = re.search(r'新的初始密码：(\S+)', body)
else:
    m = None
if m: pw = m.group(1)
print(f"{files[-1]}|{subj}|{pw}")
PY
}
wait_mail_count() { # $1=期望最少封数, 最多等 15s
  for i in $(seq 1 30); do
    n=$(ls -1 "$SINK_DIR"/*.eml 2>/dev/null | wc -l)
    [ "$n" -ge "$1" ] && return 0; sleep 0.5
  done
  return 1
}

echo
echo "=== 1 超管登录 ==="
SU_PW="$(g DIEWEI_ADMIN_PASSWORD)"
req POST /api/v1/admin/auth/login "{\"username\":\"superadmin\",\"password\":\"$SU_PW\"}"
check "超管登录 code=0" "0" "$(b '["code"]')"
TOK=$(b '["data"]["accessToken"]')
check_true "拿到超管 accessToken" "$([ -n "$TOK" ] && [ "$TOK" != "None" ] && echo True || echo False)"

echo
echo "=== 2 邮件已接入时建号：sendInvite 默认 true，必须真发出邀请邮件 ==="
STAMP=$(date +%s)
AUSER="rops$STAMP"
req POST /api/v1/admin/admins \
  "{\"username\":\"$AUSER\",\"displayName\":\"邮件验证 $STAMP\",\"email\":\"$AUSER@diewei.local\",\"roleCodes\":[\"AUDITOR\"]}"
check "建号 HTTP 201（邮件可投递，不再 2014）" "201" "$HTTP"
check "建号 code=0" "0" "$(b '["code"]')"
AID=$(b '["data"]["id"]')
check_true "建号接口不返回明文口令（契约：初始密码只走邮件）" \
  "$(python3 -c "import json;print('True' if 'initialPassword' not in json.load(open('/tmp/_rops02_body.json'))['data'] else 'False')")"

if wait_mail_count 1; then
  IFS='|' read -r F1 SUBJ1 PW1 < <(newest_mail invite)
  check "sink 收到邀请邮件" "True" "$([ "$F1" != "NONE" ] && echo True || echo False)"
  check "邀请邮件主题含『账号已创建』" "True" "$(echo "$SUBJ1" | grep -q '账号已创建' && echo True || echo False)"
  check_true "邀请邮件里抽到了初始口令" "$([ "$PW1" != "NONE" ] && [ -n "$PW1" ] && echo True || echo False)"
else
  F1=NONE; SUBJ1=NONE; PW1=NONE
  check "sink 收到邀请邮件" "True" "False"
fi

echo
echo "=== 3 用邮件里的口令登录（证明送达的口令真能用，不是装饰） ==="
if [ "$PW1" != "NONE" ] && [ -n "$PW1" ]; then
  req POST /api/v1/admin/auth/login "{\"username\":\"$AUSER\",\"password\":\"$PW1\"}"
  check "用邀请邮件里的口令能登录 code=0" "0" "$(b '["code"]')"
  NEWTOK=$(b '["data"]["accessToken"]')
  check_true "登录拿到 accessToken" "$([ -n "$NEWTOK" ] && [ "$NEWTOK" != "None" ] && echo True || echo False)"
else
  echo "SKIP  没抽到口令，跳过登录验证"; check "用邀请邮件里的口令能登录 code=0" "SKIP" "SKIP"
fi

echo
echo "=== 4 重置口令：响应返回明文 + 再发一封新口令邮件 ==="
req POST "/api/v1/admin/admins/$AID/reset-password" '{"reason":"门禁验证重置口令同时发邮件"}'
check "重置口令 HTTP 200" "200" "$HTTP"
check "重置口令 code=0" "0" "$(b '["code"]')"
NEWPW=$(b '["data"]["initialPassword"]')
check_true "响应返回了新明文口令" "$([ -n "$NEWPW" ] && [ "$NEWPW" != "None" ] && echo True || echo False)"
if wait_mail_count 2; then
  IFS='|' read -r F2 SUBJ2 PW2 < <(newest_mail reset)
  check "sink 收到重置口令邮件" "True" "$([ "$F2" != "NONE" ] && echo True || echo False)"
  check "重置邮件主题含『初始口令已重置』" "True" "$(echo "$SUBJ2" | grep -q '初始口令已重置' && echo True || echo False)"
  check "邮件里的新口令与响应一致" "$NEWPW" "$PW2"
else
  check "sink 收到重置口令邮件" "True" "False"
fi

echo
echo "=== 5 重置后：旧口令失效、新口令可用 ==="
if [ "$PW1" != "NONE" ] && [ -n "$PW1" ]; then
  req POST /api/v1/admin/auth/login "{\"username\":\"$AUSER\",\"password\":\"$PW1\"}"
  check "旧口令已失效（登录报 2001）" "2001" "$(b '["code"]')"
fi
req POST /api/v1/admin/auth/login "{\"username\":\"$AUSER\",\"password\":\"$NEWPW\"}"
check "新口令可登录 code=0" "0" "$(b '["code"]')"

echo
echo "=== 6 mail_send_log 落库：provider=SMTP / status=SENT 至少 2 条 ==="
n_sent=$(psql "SELECT count(*) FROM mail_send_log WHERE user_id=$AID AND provider='SMTP' AND send_status='SENT'")
check_true "SMTP 成功投递记录 >= 2" "$([ "${n_sent:-0}" -ge 2 ] && echo True || echo False)"
types=$(psql "SELECT string_agg(DISTINCT mail_type, ',' ORDER BY mail_type) FROM mail_send_log WHERE user_id=$AID")
check_true "邮件类型含 OTHER(邀请) 与 RESET_PASSWORD(重置)" \
  "$(echo "$types" | grep -q 'OTHER' && echo "$types" | grep -q 'RESET_PASSWORD' && echo True || echo False)"
check_true "重置接口未暴露在 log 里的失败" "$(grep -q 'ERROR' "$API_LOG" && echo False || echo True)"

echo
echo "=== 7 清理 ==="
psql "DELETE FROM user_session WHERE user_id=$AID" >/dev/null
psql "DELETE FROM mail_send_log WHERE user_id=$AID" >/dev/null
psql "DELETE FROM user_role WHERE user_id=$AID" >/dev/null
psql "DELETE FROM app_user WHERE id=$AID" >/dev/null
check "测试管理员已删（含 user_role）" "0" \
  "$(psql "SELECT count(*) FROM app_user WHERE username='$AUSER'")"

echo
echo "=============================================="
echo "PASS=$pass FAIL=$fail"
if [ "$fail" -eq 0 ]; then echo "R_OPS_02_PASSED"; exit 0; else echo "R_OPS_02_FAILED"; exit 1; fi
