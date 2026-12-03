#!/usr/bin/env bash
set -uo pipefail
cd /home/wangchong/projects/diewei
npx --yes @redocly/cli@latest lint docs/04-api/OPENAPI.yaml > /tmp/lint.txt 2>&1
echo "EXIT=$?"
grep -cE '^\s*(error|warning)' /tmp/lint.txt || true
echo "--- errors ---"
grep -E 'error' /tmp/lint.txt | head -40
echo "--- warning types ---"
grep -oE 'warning\s+[a-z0-9-]+' /tmp/lint.txt | sort | uniq -c | sort -rn
echo "--- tail ---"
tail -n 6 /tmp/lint.txt
