SELECT CASE contype
           WHEN 'p' THEN 'PK'
           WHEN 'f' THEN 'FK'
           WHEN 'c' THEN 'CHECK'
           WHEN 'u' THEN 'UNIQUE'
           WHEN 'x' THEN 'EXCLUDE'
           ELSE contype::text
       END AS kind,
       count(*) AS n
  FROM pg_constraint con
  JOIN pg_class c ON c.oid = con.conrelid
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public'
   AND NOT c.relispartition
 GROUP BY 1
 ORDER BY 2 DESC;

-- 索引拆分：唯一（约束自带）vs 普通/HNSW
SELECT CASE WHEN EXISTS (SELECT 1 FROM pg_constraint con
                          WHERE con.conindid = x.indexrelid AND con.contype = 'p') THEN 'PK索引'
            WHEN EXISTS (SELECT 1 FROM pg_constraint con
                          WHERE con.conindid = x.indexrelid AND con.contype = 'u') THEN 'UNIQUE索引'
            WHEN am.amname = 'hnsw' THEN 'HNSW'
            ELSE '普通索引' END AS kind,
       count(*) AS n
  FROM pg_index x
  JOIN pg_class c ON c.oid = x.indrelid
  JOIN pg_class i ON i.oid = x.indexrelid
  JOIN pg_am am ON am.oid = i.relam
  JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'public'
   AND NOT c.relispartition
 GROUP BY 1
 ORDER BY 2 DESC;
