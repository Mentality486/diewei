#!/usr/bin/env bash
# 渲染 docs/06-ui-prototype/ 下的静态原型并整页截图。
#
# 为什么要有这个脚本：原型是静态 HTML，靠肉眼在浏览器里看容易漏版式问题
# （手机外框内 812px 高度溢出、状态栏图标、中文字形）。
# 截图能进 git，评审时不必开浏览器。
#
# 依赖：python3（内置 http.server）、websocket-client、Windows 侧 Edge。
# 都没有外部字体/CDN 依赖 —— 原型是离线的。
set -u
cd "$(dirname "$0")/../.." || exit 1

ROOT=docs/06-ui-prototype
PORT=8031
CDP_PORT=9222
EDGE="/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"

if [ ! -d "$ROOT" ]; then
  echo "找不到 $ROOT" >&2
  exit 1
fi

# 1) 静态服务
if ! ss -ltn 2>/dev/null | grep -q ":$PORT "; then
  nohup python3 -m http.server "$PORT" --bind 127.0.0.1 --directory "$ROOT" \
    > /tmp/proto-http.log 2>&1 &
  sleep 1.5
fi
CODE=$(curl -s -o /dev/null -w "%{http_code}" "http://127.0.0.1:$PORT/index.html")
if [ "$CODE" != "200" ]; then
  echo "静态服务不可用（HTTP $CODE），看 /tmp/proto-http.log" >&2
  exit 1
fi

# 2) 无头 Edge
if ! curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1; then
  if [ ! -x "$EDGE" ]; then
    echo "找不到 Edge：$EDGE" >&2
    exit 1
  fi
  PROFILE=$(wslpath -w /tmp/proto-edge-profile)
  "$EDGE" --headless=new --remote-debugging-port="$CDP_PORT" \
    --remote-allow-origins='*' --user-data-dir="$PROFILE" \
    --window-size=1440,1000 --hide-scrollbars --disable-gpu about:blank \
    > /tmp/proto-edge.log 2>&1 &
  for _ in $(seq 1 30); do
    curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1 && break
    sleep 0.6
  done
fi
if ! curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1; then
  echo "无头 Edge 没起来，看 /tmp/proto-edge.log" >&2
  exit 1
fi

# 3) 截图
python3 database/scripts/cdp_prototype_shot.py "$ROOT" "$ROOT/shots"
RC=$?
ls -la "$ROOT/shots" 2>/dev/null
exit $RC
