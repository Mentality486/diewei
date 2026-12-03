#!/usr/bin/env bash
# 打印若干表的 CHECK 约束（用于写种子数据时核对枚举取值）
set -uo pipefail
META=${1:-/tmp/meta.txt}
shift || true
for t in "$@"; do
    echo "=== $t ==="
    grep "^K~${t}~" "$META" | awk -F'~' '$4=="CHECK" {print "  " $3 " :: " $5}'
done
