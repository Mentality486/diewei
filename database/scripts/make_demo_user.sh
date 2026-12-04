#!/usr/bin/env bash
set -uo pipefail
BASE=http://127.0.0.1:8080/api/v1
EMAIL="demo@diewei.local"
PASS="demo12345678"

echo "=== 1. 注册（已存在则忽略 1101） ==="
curl -s -X POST "$BASE/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASS\",\"displayName\":\"演示账号\"}" | head -c 400
echo

echo "=== 2. 直连库把邮箱标记为已验证（验证码只在 Redis，脚本不解密） ==="
set -a; . /home/wangchong/projects/diewei/docker/.env; set +a
docker exec -e PGPASSWORD="$DB_PASSWORD" diewei-postgres \
  psql -U "$DB_USER" -d "$DB_NAME" -tAc \
  "UPDATE app_user SET email_verified = TRUE WHERE email_normalized = lower('$EMAIL') RETURNING id" 2>&1

echo "=== 3. 登录 ==="
curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"$PASS\",\"deviceName\":\"演示浏览器\",\"platform\":\"WEB\"}" \
  -o /tmp/login.json -w "http=%{http_code}\n"
python3 - <<'PY'
import json
d=json.load(open('/tmp/login.json'))
print("code=",d.get('code'))
u=d.get('data',{}).get('user',{})
print("user=",u)
t=d.get('data',{}).get('accessToken','')
print("token_len=",len(t))
open('/tmp/token.txt','w').write(t)
PY

echo "=== 4. /me ==="
curl -s "$BASE/me" -H "Authorization: Bearer $(cat /tmp/token.txt)" | head -c 900
echo

echo "=== 演示账号 ==="
echo "邮箱: $EMAIL"
echo "密码: $PASS"
