#!/usr/bin/env bash
# 额度预扣对账脚本：把「终结流水已丢失的预扣」补齐为 RELEASE，并把账户 reserved_amount 校正回账实一致。
#
# 为什么需要它：2026-12-04 之前的版本在 STREAMING 取消路径上会同时 RELEASE 与 SETTLE
# 同一笔预扣（已由 QuotaService 的账户行锁 + 终态闸修复，D-116），以及
# ChatStreamService.failEarly 不回收预扣（已修）。修复只能阻止新的泄漏；
# 修复前已经漏掉的预扣还挂在账上：那些 RESERVE 流水永远等不到自己的
# SETTLE/RELEASE，reserved_amount 被永久占用，用户看到「额度充足但发不出消息」。
#
# 判定口径：一笔 RESERVE 是否「未终结」，只看同租户下是否存在
#   <key>:settle 或 <key>:release —— 不看 ref_type/ref_id。
# RESERVE 行的 ref_id 本来就是 NULL，用 ref 口径对账会把全部预扣都算成未配对。
#
# 安全边界：默认只处理创建时间超过 30 分钟的预扣，避免把正在进行的对话
# 预扣一起释放掉（`--max-age-minutes N` 可调）。脚本可重复执行。
#
# 用法：
#   bash database/scripts/reconcile_quota_reservations.sh                 # 只报告
#   bash database/scripts/reconcile_quota_reservations.sh --apply         # 补齐（默认 30 分钟阈值）
#   bash database/scripts/reconcile_quota_reservations.sh --apply --max-age-minutes 120
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1

APPLY=0
MAX_AGE=30
while [ $# -gt 0 ]; do
  case "$1" in
    --apply) APPLY=1; shift ;;
    --max-age-minutes) MAX_AGE="${2:-30}"; shift 2 ;;
    *) echo "未知参数：$1"; exit 2 ;;
  esac
done

set -a; . ./docker/.env; set +a
PG="docker exec -i diewei-postgres psql -U ${DB_USER} -d ${DB_NAME} -v ON_ERROR_STOP=1"

# 未终结预扣的判定条件，三处复用，改口径只改这里
UNPAIRED="t.tx_type = 'RESERVE'
   AND t.created_at < now() - interval '${MAX_AGE} minutes'
   AND NOT EXISTS (SELECT 1 FROM quota_transaction x
                    WHERE x.tenant_id = t.tenant_id
                      AND x.idempotency_key IN (t.idempotency_key || ':settle', t.idempotency_key || ':release'))"

echo "=== 1. 未终结的预扣（创建超过 ${MAX_AGE} 分钟）==="
$PG -tAc "
SELECT t.tenant_id || '|' || t.user_id || '|' || t.amount || '|' || t.idempotency_key || '|' || t.created_at
  FROM quota_transaction t
 WHERE $UNPAIRED
 ORDER BY t.created_at"

echo
echo "=== 2. 账户账实核对（reserved_amount | 未终结合计 | 差额）==="
echo "    差额为负 = 历史上多减了一份预扣（双重终结留下的痕迹）"
$PG -tAc "
SELECT a.tenant_id || '|' || a.user_id || '|' || a.reserved_amount || '|' || coalesce(u.orphan, 0) || '|' || (a.reserved_amount - coalesce(u.orphan, 0))
  FROM quota_account a
  LEFT JOIN (
        SELECT t.tenant_id, t.user_id, sum(-t.amount) AS orphan
          FROM quota_transaction t
         WHERE $UNPAIRED
         GROUP BY t.tenant_id, t.user_id
       ) u ON u.tenant_id = a.tenant_id AND u.user_id = a.user_id
 WHERE a.quota_type = 'TOKEN' AND a.deleted_at IS NULL
   AND (a.reserved_amount <> 0 OR coalesce(u.orphan, 0) <> 0)
 ORDER BY a.tenant_id, a.user_id"

if [ "$APPLY" != "1" ]; then
  echo
  echo "（只报告，未改数据。要补齐请加 --apply）"
  exit 0
fi

echo
echo "=== 3. 逐笔补齐 RELEASE 流水并同步账户 ==="
# 用 DO 块逐笔处理：账户改动与流水写入必须成对，且 balance_after 要反映改动后的真实值。
# 顺序上先改账户再写流水，这样 balance_after 能直接取 UPDATE 的 RETURNING。
$PG -tA <<SQL
DO \$\$
DECLARE
    r       RECORD;
    v_acc   BIGINT;
    v_avail BIGINT;
BEGIN
    FOR r IN
        SELECT t.id, t.tenant_id, t.user_id, t.amount, t.idempotency_key
          FROM quota_transaction t
         WHERE $UNPAIRED
         ORDER BY t.created_at
    LOOP
        SELECT id INTO v_acc
          FROM quota_account
         WHERE tenant_id = r.tenant_id AND user_id = r.user_id
           AND quota_type = 'TOKEN' AND deleted_at IS NULL
           FOR UPDATE;

        IF v_acc IS NULL THEN
            RAISE NOTICE '账户不存在，跳过 %', r.idempotency_key;
            CONTINUE;
        END IF;

        UPDATE quota_account
           SET reserved_amount = GREATEST(reserved_amount + r.amount, 0),
               version_no = version_no + 1
         WHERE id = v_acc
        RETURNING available_amount INTO v_avail;

        INSERT INTO quota_transaction
               (tenant_id, user_id, account_id, quota_type, tx_type, amount, balance_after,
                idempotency_key, ref_type, ref_id, remark)
        VALUES (r.tenant_id, r.user_id, v_acc, 'TOKEN', 'RELEASE', -r.amount, v_avail,
                r.idempotency_key || ':release', 'RECONCILE', NULL,
                '对账补齐：该预扣在修复前未被终结（见 D-116）')
        ON CONFLICT (tenant_id, idempotency_key) DO NOTHING;

        RAISE NOTICE '已补齐 %', r.idempotency_key;
    END LOOP;
END
\$\$;
SQL

echo
echo "=== 4. 复检：仍有未终结预扣的行（应为空）==="
$PG -tAc "
SELECT t.tenant_id || '|' || t.user_id || '|' || t.idempotency_key
  FROM quota_transaction t
 WHERE $UNPAIRED"

echo
echo "=== 5. 复检：available 是否仍等于 granted - used - reserved（应为 0）==="
$PG -tAc "
SELECT count(*) FROM quota_account
 WHERE available_amount <> total_granted - used_amount - reserved_amount"

echo "DONE"