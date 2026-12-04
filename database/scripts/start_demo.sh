#!/usr/bin/env bash
# 开发态一键起演示环境：后端 8080 + 前端静态 8081（前端由 serve_web.sh 负责）。
# 密钥从 docker/.env 读，不写死（AGENTS.md §5.6）。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1

set -a
. ./docker/.env
set +a
export DIEWEI_DB_PASSWORD="$DB_PASSWORD"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"

JAR=diewei-server/diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "FATAL: 缺 jar，先跑 mvn -DskipTests package"; exit 1; }

port_busy() { ss -lnt 2>/dev/null | grep -q ':8080 '; }

# 旧实例必须先真正退出并释放端口。上一版只 sleep 3 就起新实例，
# 结果旧 JVM 还在关停、新实例撞 "Port 8080 was already in use" 直接失败，
# 而脚本只 grep 日志就以为起来了 —— 演示时的 curl 全打到已被杀的进程上（HTTP=000）。
if port_busy; then
  OLD=$(ss -lntp 2>/dev/null | grep ':8080 ' | grep -oP 'pid=\K[0-9]+' | head -1)
  if [ -n "${OLD:-}" ]; then
    echo "停止旧后端 pid=$OLD"
    kill "$OLD" 2>/dev/null
    for i in $(seq 1 30); do
      port_busy || break
      sleep 1
    done
    port_busy && { kill -9 "$OLD" 2>/dev/null; sleep 2; }
  fi
  port_busy && { echo "FATAL: 8080 仍被占用，占用者："; ss -lntp | grep ':8080 '; exit 1; }
fi

nohup java -jar "$JAR" --server.port=8080 > /tmp/diewei-demo.log 2>&1 &
PID=$!
echo "后端启动中 pid=$PID"

# 探活以「端口在听 + health 200」为准，不以日志出现 Started 为准：
# 日志里出现 Started 之后仍有短暂窗口返回 503，而进程崩了日志也会留着上一轮的 Started。
OK=0
for i in $(seq 1 120); do
  kill -0 "$PID" 2>/dev/null || { echo "FATAL: 进程已退出"; tail -30 /tmp/diewei-demo.log; exit 1; }
  if port_busy && [ "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/actuator/health)" = "200" ]; then
    OK=1; break
  fi
  sleep 1
done
[ "$OK" = "1" ] || { echo "FATAL: 后端未就绪"; tail -30 /tmp/diewei-demo.log; exit 1; }
echo "后端就绪（health 200）"

echo "前端 HTTP=$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8081/)"

echo "--- 登录演示账号 ---"
RESP=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"demo@diewei.local","password":"demo12345678","deviceId":"demo-web-0001","deviceName":"演示浏览器","platform":"WEB"}')
TOKEN=$(printf '%s' "$RESP" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["accessToken"])' 2>/dev/null)
[ -n "${TOKEN:-}" ] || { echo "FATAL: 演示账号登录失败：$RESP"; exit 1; }
echo "登录成功"

echo "--- /me ---"
curl -s http://127.0.0.1:8080/api/v1/me -H "Authorization: Bearer $TOKEN" \
  | python3 -c 'import sys,json;d=json.load(sys.stdin)["data"];print("  user:",d["user"]["email"]);print("  quota:",d["quota"]["token"]["availableAmount"]);print("  theme:",d["settings"]["themeMode"])'

echo "--- 会话来源（V8：ip_address / user_agent）---"
curl -s http://127.0.0.1:8080/api/v1/auth/sessions -H "Authorization: Bearer $TOKEN" \
  | python3 -c 'import sys,json;[print("  ",s.get("deviceName"),"|",s.get("ipAddress"),"| current="+str(s["current"])) for s in json.load(sys.stdin)["data"]["items"]]'

echo "--- 限流：auth.forgot 5 次/小时/IP，第 6 次应 429 ---"
for i in 1 2 3 4 5 6; do
  R=$(curl -s -D /tmp/_rl_h -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8080/api/v1/auth/forgot-password \
    -H 'Content-Type: application/json' -d "{\"email\":\"rl-probe-$i-$RANDOM@example.com\"}")
  RA=$(grep -i '^retry-after:' /tmp/_rl_h | tr -d '\r' | awk '{print $2}')
  echo "  #$i HTTP=$R${RA:+ Retry-After=${RA}s}"
done
echo ALL_DONE
