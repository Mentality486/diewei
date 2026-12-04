#!/usr/bin/env bash
# 构建 Web 演示产物。
#
# **必须显式注入 API_BASE_URL**：Web 产物的默认后端地址是 AppConfig 按页面
# 同源推导出来的（kIsWeb 分支），但演示场景要固定连本机 8080——显式传参
# 让产物与「这次演示」绑定，避免以后改了推导规则让演示静默失效。
set -uo pipefail
cd /home/wangchong/projects/diewei/diewei-app || exit 1
export PATH="$HOME/flutter/bin:$PATH"
export PUB_HOSTED_URL=https://pub.flutter-io.cn
export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn

API_URL="${API_BASE_URL:-http://127.0.0.1:8080}"

echo "=== flutter analyze ==="
flutter analyze 2>&1 | tail -3

echo "=== flutter test ==="
flutter test 2>&1 | tail -3

echo "=== flutter build web (API_BASE_URL=$API_URL) ==="
flutter build web --release --dart-define=API_BASE_URL="$API_URL" 2>&1 | tail -4

echo "=== 产物核对 ==="
[ -f build/web/assets/assets/fonts/DieweiSans.ttf ] \
  && echo "中文字体已打进产物 $(stat -c%s build/web/assets/assets/fonts/DieweiSans.ttf) 字节" \
  || { echo "FATAL: 产物里没有中文字体"; exit 1; }
grep -q "$API_URL" build/web/main.dart.js \
  && echo "API 地址已注入：$API_URL" \
  || echo "WARN: main.dart.js 里没找到 $API_URL（dart2js 可能改写了常量拼接）"
echo BUILD_WEB_DONE
