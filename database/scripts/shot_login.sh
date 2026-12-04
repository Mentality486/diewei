#!/usr/bin/env bash
# 起一个可被 CDP 控制的无头 Edge，跑登录截图，再关掉。
#
# Edge 是 Windows 程序，--remote-debugging-port 监听在 Windows 侧，
# 而脚本在 WSL 里跑：WSL2 的 localhost 转发对 Windows 回环有效（默认镜像网络），
# 实测 127.0.0.1:9222 可达；若不可达则回落到 WSL 侧起 headless shell。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
EDGE="/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
PROFILE=/mnt/c/Users/Administrator/AppData/Local/Temp/diewei-cdp-profile
[ -d /mnt/c/Users/Administrator/AppData/Local/Temp ] || \
  PROFILE=$(ls -d /mnt/c/Users/*/AppData/Local/Temp 2>/dev/null | head -1)/diewei-cdp-profile

pkill -f "remote-debugging-port=9222" 2>/dev/null
rm -rf "$PROFILE" 2>/dev/null

"$EDGE" --headless=new --disable-gpu --no-sandbox --hide-scrollbars \
  --remote-debugging-port=9222 --remote-allow-origins=* \
  --user-data-dir="$(wslpath -w "$PROFILE")" \
  --window-size=1200,900 \
  about:blank >/tmp/edge-cdp.log 2>&1 &

for i in $(seq 1 40); do
  curl -s http://127.0.0.1:9222/json/version >/dev/null 2>&1 && break
  sleep 0.5
done
curl -s http://127.0.0.1:9222/json/version >/dev/null 2>&1 || {
  echo "FATAL: CDP 9222 不可达"; tail -20 /tmp/edge-cdp.log; exit 1; }
echo "CDP 就绪"

python3 database/scripts/cdp_login_shot.py \
  "${1:-http://127.0.0.1:8081/}" "${2:-docs/05-engineering/assets}" \
  "${3:-demo@diewei.local}" "${4:-demo12345678}"
RC=$?

pkill -f "remote-debugging-port=9222" 2>/dev/null
echo "PY_RC=$RC"
