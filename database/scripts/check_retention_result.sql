-- 保留期清理后核对：只该删 OLD，REC 与 LIVE 必须都还在
\echo '=== audit_log ==='
SELECT id, tenant_id, action, anonymized_at IS NOT NULL AS anon,
       (now() - created_at) > interval '2 year' AS is_old
  FROM audit_log ORDER BY id;

\echo '=== model_usage ==='
SELECT id, tenant_id, total_tokens, anonymized_at IS NOT NULL AS anon,
       (now() - created_at) > interval '2 year' AS is_old
  FROM model_usage ORDER BY id;

\echo '=== quota_transaction ==='
SELECT id, tenant_id, idempotency_key, anonymized_at IS NOT NULL AS anon,
       (now() - created_at) > interval '2 year' AS is_old
  FROM quota_transaction ORDER BY id;

\echo '=== 断言：每表必须恰好 2 行（REC + LIVE），且没有任何 4 年前的脱敏行 ==='
SELECT CASE WHEN count(*) = 2 THEN 'PASS' ELSE 'FAIL' END AS audit_log_2rows
  FROM audit_log;
SELECT CASE WHEN count(*) = 2 THEN 'PASS' ELSE 'FAIL' END AS model_usage_2rows
  FROM model_usage;
SELECT CASE WHEN count(*) = 2 THEN 'PASS' ELSE 'FAIL' END AS quota_tx_2rows
  FROM quota_transaction;
SELECT CASE WHEN count(*) = 0 THEN 'PASS' ELSE 'FAIL' END AS no_old_anonymized
  FROM (
    SELECT 1 FROM audit_log
     WHERE anonymized_at IS NOT NULL AND anonymized_at < now() - interval '3 year'
    UNION ALL
    SELECT 1 FROM model_usage
     WHERE anonymized_at IS NOT NULL AND anonymized_at < now() - interval '3 year'
    UNION ALL
    SELECT 1 FROM quota_transaction
     WHERE anonymized_at IS NOT NULL AND anonymized_at < now() - interval '3 year'
  ) x;
