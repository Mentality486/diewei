-- 诊断：message_part 上为何有 17 个外键
SELECT con.conname,
       con.conrelid::regclass::text AS on_table,
       con.confrelid::regclass::text AS ref_table,
       con.contype,
       c.relispartition
  FROM pg_constraint con
  JOIN pg_class c ON c.oid = con.conrelid
 WHERE con.conname LIKE 'message_part%fkey%'
 ORDER BY con.conname;

-- message_part 到底是不是分区表/有无分区子表
SELECT c.relname, c.relkind, c.relispartition, c.relpartbound IS NOT NULL AS has_bound
  FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public' AND c.relname LIKE 'message_part%'
 ORDER BY c.relname;
