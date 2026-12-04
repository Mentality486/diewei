#!/usr/bin/env bash
set -uo pipefail
WEB=/home/wangchong/projects/diewei/diewei-app/build/web

if [ ! -f "$WEB/index.html" ]; then
  echo "FATAL: 未找到 $WEB/index.html，先跑 flutter build web"
  exit 1
fi

# 8081 已被占用就先停掉旧的，避免“改了代码但看到旧页面”
if ss -lnt "sport = :8081" 2>/dev/null | grep -q LISTEN; then
  echo "8081 已占用，先停止旧实例"
  pkill -f "http.server 8081" 2>/dev/null
  sleep 1
fi

cd "$WEB" || exit 1
nohup python3 -m http.server 8081 --bind 127.0.0.1 > /tmp/diewei-web.log 2>&1 &
echo "WEB_PID=$!"
sleep 2

echo "=== 探测 ==="
curl -s -o /dev/null -w "index=%{http_code}\n" http://127.0.0.1:8081/
curl -s -o /dev/null -w "main.dart.js=%{http_code}\n" http://127.0.0.1:8081/main.dart.js

echo
echo "浏览器打开： http://localhost:8081"
