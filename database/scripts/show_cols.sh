#!/usr/bin/env bash
# 打印若干表的列（* 表示 NOT NULL），用于写种子数据前核对列名
set -uo pipefail
META=${1:-/tmp/meta.txt}
shift || true
for t in "$@"; do
    echo "=== $t ==="
    grep "^C~${t}~" "$META" | awk -F'~' '{printf "  %s %s%s\n", $3, $4, ($5=="NO" ? " NOT NULL" : "")}'
done
