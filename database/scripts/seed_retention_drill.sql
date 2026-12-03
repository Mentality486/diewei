-- =============================================================================
-- 保留期清理演练数据（D-041 第二阶段）
-- =============================================================================
-- 三张事实表各造三行，覆盖三种情形：
--   OLD  = 4 年前脱敏 → 必须被 retention_sweep.sql 删除
--   REC  = 1 年前脱敏 → 必须保留（未满 3 年）
--   LIVE = 未脱敏的活跃行 → 无论多老都必须保留
--
-- 用法：psql -v ON_ERROR_STOP=1 -f seed_retention_drill.sql
-- 注意：audit_log / quota_transaction 是追加型表，写入需开会话开关。
-- =============================================================================

\set ON_ERROR_STOP on

SET diewei.allow_append_only_mutation = 'on';

TRUNCATE audit_log, model_usage, quota_transaction RESTART IDENTITY;

-- ------------------------------------------------------------------ audit_log
-- 分区键是 created_at，所以 4 年前的行要落进 4 年前的月份分区。
-- V5 只预建了 2026-12 起的 14 个月 + default，因此 4 年前的行会落到 default 分区。
INSERT INTO audit_log (tenant_id, actor_type, actor_id, actor_name, action, result, detail,
                       ip_address, user_agent, subject_hash, anonymized_at, created_at)
VALUES (NULL, 'USER', NULL, NULL, 'OLD_ACTION', 'SUCCESS', '{}'::jsonb,
        NULL, NULL, encode(sha256('old'::bytea), 'hex'),
        now() - interval '4 year', now() - interval '4 year'),
       (NULL, 'USER', NULL, NULL, 'RECENT_ACTION', 'SUCCESS', '{}'::jsonb,
        NULL, NULL, encode(sha256('rec'::bytea), 'hex'),
        now() - interval '1 year', now() - interval '1 year'),
       (1, 'USER', 1, '活跃用户', 'LIVE_ACTION', 'SUCCESS', '{}'::jsonb,
        '203.0.113.1', 'Mozilla/5.0', NULL,
        NULL, now() - interval '4 year');

-- ---------------------------------------------------------------- model_usage
INSERT INTO model_usage (tenant_id, user_id, agent_id, conversation_id, message_id, model_id,
                         purpose, credential_mode, prompt_tokens, completion_tokens,
                         total_tokens, usage_estimated, status, amount,
                         subject_hash, anonymized_at, created_at)
VALUES (0, 0, NULL, NULL, NULL, 1, 'CHAT', 'PLATFORM', 100, 20, 120, FALSE, 'SUCCESS', 0.001,
        encode(sha256('old'::bytea), 'hex'), now() - interval '4 year', now() - interval '4 year'),
       (0, 0, NULL, NULL, NULL, 1, 'CHAT', 'PLATFORM', 100, 20, 120, FALSE, 'SUCCESS', 0.001,
        encode(sha256('rec'::bytea), 'hex'), now() - interval '1 year', now() - interval '1 year'),
       (1, 1, NULL, NULL, NULL, 1, 'CHAT', 'PLATFORM', 100, 20, 120, FALSE, 'SUCCESS', 0.001,
        NULL, NULL, now() - interval '4 year');

-- ------------------------------------------------------------ quota_transaction
INSERT INTO quota_transaction (tenant_id, user_id, account_id, quota_type, tx_type,
                               amount, balance_after, idempotency_key,
                               subject_hash, anonymized_at, created_at)
VALUES (0, 0, 0, 'TOKEN', 'GRANT', 100, 100, 'anon:1',
        encode(sha256('old'::bytea), 'hex'), now() - interval '4 year', now() - interval '4 year'),
       (0, 0, 0, 'TOKEN', 'GRANT', 100, 100, 'anon:2',
        encode(sha256('rec'::bytea), 'hex'), now() - interval '1 year', now() - interval '1 year'),
       (1, 1, 1, 'TOKEN', 'GRANT', 100, 100, 'live:9',
        NULL, NULL, now() - interval '4 year');

-- 核对：每表 3 行
SELECT 'audit_log' AS t, count(*) FROM audit_log
UNION ALL SELECT 'model_usage', count(*) FROM model_usage
UNION ALL SELECT 'quota_transaction', count(*) FROM quota_transaction;
