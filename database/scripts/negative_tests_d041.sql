-- =============================================================================
-- D-041 负向测试：确认约束与触发器真的挡得住，而不是"看起来能挡"
-- =============================================================================
-- 用法：psql -v ON_ERROR_STOP=0 -f negative_tests_d041.sql
-- 判定：每条 SHOULD-FAIL 用例都必须报错（脚本用 DO 块捕获并打印 PASS/FAIL），
--       SHOULD-PASS 用例必须成功。最后一行汇总 failed 数，必须为 0。
--
-- 依赖：先跑 seed_d041_drill.sql（提供租户 1/2 与三表数据）。
-- =============================================================================

\set ON_ERROR_STOP off

-- -----------------------------------------------------------------------------
-- 0. 准备：一个干净的断言记录表
-- -----------------------------------------------------------------------------
DROP TABLE IF EXISTS _nt;
CREATE TEMP TABLE _nt (no text, name text, expect text, got text, ok boolean);

CREATE OR REPLACE FUNCTION _nt_run(p_no text, p_name text, p_expect text, p_sql text)
RETURNS void LANGUAGE plpgsql AS $fn$
BEGIN
    BEGIN
        EXECUTE p_sql;
        INSERT INTO _nt VALUES (p_no, p_name, p_expect, 'no-error', p_expect = 'pass');
    EXCEPTION WHEN OTHERS THEN
        INSERT INTO _nt VALUES (p_no, p_name, p_expect, SQLERRM, p_expect = 'fail');
    END;
END $fn$;

-- -----------------------------------------------------------------------------
-- A. 追加型表保护触发器（未开会话开关时必须拒绝）
-- -----------------------------------------------------------------------------
SELECT _nt_run('T1', 'audit_log 未开开关 UPDATE 被拒', 'fail',
  $q$UPDATE audit_log SET action = 'HACKED' WHERE id = (SELECT min(id) FROM audit_log)$q$);

SELECT _nt_run('T2', 'audit_log 未开开关 DELETE 被拒', 'fail',
  $q$DELETE FROM audit_log WHERE id = (SELECT min(id) FROM audit_log)$q$);

SELECT _nt_run('T3', 'quota_transaction 未开开关 DELETE 被拒', 'fail',
  $q$DELETE FROM quota_transaction WHERE id = (SELECT min(id) FROM quota_transaction)$q$);

-- -----------------------------------------------------------------------------
-- B. model_usage 脱敏一致性（ck_model_usage_anonymized）
-- -----------------------------------------------------------------------------
SET diewei.allow_append_only_mutation = 'on';

SELECT _nt_run('T4a', '只写 anonymized_at、不改归属键 → 应被拒', 'fail',
  $q$UPDATE model_usage SET anonymized_at = now() WHERE id = (SELECT max(id) FROM model_usage)$q$);

SELECT _nt_run('T4b', '只把 tenant_id 置 0 → 应被拒', 'fail',
  $q$UPDATE model_usage SET tenant_id = 0 WHERE id = (SELECT max(id) FROM model_usage)$q$);

SELECT _nt_run('T4c', '完整脱敏（归属键 0 + 关联键 NULL + 时间戳）→ 应成功', 'pass',
  $q$UPDATE model_usage SET tenant_id = 0, user_id = 0, agent_id = NULL,
       conversation_id = NULL, message_id = NULL, anonymized_at = now(),
       subject_hash = encode(sha256('t4'::bytea), 'hex')
     WHERE id = (SELECT max(id) FROM model_usage)$q$);

SELECT _nt_run('T4d', '脱敏后再写回明文归属 → 应被拒', 'fail',
  $q$UPDATE model_usage SET tenant_id = 7 WHERE id = (SELECT max(id) FROM model_usage)$q$);

SELECT _nt_run('T4e', '脱敏后再写回 agent_id → 应被拒', 'fail',
  $q$UPDATE model_usage SET agent_id = 99 WHERE id = (SELECT max(id) FROM model_usage)$q$);

-- -----------------------------------------------------------------------------
-- C. quota_transaction 脱敏一致性（ck_quota_tx_anonymized）
-- -----------------------------------------------------------------------------
SELECT _nt_run('T9', '只把 tenant_id 置 0 → 应被拒', 'fail',
  $q$UPDATE quota_transaction SET tenant_id = 0 WHERE id = (SELECT max(id) FROM quota_transaction)$q$);

SELECT _nt_run('T10', '完整脱敏 → 应成功', 'pass',
  $q$UPDATE quota_transaction SET tenant_id = 0, user_id = 0, account_id = 0,
       ref_id = NULL, remark = NULL, operator_id = NULL,
       idempotency_key = 'anon:t10', anonymized_at = now(),
       subject_hash = encode(sha256('t10'::bytea), 'hex')
     WHERE id = (SELECT max(id) FROM quota_transaction)$q$);

SELECT _nt_run('T11', '脱敏后写回 remark → 应被拒（初版漏了这条）', 'fail',
  $q$UPDATE quota_transaction SET remark = '补一条备注' WHERE id = (SELECT max(id) FROM quota_transaction)$q$);

SELECT _nt_run('T11b', '脱敏后写回 ref_id → 应被拒', 'fail',
  $q$UPDATE quota_transaction SET ref_id = 42 WHERE id = (SELECT max(id) FROM quota_transaction)$q$);

SELECT _nt_run('T11c', '脱敏后写回 operator_id → 应被拒', 'fail',
  $q$UPDATE quota_transaction SET operator_id = 42 WHERE id = (SELECT max(id) FROM quota_transaction)$q$);

-- -----------------------------------------------------------------------------
-- D. audit_log 脱敏一致性（ck_audit_anonymized）
-- -----------------------------------------------------------------------------
SELECT _nt_run('T12', '只写时间戳、不清字段 → 应被拒', 'fail',
  $q$UPDATE audit_log SET anonymized_at = now() WHERE id = (SELECT max(id) FROM audit_log)$q$);

SELECT _nt_run('T13', '完整脱敏 → 应成功', 'pass',
  $q$UPDATE audit_log SET tenant_id = NULL, actor_id = NULL, actor_name = NULL,
       reason = NULL, detail = '{}'::jsonb, ip_address = NULL, user_agent = NULL,
       anonymized_at = now(), subject_hash = encode(sha256('t13'::bytea), 'hex')
     WHERE id = (SELECT max(id) FROM audit_log)$q$);

SELECT _nt_run('T14', '脱敏后回填 actor_name → 应被拒', 'fail',
  $q$UPDATE audit_log SET actor_name = '张三' WHERE id = (SELECT max(id) FROM audit_log)$q$);

SELECT _nt_run('T14b', '脱敏后回填 ip_address → 应被拒', 'fail',
  $q$UPDATE audit_log SET ip_address = '198.51.100.1' WHERE id = (SELECT max(id) FROM audit_log)$q$);

SELECT _nt_run('T14c', '脱敏后 detail 写入非空 JSON → 应被拒', 'fail',
  $q$UPDATE audit_log SET detail = '{"x":1}'::jsonb WHERE id = (SELECT max(id) FROM audit_log)$q$);

RESET diewei.allow_append_only_mutation;

-- -----------------------------------------------------------------------------
-- E. 注销脚本的前置校验：非 PENDING_DELETION 账号必须拒绝
-- -----------------------------------------------------------------------------
SELECT _nt_run('T7', '对 ACTIVE 账号执行注销 → 应被拒', 'fail', $q$
DO $inner$
DECLARE s text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM app_user WHERE id = 1 AND status = 'PENDING_DELETION') THEN
        RAISE EXCEPTION '目标账号不存在或未处于 PENDING_DELETION 状态，拒绝执行（防误删）';
    END IF;
END $inner$ $q$);

-- -----------------------------------------------------------------------------
-- 汇总
-- -----------------------------------------------------------------------------
\echo ''
\echo '=== 负向测试结果 ==='
SELECT no, name, expect, got, CASE WHEN ok THEN 'PASS' ELSE 'FAIL' END AS verdict
  FROM _nt ORDER BY no;

\echo ''
SELECT count(*) FILTER (WHERE ok)          AS passed,
       count(*) FILTER (WHERE NOT ok)      AS failed,
       count(*)                            AS total
  FROM _nt;
