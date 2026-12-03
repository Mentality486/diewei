#!/usr/bin/env bash
# 在一次性库里按顺序跑 V1~V7，验证 DDL 能一次性执行成功（阶段 3 出口条件的复验）。
# 用 diewei-pg-verify 容器（55432），库名每次新建，跑完删除。
set -uo pipefail
cd /home/wangchong/projects/diewei

DB=diewei_v7_check
PSQL="docker exec -i diewei-pg-verify psql -U diewei -v ON_ERROR_STOP=1 -q"

$PSQL -d postgres -c "DROP DATABASE IF EXISTS $DB;" >/dev/null 2>&1
$PSQL -d postgres -c "CREATE DATABASE $DB;" >/dev/null 2>&1

rc=0
for f in database/migrations/V*__*.sql; do
    out=$(docker exec -i diewei-pg-verify psql -U diewei -d "$DB" -v ON_ERROR_STOP=1 -q -f - < "$f" 2>&1)
    if [ $? -ne 0 ]; then
        echo "FAIL $(basename "$f")"
        echo "$out" | tail -20
        rc=1
        break
    fi
    echo "OK   $(basename "$f")"
done

if [ $rc -eq 0 ]; then
    echo "--- email_verified 列 ---"
    docker exec -i diewei-pg-verify psql -U diewei -d "$DB" -q -c \
        "SELECT column_name, data_type, is_nullable, column_default FROM information_schema.columns
          WHERE table_name='app_user' AND column_name='email_verified';"
    echo "--- mail_send_log 表数 ---"
    docker exec -i diewei-pg-verify psql -U diewei -d "$DB" -q -c \
        "SELECT count(*) AS mail_send_log_cols FROM information_schema.columns WHERE table_name='mail_send_log';"
    echo "--- 表总数 ---"
    docker exec -i diewei-pg-verify psql -U diewei -d "$DB" -q -t -c \
        "SELECT count(*) FROM information_schema.tables WHERE table_schema='public';"
    echo "--- ck_mail_log_provider 反例（应为 ERROR） ---"
    docker exec -i diewei-pg-verify psql -U diewei -d "$DB" -q -c \
        "INSERT INTO mail_send_log (to_email, mail_type, subject, provider, send_status)
         VALUES ('a@b.com','VERIFY_EMAIL','t','LOG','SENT');" 2>&1 | tail -3
fi

$PSQL -d postgres -c "DROP DATABASE IF EXISTS $DB;" >/dev/null 2>&1
exit $rc
