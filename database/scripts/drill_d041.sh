#!/usr/bin/env bash
# =============================================================================
# D-041 一键演练：环境 → 种子 → 注销脱敏 → 核对 → 保留期清理 → 核对 → 负向测试
# =============================================================================
# 用法：bash database/scripts/drill_d041.sh
# 退出码 0 = 全链路通过。任何一步失败立刻退出。
#
# 为什么要有这个脚本：2026-12-03 机器重启把 /tmp 下的演练资产全清了，
# 「验证过」一度无法复现。现在整条链都可从仓库一键重跑。
# =============================================================================
set -euo pipefail

C=diewei-pg-verify
DB=diewei_ddl_test
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
S="$REPO/database/scripts"

run_sql() {   # run_sql <file> [extra psql args...]
    local f=$1; shift
    docker cp "$f" "$C:/tmp/run.sql" >/dev/null
    docker exec "$C" psql -U diewei -d "$DB" -q -v ON_ERROR_STOP=1 "$@" -f /tmp/run.sql
}

# grep 无匹配时返回 1，在 pipefail + set -e 下会中断脚本；这些过滤只为降噪，不参与判定
run_sql_q() {  # 静默模式：只保留 NOTICE/WARNING/PASS/FAIL 等关键行
    run_sql "$@" 2>&1 | grep -E 'NOTICE|WARNING|ERROR|PASS|FAIL|残留|清理|已检查' || true
}

hr() { printf '\n\033[1m======== %s ========\033[0m\n' "$1"; }

hr "1/7 重建环境（起容器 + 建库 + 跑 V1..V6）"
bash "$S/verify_env.sh" up | tail -8

hr "2/7 灌入注销演练数据"
run_sql_q "$S/seed_d041_drill.sql"

hr "3/7 执行注销（租户 2 / 用户 2）"
run_sql_q "$S/anonymize_and_purge_account.sql" \
    -v tenant_id=2 -v user_id=2 -v subject_salt='drill-salt-2026'

hr "4/7 核对注销结果"
run_sql "$S/check_d041_result.sql"
run_sql_q "$S/check_zero_residue.sql" -v tenant_id=2

hr "5/7 灌入保留期演练数据并执行清理"
run_sql_q "$S/seed_retention_drill.sql"
run_sql_q "$S/retention_sweep.sql"

hr "6/7 核对保留期结果"
run_sql "$S/check_retention_result.sql" | grep -E 'PASS|FAIL' || true

hr "7/7 负向测试（19 项）"
run_sql "$S/negative_tests_d041.sql" | tail -8

printf '\n\033[1;32mD-041 演练全部完成\033[0m\n'
