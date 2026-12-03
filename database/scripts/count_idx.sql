-- 索引精确拆分：唯一索引（含部分唯一）/ 普通 / HNSW，口径 = 排除分区子表、排除 PK 与 UNIQUE 约束自带索引
WITH idx AS (
    SELECT i.relname AS idx_name, am.amname, x.indisunique,
           EXISTS (SELECT 1 FROM pg_constraint con
                    WHERE con.conindid = x.indexrelid AND con.contype IN ('p','u')) AS is_constraint
      FROM pg_index x
      JOIN pg_class c ON c.oid = x.indrelid
      JOIN pg_class i ON i.oid = x.indexrelid
      JOIN pg_am am ON am.oid = i.relam
      JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'public' AND NOT c.relispartition
)
SELECT 'A. 全部索引对象' AS scope, count(*) AS n FROM idx
UNION ALL
SELECT 'B. 排除 PK/UNIQUE 约束自带', count(*) FROM idx WHERE NOT is_constraint
UNION ALL
SELECT 'C. 其中 UNIQUE（非约束形式）', count(*) FROM idx WHERE NOT is_constraint AND indisunique
UNION ALL
SELECT 'D. 其中 HNSW', count(*) FROM idx WHERE NOT is_constraint AND amname = 'hnsw'
UNION ALL
SELECT 'E. 其中普通（非唯一非 HNSW）', count(*) FROM idx WHERE NOT is_constraint AND NOT indisunique AND amname <> 'hnsw';
