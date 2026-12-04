#!/usr/bin/env bash
# flutter build web 的产物托管在 8081。
#
# 与 start_demo.sh 分工：start_demo.sh 只管后端（8080），本脚本只管前端（8081）。
# 两者都只做「起服务 + 探活」，不负责构建——构建是 zz_build_web.sh 的事，
# 因为构建要 4~5 分钟，每次起服务都重构建会让人误以为卡死。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
WEB=diewei-app/build/web

if [ ! -f "$WEB/index.html" ]; then
  echo "FATAL: 未找到 $WEB/index.html，先跑 database/scripts/build_web.sh"
  exit 1
fi

OLD=$(ss -lntp 2>/dev/null | grep ':8081 ' | grep -oP 'pid=\K[0-9]+' | head -1)
if [ -n "${OLD:-}" ]; then
  echo "停止旧前端 pid=$OLD"
  kill "$OLD" 2>/dev/null
  for i in $(seq 1 20); do ss -lnt | grep -q ':8081 ' || break; sleep 0.5; done
fi
ss -lnt | grep -q ':8081 ' && { echo "FATAL: 8081 仍被占用"; exit 1; }

cd "$WEB" || exit 1
nohup python3 -m http.server 8081 --bind 127.0.0.1 > /tmp/diewei-web.log 2>&1 &
for i in $(seq 1 30); do
  curl -s -o /dev/null http://127.0.0.1:8081/ && break
  sleep 0.5
done

echo "index      HTTP=$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8081/)"
echo "main.dart.js HTTP=$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8081/main.dart.js)"
echo "中文字体   HTTP=$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8081/assets/assets/fonts/DieweiSans.ttf)"
echo
echo "浏览器打开：http://localhost:8081"
echo "演示账号：demo@diewei.local / demo12345678"
