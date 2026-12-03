-- =============================================================================
-- 注销脱敏演练数据（D-041）
-- =============================================================================
-- 造两个租户：
--   租户 1 = 无辜租户，注销时**一个字节都不许动**
--   租户 2 = 待注销租户，app_user.status = 'PENDING_DELETION'
-- 三张事实表在租户 2 下各造 2 行，用来验证脱敏后仍保留事实、且归属键被清空。
--
-- 用法：psql -v ON_ERROR_STOP=1 -f seed_d041_drill.sql
-- 注意：会 TRUNCATE 相关表，只能对验证库执行。
-- 列名与枚举值均对照 DATA_DICTIONARY.md 与库内 CHECK 约束核对过。
-- =============================================================================

\set ON_ERROR_STOP on

TRUNCATE agent, agent_persona, agent_setting, conversation, message, message_part,
         agent_memory, memory_source, media_asset, quota_account, quota_transaction,
         model_usage, audit_log, data_deletion_request, tenant, app_user
  RESTART IDENTITY CASCADE;

-- ---------------------------------------------------------------- 租户 1（无辜）
INSERT INTO tenant (id, code, name, type, status, plan_code)
VALUES (1, 't-innocent', '无辜租户', 'PERSONAL', 'ACTIVE', 'FREE');

INSERT INTO app_user (id, tenant_id, user_type, email, email_normalized, password_hash,
                      display_name, status, registered_channel)
VALUES (1, 1, 'END_USER', 'innocent@example.com', 'innocent@example.com', 'x',
        '无辜用户', 'ACTIVE', 'EMAIL');

INSERT INTO quota_account (id, tenant_id, user_id, quota_type, total_granted, used_amount,
                           reserved_amount, available_amount, storage_used_bytes,
                           storage_quota_bytes, status, version_no)
VALUES (1, 1, 1, 'TOKEN', 100, 10, 0, 90, 0, 1073741824, 'ACTIVE', 0);

INSERT INTO model_usage (tenant_id, user_id, model_id, purpose, credential_mode,
                         prompt_tokens, completion_tokens, total_tokens, usage_estimated,
                         status, amount)
VALUES (1, 1, 1, 'CHAT', 'PLATFORM', 400, 100, 500, FALSE, 'SUCCESS', 0.001);

INSERT INTO quota_transaction (tenant_id, user_id, account_id, quota_type, tx_type,
                               amount, balance_after, idempotency_key)
VALUES (1, 1, 1, 'TOKEN', 'GRANT', 100, 100, 'live:1');

INSERT INTO audit_log (tenant_id, actor_type, actor_id, actor_name, action, result, detail, ip_address)
VALUES (1, 'USER', 1, '无辜用户', 'USER_LOGIN', 'SUCCESS', '{"m":"hi"}'::jsonb, '203.0.113.9');

-- ---------------------------------------------------------------- 租户 2（待注销）
INSERT INTO tenant (id, code, name, type, status, plan_code)
VALUES (2, 't-leaving', '待注销租户', 'PERSONAL', 'ACTIVE', 'FREE');

INSERT INTO app_user (id, tenant_id, user_type, email, email_normalized, password_hash,
                      display_name, status, registered_channel)
VALUES (2, 2, 'END_USER', 'leaving@example.com', 'leaving@example.com', 'x',
        '待注销用户', 'PENDING_DELETION', 'EMAIL');

INSERT INTO agent (id, tenant_id, user_id, name, status, is_default)
VALUES (1, 2, 2, '小助手', 'ACTIVE', TRUE);

INSERT INTO agent_persona (tenant_id, agent_id, version_no, identity_text, is_user_edited)
VALUES (2, 1, 1, '你是一个温柔的助手', FALSE);

INSERT INTO agent_setting (tenant_id, agent_id) VALUES (2, 1);

INSERT INTO conversation (id, tenant_id, user_id, agent_id, title, status)
VALUES (1, 2, 2, 1, '一段对话', 'ACTIVE');

INSERT INTO message (id, tenant_id, conversation_id, agent_id, seq, role, status, content, content_format)
VALUES (1, 2, 1, 1, 1, 'USER', 'COMPLETED', '你好', 'TEXT');

INSERT INTO message_part (tenant_id, message_id, part_index, part_type, text_content)
VALUES (2, 1, 0, 'TEXT', '你好');

INSERT INTO agent_memory (id, tenant_id, agent_id, memory_type, memory_content, confidence,
                          layer_type, fact_status, confirmation_status, source_type,
                          is_locked, is_sensitive, reinforce_count, version_no)
VALUES (1, 2, 1, 'PREFERENCE', '用户喜欢安静', 0.9,
        'LONG_TERM', 'ACTIVE', 'AUTO_SAVED', 'MESSAGE',
        FALSE, FALSE, 1, 1);

INSERT INTO memory_source (tenant_id, memory_id, source_message_id, source_excerpt, source_role)
VALUES (2, 1, 1, '你好', 'USER');

INSERT INTO media_asset (tenant_id, user_id, media_type, bucket, object_key, file_size,
                         source, status, ref_count)
VALUES (2, 2, 'IMAGE', 'diewei', 'media/2/a.jpg', 1024, 'UPLOAD', 'READY', 1);

INSERT INTO quota_account (id, tenant_id, user_id, quota_type, total_granted, used_amount,
                           reserved_amount, available_amount, storage_used_bytes,
                           storage_quota_bytes, status, version_no)
VALUES (2, 2, 2, 'TOKEN', 200, 30, 0, 170, 0, 1073741824, 'ACTIVE', 0);

INSERT INTO quota_transaction (tenant_id, user_id, account_id, quota_type, tx_type,
                               amount, balance_after, idempotency_key, remark)
VALUES (2, 2, 2, 'TOKEN', 'GRANT',   200, 200, 'live:2', '注册赠送'),
       (2, 2, 2, 'TOKEN', 'CONSUME',  30, 170, 'live:3', '对话消耗');

INSERT INTO model_usage (tenant_id, user_id, agent_id, conversation_id, message_id, model_id,
                         purpose, credential_mode, prompt_tokens, completion_tokens,
                         total_tokens, usage_estimated, status, amount)
VALUES (2, 2, 1, 1, 1, 1, 'CHAT', 'PLATFORM', 240, 60, 300, FALSE, 'SUCCESS', 0.0006);

INSERT INTO audit_log (tenant_id, actor_type, actor_id, actor_name, action, result, detail,
                       ip_address, user_agent)
VALUES (2, 'USER', 2, '待注销用户', 'USER_LOGIN', 'SUCCESS', '{"m":"hi"}'::jsonb,
        '198.51.100.7', 'Mozilla/5.0'),
       (2, 'USER', 2, '待注销用户', 'MEMORY_CONFIRM', 'SUCCESS', '{}'::jsonb,
        '198.51.100.7', 'Mozilla/5.0');

INSERT INTO data_deletion_request (tenant_id, user_id, scope_type, reason, status,
                                   requested_at, execute_at, step_status)
VALUES (2, 2, 'FULL_ACCOUNT', '用户主动申请注销', 'SCHEDULED',
        now() - interval '2 day', now() - interval '1 day', '{}'::jsonb);
