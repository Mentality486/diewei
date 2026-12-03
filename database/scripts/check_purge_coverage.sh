#!/usr/bin/env bash
# 核对注销脚本的清理覆盖度：
#   库里所有带 tenant_id 的表  vs  脚本里 DELETE FROM 的表  vs  自检清单
set -uo pipefail
REPO=/home/wangchong/projects/diewei
S="$REPO/database/scripts/anonymize_and_purge_account.sql"

# 1) 库里所有带 tenant_id 的表
docker cp "$REPO/database/scripts/list_tenant_tables.sql" diewei-pg-verify:/tmp/lt.sql >/dev/null
docker exec diewei-pg-verify psql -U diewei -d diewei_ddl_test -t -A -f /tmp/lt.sql \
    | grep -v '^$' | sort -u > /tmp/all_tenant_tables.txt

# 2) 脚本里真正 DELETE FROM 的表
grep -oE 'DELETE FROM [a-z_]+' "$S" | sed 's/DELETE FROM //' | sort -u > /tmp/deleted.txt

# 3) 脚本自检清单（ARRAY[...] 里的表名）
sed -n '/tbls   text\[\] := ARRAY\[/,/\]/p' "$S" \
    | grep -oE "'[a-z_]+'" | tr -d "'" | sort -u > /tmp/checked.txt

echo "库内带 tenant_id 的表: $(wc -l < /tmp/all_tenant_tables.txt)"
echo "脚本 DELETE 的表:      $(wc -l < /tmp/deleted.txt)"
echo "脚本自检清单的表:      $(wc -l < /tmp/checked.txt)"
echo
echo "--- 库里有、但脚本没 DELETE 的（应只剩三张脱敏表 + 两张主体表）---"
comm -23 /tmp/all_tenant_tables.txt /tmp/deleted.txt
echo
echo "--- 脚本 DELETE 了、但库里没有 tenant_id 列的（应为空）---"
comm -13 /tmp/all_tenant_tables.txt /tmp/deleted.txt
echo
echo "--- 自检清单与 DELETE 清单不一致的 ---"
comm -3 /tmp/deleted.txt /tmp/checked.txt
