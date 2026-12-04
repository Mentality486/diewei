#!/usr/bin/env bash
# 跑单个模块的单测（含依赖模块编译）。
set -uo pipefail
MOD="${1:-diewei-application}"
cd /home/wangchong/projects/diewei/diewei-server || exit 1
mvn -o -B -pl "$MOD" -am test 2>&1 | grep -E 'Tests run|ERROR|BUILD|\[INFO\] Running' | head -40
echo "UT_EXIT=${PIPESTATUS[0]}"
