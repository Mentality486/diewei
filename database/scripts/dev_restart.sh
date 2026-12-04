#!/usr/bin/env bash
# 只重启后端（不做演示自检，避免触发限流探测）
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
set -a; . ./docker/.env; set +a
export DIEWEI_DB_PASSWORD="$DB_PASSWORD"
export DIEWEI_REDIS_PORT=6380
export DIEWEI_REDIS_PASSWORD="$REDIS_PASSWORD"
export DIEWEI_JWT_USER_SECRET="$JWT_USER_SECRET"
export DIEWEI_JWT_ADMIN_SECRET="$JWT_ADMIN_SECRET"
export AES_MASTER_KEY="$AES_MASTER_KEY"

JAR=diewei-server/diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar
port_busy() { ss -lnt 2>/dev/null | grep -q ':8080 '; }
if port_busy; then
  OLD=$(ss -lntp 2>/dev/null | grep ':8080 ' | grep -oP 'pid=\K[0-9]+' | head -1)
  [ -n "${OLD:-}" ] && { echo "停止旧后端 pid=$OLD"; kill "$OLD" 2>/dev/null; }
  for i in $(seq 1 30); do port_busy || break; sleep 1; done
  port_busy && { kill -9 "${OLD:-}" 2>/dev/null; sleep 2; }
fi
nohup java -jar "$JAR" --server.port=8080 > /tmp/diewei-demo.log 2>&1 &
PID=$!
for i in $(seq 1 120); do
  kill -0 "$PID" 2>/dev/null || { echo "FATAL: 进程退出"; tail -40 /tmp/diewei-demo.log; exit 1; }
  if port_busy && [ "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/actuator/health)" = "200" ]; then
    echo "后端就绪 pid=$PID"; exit 0
  fi
  sleep 1
done
echo "FATAL: 未就绪"; tail -40 /tmp/diewei-demo.log; exit 1
