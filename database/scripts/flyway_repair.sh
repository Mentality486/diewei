#!/usr/bin/env bash
# 清掉本地开发库里 V9/V10 的 Flyway 历史，让它们重新应用。
#
# 为什么可以这么做：V9/V10 是第 5 批新增、尚未 git 提交（未交付任何环境）的迁移，
# 「已交付的迁移只增不改」不适用于它们。本次改动只是把注释里的决策编号从
# D-082/D-084 更正为 D-087/D-089（原编号已被 AC-P5-09 与 agent_setting 占用），
# 语义未变。两个脚本本身都幂等（ON CONFLICT DO NOTHING / 纯 UPDATE），重放安全。
#
# 交付后若再需要改内容，必须新建 V11，不能再用这个脚本。
set -uo pipefail
PSQL='docker exec diewei-postgres psql -U diewei -d diewei -t -A'

echo "--- 改前 ---"
$PSQL -c "SELECT version, checksum, success FROM flyway_schema_history ORDER BY installed_rank"

$PSQL -c "DELETE FROM flyway_schema_history WHERE version IN ('9','10')"

echo "--- 改后 ---"
$PSQL -c "SELECT version, checksum, success FROM flyway_schema_history ORDER BY installed_rank"

echo "--- 确认 V9 数据仍在（重放会 DO NOTHING，不该翻倍） ---"
$PSQL -c "SELECT count(*) FROM model_provider WHERE code='local-gw' AND deleted_at IS NULL"
$PSQL -c "SELECT count(*) FROM model_definition m JOIN model_provider p ON p.id=m.provider_id WHERE p.code='local-gw' AND m.deleted_at IS NULL"
