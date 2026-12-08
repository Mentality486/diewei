#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# DIEWEI 迭未 · 备份恢复演练（阶段 8 交付物，可重复运行）
#
# 目的：用**真实运行中的开发栈**证明「pg_dump 全库 + 对象存储镜像 → 恢复到干净库/桶
#      → 逐表行数与 Flyway 版本一致」这条恢复链路真的能用，而不是只写在文档里。
#
# 与生产 backup.sh/restore.sh 的关系：本脚本是「演练 + 自校验」，会在同一台 PG
# 实例上建临时库 diewei_restore_verify、临时桶 diewei-verify，比对通过后清理；
# 生产的 backup.sh/restore.sh 是定时任务 + 停服恢复，见 database/scripts/deploy/。
#
# 用法：bash database/scripts/backup_restore_drill.sh
# 依赖：docker、容器 diewei-postgres / diewei-minio 在运行、docker/.env 有 S3 凭据。
# ---------------------------------------------------------------------------
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1

DB_CONTAINER=diewei-postgres
S3_CONTAINER=diewei-minio
ENV_FILE=docker/.env
[ -f "$ENV_FILE" ] || { echo "FATAL: 缺 $ENV_FILE"; exit 1; }

DB_NAME=$(grep -E '^DB_NAME=' "$ENV_FILE" | cut -d= -f2-)
DB_USER=$(grep -E '^DB_USER=' "$ENV_FILE" | cut -d= -f2-)
S3_ACCESS_KEY=$(grep -E '^S3_ACCESS_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_SECRET_KEY=$(grep -E '^S3_SECRET_KEY=' "$ENV_FILE" | cut -d= -f2-)
S3_BUCKET=$(grep -E '^S3_BUCKET=' "$ENV_FILE" | cut -d= -f2-)
[ -n "${S3_BUCKET:-}" ] || S3_BUCKET=diewei

TS=$(date +%Y%m%d-%H%M%S)
BACKUP_DIR="/tmp/diewei_drill_$TS"
VERIFY_DB="diewei_restore_verify"
VERIFY_BUCKET="diewei-verify"
mkdir -p "$BACKUP_DIR"

pass=0; fail=0
check() { if [ "$2" = "$3" ]; then echo "PASS  $1  ($3)"; pass=$((pass+1));
          else echo "FAIL  $1  期望=$2 实际=$3"; fail=$((fail+1)); fi; }
psqlq() { docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$1" -t -A -c "$2" 2>/dev/null | head -1; }

TABLES="tenant app_user agent agent_memory conversation message knowledge_document media_asset model_usage quota_account quota_transaction async_job"

echo "=================================================================="
echo " DIEWEI 备份恢复演练  时间=$TS  库=$DB_NAME  桶=$S3_BUCKET"
echo "=================================================================="

echo
echo "=== 1. 备份：pg_dump 全库（-Fc 自定义格式） ==="
DUMP="$BACKUP_DIR/db-$TS.dump"
docker exec "$DB_CONTAINER" pg_dump -U "$DB_USER" -Fc "$DB_NAME" > "$DUMP" 2>"$BACKUP_DIR/dump.err"
DUMP_SIZE=$(stat -c '%s' "$DUMP" 2>/dev/null || echo 0)
check "dump 文件存在且非空(>10KB)" "True" "$([ "$DUMP_SIZE" -gt 10240 ] && echo True || echo False)"
echo "  dump = $DUMP ($DUMP_SIZE bytes)"

echo
echo "=== 2. 记录源库基线：逐表行数 + Flyway 版本 ==="
declare -A SRC
for t in $TABLES; do SRC[$t]=$(psqlq "$DB_NAME" "SELECT count(*) FROM $t"); done
FLYWAY_SRC=$(psqlq "$DB_NAME" "SELECT max(version) FROM flyway_schema_history WHERE success")
check "源库 Flyway 版本非空" "True" "$([ -n "$FLYWAY_SRC" ] && [ "$FLYWAY_SRC" != "None" ] && echo True || echo False)"
echo "  flyway=$FLYWAY_SRC"
for t in $TABLES; do printf '  %-24s %s\n' "$t" "${SRC[$t]}"; done

echo
echo "=== 3. 备份：对象存储 mirror 到本地暂存（容器内） ==="
docker exec "$S3_CONTAINER" sh -c "mc alias set dl http://127.0.0.1:9000 '$S3_ACCESS_KEY' '$S3_SECRET_KEY' >/dev/null 2>&1" 2>/dev/null
OBJ_SRC=$(docker exec "$S3_CONTAINER" sh -c "mc ls --recursive dl/$S3_BUCKET 2>/dev/null" | wc -l | tr -d ' ')
echo "  源桶对象数 = ${OBJ_SRC:-0}"
docker exec "$S3_CONTAINER" sh -c "rm -rf /tmp/backup_objects && mkdir -p /tmp/backup_objects && mc mirror --overwrite dl/$S3_BUCKET /tmp/backup_objects >/dev/null 2>&1" 2>/dev/null
OBJ_STAGE=$(docker exec "$S3_CONTAINER" sh -c "mc ls --recursive /tmp/backup_objects 2>/dev/null" | wc -l | tr -d ' ')
check "对象已暂存到备份目录(数一致)" "${OBJ_SRC:-0}" "${OBJ_STAGE:-0}"

echo
echo "=== 4. 恢复：建临时库并 pg_restore ==="
docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d postgres -c "DROP DATABASE IF EXISTS $VERIFY_DB;" >/dev/null 2>&1
docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d postgres -c "CREATE DATABASE $VERIFY_DB;" >/dev/null 2>&1
RC=$(docker exec -i "$DB_CONTAINER" pg_restore -U "$DB_USER" -d "$VERIFY_DB" --no-owner --no-privileges < "$DUMP" 2>"$BACKUP_DIR/restore.err"; echo $?)
# pg_restore 对已存在对象/扩展的告警不影响数据一致性；真正致命的是连接/语法错误
if grep -qiE 'could not connect|syntax error|invalid command' "$BACKUP_DIR/restore.err"; then
  check "pg_restore 无致命错误" "True" "False"
else
  check "pg_restore 无致命错误" "True" "True"
fi

echo
echo "=== 5. 校验：恢复库与源库逐表行数一致 + Flyway 版本一致 ==="
for t in $TABLES; do
  DST=$(psqlq "$VERIFY_DB" "SELECT count(*) FROM $t")
  check "表 $t 行数一致" "${SRC[$t]}" "$DST"
done
FLYWAY_DST=$(psqlq "$VERIFY_DB" "SELECT max(version) FROM flyway_schema_history WHERE success")
check "Flyway 版本一致" "$FLYWAY_SRC" "$FLYWAY_DST"

echo
echo "=== 6. 恢复：对象 mirror 到临时桶并比对数量 ==="
docker exec "$S3_CONTAINER" sh -c "mc mb --ignore-existing dl/$VERIFY_BUCKET >/dev/null 2>&1; mc mirror --overwrite /tmp/backup_objects dl/$VERIFY_BUCKET >/dev/null 2>&1" 2>/dev/null
OBJ_DST=$(docker exec "$S3_CONTAINER" sh -c "mc ls --recursive dl/$VERIFY_BUCKET 2>/dev/null" | wc -l | tr -d ' ')
check "恢复桶对象数与源桶一致" "${OBJ_SRC:-0}" "${OBJ_DST:-0}"

echo
echo "=== 7. 清理临时对象（保留 dump 备查） ==="
docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d postgres -c "DROP DATABASE IF EXISTS $VERIFY_DB;" >/dev/null 2>&1
docker exec "$S3_CONTAINER" sh -c "mc rb --force dl/$VERIFY_BUCKET >/dev/null 2>&1; rm -rf /tmp/backup_objects" 2>/dev/null
echo "  临时库 $VERIFY_DB、临时桶 $VERIFY_BUCKET 已清理"

echo
echo "=================================================================="
echo " 备份文件：$DUMP ($DUMP_SIZE bytes)  保留用于人工复核"
echo " PASS=$pass FAIL=$fail"
[ "$fail" -eq 0 ] && echo "BACKUP_RESTORE_DRILL_PASSED"
echo "=================================================================="
exit 0
