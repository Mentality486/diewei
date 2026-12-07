#!/usr/bin/env bash
# 用无头 Edge + CDP 走完「登录 → 五个页签」，把截图落到 docs/05-engineering/assets/app/。
#
# 为什么需要：Flutter Web 的版式问题（溢出、错位、中文变方框）只能在真渲染里看，
# 截图能进 git，评审时不必自己开浏览器。WSL 里没有 Chrome，只能借 Windows 侧 Edge。
#
# 用法：
#   bash database/scripts/shot_app.sh          # 六个页签的静态基线图
#   bash database/scripts/shot_app.sh --chat   # 额外发一条消息，验证流式回复真的落地
#
# 两种模式分开的原因：发消息会改变会话状态（多一条消息、多一个会话），
# 静态基线图必须每次截出来都一样，才能当作版式回归的比对基准。
#
# 前提：8081 已托管 diewei-app/build/web，8080 后端在跑。
set -u
cd "$(dirname "$0")/../.." || exit 1

MODE="${1:-shots}"
OUT=docs/05-engineering/assets/app
PORT=8081
CDP_PORT=9222
EDGE="/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
BASE_URL="${BASE_URL:-http://127.0.0.1:8081/}"

mkdir -p "$OUT"

CODE=$(curl -s -o /dev/null -w "%{http_code}" --max-time 5 "http://127.0.0.1:$PORT/")
if [ "$CODE" != "200" ]; then
  echo "前端不可用（HTTP $CODE）：先 bash database/scripts/serve_web.sh" >&2
  exit 1
fi
CODE=$(curl -s -o /dev/null -w "%{http_code}" --max-time 5 "http://127.0.0.1:8080/actuator/health")
if [ "$CODE" != "200" ]; then
  echo "后端不可用（HTTP $CODE）：先 bash database/scripts/start_demo.sh" >&2
  exit 1
fi

if ! curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1; then
  if [ ! -x "$EDGE" ]; then
    echo "找不到 Edge：$EDGE" >&2
    exit 1
  fi
  PROFILE=$(wslpath -w /tmp/diewei-app-edge-profile)
  "$EDGE" --headless=new --remote-debugging-port="$CDP_PORT" \
    --remote-allow-origins='*' --user-data-dir="$PROFILE" \
    --window-size=430,932 --hide-scrollbars --disable-gpu about:blank \
    > /tmp/app-edge.log 2>&1 &
  for _ in $(seq 1 40); do
    curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1 && break
    sleep 0.6
  done
fi
if ! curl -s "http://127.0.0.1:$CDP_PORT/json/version" > /dev/null 2>&1; then
  echo "无头 Edge 没起来，看 /tmp/app-edge.log" >&2
  exit 1
fi

if [ "$MODE" = "--chat" ]; then
  python3 database/scripts/cdp_app_chat.py "$BASE_URL" "$OUT"
  RC=$?
else
  python3 database/scripts/cdp_app_shot.py "$BASE_URL" "$OUT"
  RC=$?
fi
echo "---"
ls -la "$OUT"
exit $RC
