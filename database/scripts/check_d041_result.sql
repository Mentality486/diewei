-- 注销后核对（D-041）
\echo '=== 1. 主体与租户：租户 2 应全消失，租户 1 应完好 ==='
SELECT 'tenant' AS t, id, code, status FROM tenant ORDER BY id;
SELECT 'app_user' AS t, id, tenant_id, email, status FROM app_user ORDER BY id;

\echo '=== 2. 业务数据：租户 2 必须为 0，租户 1 无残留 ==='
SELECT 'agent' t, tenant_id, count(*) FROM agent GROUP BY 1,2
UNION ALL SELECT 'conversation', tenant_id, count(*) FROM conversation GROUP BY 1,2
UNION ALL SELECT 'message', tenant_id, count(*) FROM message GROUP BY 1,2
UNION ALL SELECT 'message_part', tenant_id, count(*) FROM message_part GROUP BY 1,2
UNION ALL SELECT 'agent_memory', tenant_id, count(*) FROM agent_memory GROUP BY 1,2
UNION ALL SELECT 'memory_source', tenant_id, count(*) FROM memory_source GROUP BY 1,2
UNION ALL SELECT 'media_asset', tenant_id, count(*) FROM media_asset GROUP BY 1,2
UNION ALL SELECT 'quota_account', tenant_id, count(*) FROM quota_account GROUP BY 1,2
UNION ALL SELECT 'agent_persona', tenant_id, count(*) FROM agent_persona GROUP BY 1,2
UNION ALL SELECT 'agent_setting', tenant_id, count(*) FROM agent_setting GROUP BY 1,2
ORDER BY 1,2;

\echo '=== 3. 三张事实表：脱敏保留（应仍可见，但无明文归属） ==='
SELECT 'audit_log' t, id, tenant_id, actor_id, actor_name, reason, detail, ip_address,
       user_agent, subject_hash IS NOT NULL AS has_hash, anonymized_at IS NOT NULL AS anon
  FROM audit_log ORDER BY id;
SELECT 'model_usage' t, id, tenant_id, user_id, agent_id, conversation_id, message_id,
       total_tokens, amount, subject_hash IS NOT NULL AS has_hash, anonymized_at IS NOT NULL AS anon
  FROM model_usage ORDER BY id;
SELECT 'quota_transaction' t, id, tenant_id, user_id, account_id, tx_type, amount,
       idempotency_key, remark, ref_id, operator_id,
       subject_hash IS NOT NULL AS has_hash, anonymized_at IS NOT NULL AS anon
  FROM quota_transaction ORDER BY id;

\echo '=== 4. 注销回执：应留 1 行且已脱敏 ==='
SELECT id, tenant_id, user_id, subject_hash IS NOT NULL AS has_hash, scope_type, reason,
       status, step_status
  FROM data_deletion_request ORDER BY id;

\echo '=== 5. 零残留自检见 check_zero_residue.sql（动态遍历，带异常中断） ==='
