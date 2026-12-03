-- =============================================================================
-- 账号注销：租户业务数据物理删除 + 三张事实表脱敏保留（D-041）
-- =============================================================================
-- 口径（用户 2026-12-03 拍板，取代此前"全部删除"的口径）：
--   1. 租户业务数据（Agent、会话、消息、记忆、知识库、媒体、提醒、订阅、API Key、
--      设备、会话令牌、额度账户、异步任务…）一律**物理删除**；
--   2. audit_log / model_usage / quota_transaction 三张事实表**脱敏保留 3 年**，
--      到期由 retention_sweep.sql 物理删除；
--   3. 脱敏后不得残留可反查到自然人的字段：
--        - 归属键：audit_log 置 NULL；model_usage / quota_transaction 置哨兵 0
--          （两者归属列均 NOT NULL，且 quota_transaction.tenant_id 参与主键，不能放开）；
--        - 自由文本：actor_name / reason / detail / ip_address / user_agent /
--          remark / operator_id 全部清空；
--        - 关联键：agent_id / conversation_id / message_id / ref_id 全部置 NULL；
--        - 写 subject_hash = salt(SHA-256(user_id)) 保留不可逆的"同一主体"关联，
--          写 anonymized_at 供保留期清理扫描。
--   4. 三张表中有两张（audit_log / quota_transaction）挂了
--      diewei_forbid_append_only_mutation()，脱敏 UPDATE 必须开会话开关；
--      本脚本用 SET LOCAL，随事务结束自动失效。
--
-- 用法：
--   psql -v ON_ERROR_STOP=1 -v tenant_id=42 -v user_id=7 \
--        -v subject_salt='<32字节随机盐>' -f anonymize_and_purge_account.sql
--
-- 前置条件：调用方已把 app_user.status 置 'PENDING_DELETION' 且 7 天冷静期已过。
-- 本脚本不判断冷静期、不处理撤销。
-- 执行顺序不可调换：先脱敏（还需用 tenant_id/user_id 定位）→ 再删业务数据 → 最后删主体行。
-- =============================================================================

\set ON_ERROR_STOP on

BEGIN;

SET LOCAL diewei.allow_append_only_mutation = 'on';

CREATE TEMP TABLE _target ON COMMIT DROP AS
SELECT :tenant_id::bigint AS tenant_id,
       :user_id::bigint   AS user_id,
       encode(sha256((:'subject_salt' || ':' || :user_id::text)::bytea), 'hex') AS subject_hash;

-- 防误删：目标账号必须存在且已进入注销流程
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM app_user
                    WHERE id = (SELECT user_id FROM _target)
                      AND status = 'PENDING_DELETION') THEN
        RAISE EXCEPTION '目标账号不存在或未处于 PENDING_DELETION 状态，拒绝执行（防误删）';
    END IF;
END $$;

-- -----------------------------------------------------------------------------
-- 第 1 段：三张事实表脱敏（必须在删除主体行之前，否则失去归属线索）
-- -----------------------------------------------------------------------------
UPDATE audit_log a
   SET tenant_id     = NULL,
       actor_id      = NULL,
       actor_name    = NULL,
       reason        = NULL,
       detail        = '{}'::jsonb,
       ip_address    = NULL,
       user_agent    = NULL,
       subject_hash  = (SELECT subject_hash FROM _target),
       anonymized_at = clock_timestamp()
 WHERE (a.tenant_id = (SELECT tenant_id FROM _target)
        OR (a.actor_type = 'USER' AND a.actor_id = (SELECT user_id FROM _target)))
   AND a.anonymized_at IS NULL;

UPDATE model_usage m
   SET tenant_id       = 0,
       user_id         = 0,
       agent_id        = NULL,
       conversation_id = NULL,
       message_id      = NULL,
       subject_hash    = (SELECT subject_hash FROM _target),
       anonymized_at   = clock_timestamp()
 WHERE m.user_id = (SELECT user_id FROM _target)
   AND m.anonymized_at IS NULL;

UPDATE quota_transaction q
   SET tenant_id       = 0,
       user_id         = 0,
       account_id      = 0,
       ref_id          = NULL,
       remark          = NULL,
       operator_id     = NULL,
       idempotency_key = 'anon:' || q.id,   -- 避开 (tenant_id, idempotency_key) 唯一冲突
       subject_hash    = (SELECT subject_hash FROM _target),
       anonymized_at   = clock_timestamp()
 WHERE q.user_id = (SELECT user_id FROM _target)
   AND q.anonymized_at IS NULL;

-- -----------------------------------------------------------------------------
-- 第 2 段：业务数据物理删除（子表 → 父表，顺序取自 pg_catalog 反向外键拓扑）
-- -----------------------------------------------------------------------------
-- 2.1 知识域
DELETE FROM knowledge_embedding  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM knowledge_chunk      WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM knowledge_document   WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM knowledge_space      WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.2 记忆域
DELETE FROM memory_retrieval_log WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM memory_confirmation  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM memory_conflict      WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM memory_deletion_task WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM memory_version       WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM memory_source        WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent_memory         WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM key_event            WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.3 会话域
DELETE FROM message_media        WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM message_part         WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM message              WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM conversation_summary WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM conversation         WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.4 媒体域
DELETE FROM media_analysis       WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM media_cleanup_task   WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM media_asset          WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM audio_transcript     WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM audio_processing_job WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM speech_generation    WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.5 渠道域（V1 恒为空，保留语句以便将来接入时不遗漏）
DELETE FROM channel_message_mapping WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM channel_session         WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM channel_binding         WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.6 Agent 域
DELETE FROM agent_growth_profile WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent_model_config   WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent_persona_version WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent_persona        WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent_setting        WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM agent                WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.7 商业化域
DELETE FROM reminder_execution_log WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM reminder               WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM entitlement            WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM subscription           WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM quota_account          WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.8 异步任务（job_execution_log 是 async_job 的子表）
DELETE FROM job_execution_log WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM async_job         WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.9 账号本体（user_role 之外的外键都是 NO ACTION，故必须先删引用方）
DELETE FROM user_api_key  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM user_device   WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM user_session  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM user_setting  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM user_profile  WHERE tenant_id = (SELECT tenant_id FROM _target);
DELETE FROM user_role     WHERE tenant_id = (SELECT tenant_id FROM _target);

-- 2.10 删除申请本身：scope 明细与 reason 属个人数据，但保留一行脱敏回执
UPDATE data_deletion_request
   SET tenant_id      = NULL,
       user_id        = NULL,
       subject_hash   = (SELECT subject_hash FROM _target),
       reason         = NULL,
       step_status    = '{}'::jsonb,
       error_message  = NULL,
       status         = 'SUCCEEDED',
       finished_at    = clock_timestamp()
 WHERE tenant_id = (SELECT tenant_id FROM _target)
   AND user_id   = (SELECT user_id FROM _target);

-- 2.11 主体行最后删
DELETE FROM app_user WHERE id     = (SELECT user_id FROM _target);
DELETE FROM tenant   WHERE id     = (SELECT tenant_id FROM _target);

-- -----------------------------------------------------------------------------
-- 第 3 段：零残留自检（任何一条不为 0 就抛异常回滚）
-- -----------------------------------------------------------------------------
-- 为什么动态遍历而不是硬编码表名清单：硬编码清单在新增表时会静默漏检——
-- 脚本照常"成功"，但新表的数据还留在库里。这里从 pg_attribute 反查所有带
-- tenant_id 的表，减去 4 张特殊处理的（3 张脱敏 + 1 张改回执），逐张断言为 0。
-- 这样任何新增的租户级表都会被自动纳入检查，不需要记得改脚本。
DO $$
DECLARE
    t_id      bigint := (SELECT tenant_id FROM _target);
    u_id      bigint := (SELECT user_id   FROM _target);
    n         bigint;
    r         record;
    checked   int := 0;
    -- 这 4 张不按"删空"校验，各有专门的正面断言（见下方）
    special   text[] := ARRAY['audit_log', 'model_usage', 'quota_transaction',
                              'data_deletion_request'];
BEGIN
    FOR r IN
        SELECT c.relname
          FROM pg_class c
          JOIN pg_namespace ns ON ns.oid = c.relnamespace
          JOIN pg_attribute a ON a.attrelid = c.oid
         WHERE ns.nspname = 'public'
           AND c.relkind IN ('r', 'p')
           AND NOT c.relispartition
           AND a.attname = 'tenant_id'
           AND a.attnum > 0
           AND NOT a.attisdropped
           AND c.relname <> ALL (special)
         ORDER BY c.relname
    LOOP
        EXECUTE format('SELECT count(*) FROM %I WHERE tenant_id = $1', r.relname)
           INTO n USING t_id;
        checked := checked + 1;
        IF n <> 0 THEN
            RAISE EXCEPTION '残留未清理：% 仍有 % 行', r.relname, n;
        END IF;
    END LOOP;

    RAISE NOTICE '零残留：已检查 % 张租户级表', checked;

    IF EXISTS (SELECT 1 FROM app_user WHERE id = u_id) THEN
        RAISE EXCEPTION 'app_user 主体行未删除';
    END IF;
    IF EXISTS (SELECT 1 FROM tenant WHERE id = t_id) THEN
        RAISE EXCEPTION 'tenant 主体行未删除';
    END IF;

    -- 脱敏侧的正面校验：三张表必须已无该主体的明文归属
    IF EXISTS (SELECT 1 FROM audit_log       WHERE tenant_id = t_id) THEN
        RAISE EXCEPTION 'audit_log 仍有明文 tenant_id';
    END IF;
    IF EXISTS (SELECT 1 FROM model_usage     WHERE tenant_id = t_id AND anonymized_at IS NULL) THEN
        RAISE EXCEPTION 'model_usage 仍有未脱敏行';
    END IF;
    IF EXISTS (SELECT 1 FROM quota_transaction WHERE tenant_id = t_id AND anonymized_at IS NULL) THEN
        RAISE EXCEPTION 'quota_transaction 仍有未脱敏行';
    END IF;

    -- 注销回执必须留痕且已脱敏
    IF NOT EXISTS (SELECT 1 FROM data_deletion_request
                    WHERE subject_hash = (SELECT subject_hash FROM _target)
                      AND tenant_id IS NULL AND user_id IS NULL) THEN
        RAISE EXCEPTION 'data_deletion_request 回执缺失或未脱敏';
    END IF;

    -- 平台表不得被误伤
    IF NOT EXISTS (SELECT 1 FROM role WHERE code = 'SUPER_ADMIN') THEN
        RAISE EXCEPTION '平台表 role 被误删';
    END IF;
END $$;

COMMIT;
