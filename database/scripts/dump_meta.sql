-- =============================================================================
-- 元数据导出：从 pg_catalog 导出表/列/约束/索引，供文档生成与一致性核对
-- =============================================================================
-- 用法：psql -U diewei -d diewei_ddl_test -q -f dump_meta.sql
-- 输出格式：T~ / C~ / K~ / I~ 前缀的 ~ 分隔行，由生成器脚本解析。
--
-- 口径（重要）：一律排除分区子表（relispartition = false），
-- 因为子表结构完全继承父表，计入会让列数虚高近一倍。
-- =============================================================================

-- T~表名~类型~注释
SELECT 'T~' || c.relname || '~' ||
       CASE WHEN c.relkind = 'p' THEN 'partitioned' ELSE 'table' END || '~' ||
       coalesce(obj_description(c.oid, 'pg_class'), '')
  FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public'
   AND c.relkind IN ('r', 'p')
   AND NOT c.relispartition
 ORDER BY c.relname;

-- C~表名~列名~类型~可空~默认值~注释
SELECT 'C~' || c.relname || '~' || a.attname || '~' ||
       format_type(a.atttypid, a.atttypmod) || '~' ||
       CASE WHEN a.attnotnull THEN 'NO' ELSE 'YES' END || '~' ||
       coalesce(pg_get_expr(d.adbin, d.adrelid), '') || '~' ||
       coalesce(col_description(c.oid, a.attnum), '')
  FROM pg_class c
  JOIN pg_namespace n ON n.oid = c.relnamespace
  JOIN pg_attribute a ON a.attrelid = c.oid
  LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum
 WHERE n.nspname = 'public'
   AND c.relkind IN ('r', 'p')
   AND NOT c.relispartition
   AND a.attnum > 0
   AND NOT a.attisdropped
 ORDER BY c.relname, a.attnum;

-- K~表名~约束名~类型~定义
SELECT 'K~' || c.relname || '~' || con.conname || '~' ||
       CASE con.contype
           WHEN 'p' THEN 'PRIMARY KEY'
           WHEN 'u' THEN 'UNIQUE'
           WHEN 'f' THEN 'FOREIGN KEY'
           WHEN 'c' THEN 'CHECK'
           WHEN 'x' THEN 'EXCLUDE'
           ELSE con.contype::text
       END || '~' ||
       pg_get_constraintdef(con.oid)
  FROM pg_constraint con
  JOIN pg_class c ON c.oid = con.conrelid
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public'
   AND NOT c.relispartition
 ORDER BY c.relname, con.conname;

-- I~表名~索引名~定义（只列非约束索引，即不属于 PK/UNIQUE 的普通索引与 HNSW）
SELECT 'I~' || c.relname || '~' || i.relname || '~' || pg_get_indexdef(x.indexrelid)
  FROM pg_index x
  JOIN pg_class c ON c.oid = x.indrelid
  JOIN pg_class i ON i.oid = x.indexrelid
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public'
   AND NOT c.relispartition
   AND NOT EXISTS (
       SELECT 1 FROM pg_constraint con
        WHERE con.conindid = x.indexrelid AND con.contype IN ('p', 'u'))
 ORDER BY c.relname, i.relname;
