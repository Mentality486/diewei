-- 约束口径三档对照：搞清 306 / 601 的差别到底在哪
WITH base AS (
    SELECT con.*, c.relname, c.relispartition
      FROM pg_constraint con
      JOIN pg_class c ON c.oid = con.conrelid
      JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
)
SELECT 'A. 全部约束对象（含分区子表继承）' AS scope, count(*) AS n FROM base
UNION ALL
SELECT 'B. 排除分区子表', count(*) FROM base WHERE NOT relispartition
UNION ALL
SELECT 'C. 排除分区子表 + 合并同逻辑 FK', count(*) FROM (
    SELECT DISTINCT relname,
           CASE contype WHEN 'f' THEN
                -- 同一子表上指向同一父表逻辑表的多份 FK 视为一条
                left(conname, length(conname) - length(regexp_replace(conname, '\d+$', '')))
           ELSE conname END AS logical_name
      FROM base WHERE NOT relispartition
) x;
