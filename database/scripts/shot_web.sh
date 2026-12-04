#!/usr/bin/env bash
# 用无头 Edge 对运行中的演示前端截图，输出到 docs/05-engineering/assets/。
#
# 两个坑（都实测踩过）：
#  1. Edge 是 Windows 程序，写不了 WSL 内部路径（/tmp/...）——会报
#     "Failed to write file ...: 系统找不到指定的路径"，而退出码仍是 0，
#     所以「命令成功但没文件」是常态，必须检查文件是否真的落盘。
#  2. Flutter Web 首帧是 canvas，要等引擎画完；用 --virtual-time-budget 推进虚拟时间。
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
OUT_DIR=docs/05-engineering/assets
mkdir -p "$OUT_DIR"

URL=${1:-http://127.0.0.1:8081/}
NAME=${2:-stage6-demo-home}
EDGE="/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"

# 先落到 Windows 能写的位置（用户临时目录），再拷回仓库。
#
# 注意：**WSL 用户名与 Windows 用户名不是一回事**——本机 WSL 是 wangchong、
# Windows 是 Administrator，按 $USER 拼出来的路径不存在，Edge 会静默不写文件
# （退出码仍是 0）。所以这里只按实际存在的目录探测，不猜用户名。
WIN_TMP=$(ls -d /mnt/c/Users/*/AppData/Local/Temp 2>/dev/null | grep -v 'Default' | head -1)
[ -n "$WIN_TMP" ] && [ -d "$WIN_TMP" ] || { echo "FATAL: 找不到 Windows 临时目录"; exit 1; }

SHOT_WIN="$WIN_TMP/diewei-$NAME.png"
rm -f "$SHOT_WIN"

"$EDGE" --headless=new --disable-gpu --no-sandbox --hide-scrollbars \
  --window-size=1200,900 \
  --virtual-time-budget=15000 \
  --screenshot="$(wslpath -w "$SHOT_WIN")" \
  "$URL" >/dev/null 2>&1

if [ ! -f "$SHOT_WIN" ]; then
  echo "FAIL: Edge 未生成截图（检查 URL=$URL 是否在跑）"
  exit 1
fi
cp "$SHOT_WIN" "$OUT_DIR/$NAME.png"
echo "OK $OUT_DIR/$NAME.png $(stat -c%s "$OUT_DIR/$NAME.png") bytes"
