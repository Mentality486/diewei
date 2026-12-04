#!/usr/bin/env bash
# 统计三端规模，供验收报告使用。
set -uo pipefail
ROOT=/home/wangchong/projects/diewei
cd "$ROOT/diewei-server" || exit 1

echo "--- main 按模块 ---"
total_f=0; total_l=0
for m in diewei-common diewei-domain diewei-security diewei-gateway diewei-application diewei-api diewei-admin diewei-worker diewei-boot; do
  d="$m/src/main/java"
  [ -d "$d" ] || { echo "$m 0 0"; continue; }
  f=$(find "$d" -name '*.java' | wc -l)
  l=$(find "$d" -name '*.java' -exec cat {} + | wc -l)
  echo "$m $f $l"
  total_f=$((total_f+f)); total_l=$((total_l+l))
done
echo "MAIN_TOTAL $total_f $total_l"

echo "--- test 按模块 ---"
tf=0; tl=0
for m in diewei-common diewei-domain diewei-security diewei-application diewei-api diewei-boot; do
  d="$m/src/test/java"
  [ -d "$d" ] || continue
  f=$(find "$d" -name '*.java' | wc -l)
  l=$(find "$d" -name '*.java' -exec cat {} + | wc -l)
  echo "$m $f $l"
  tf=$((tf+f)); tl=$((tl+l))
done
echo "TEST_TOTAL $tf $tl"

echo "--- git 状态 ---"
cd "$ROOT" || exit 1
git status --porcelain | wc -l
echo "--- 迁移文件 ---"
ls database/migrations/*.sql | wc -l
wc -l database/migrations/V*.sql | tail -1
