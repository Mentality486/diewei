-- 列出所有带 tenant_id 的表，用于核对注销脚本的清理清单是否完整
SELECT c.relname
  FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN pg_attribute a ON a.attrelid = c.oid
 WHERE n.nspname = 'public'
   AND c.relkind IN ('r','p')
   AND NOT c.relispartition
   AND a.attname = 'tenant_id'
   AND a.attnum > 0
   AND NOT a.attisdropped
 ORDER BY c.relname;
