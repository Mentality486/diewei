-- 确认 message_part 的 16 个 FK 是否为 PG 内部的「被引用表分区展开」副本
SELECT con.conname,
       con.conparentid,
       con.conparentid <> 0 AS is_internal_clone,
       con.conislocal,
       con.coninhcount,
       con.confrelid::regclass::text AS ref
  FROM pg_constraint con
 WHERE con.conrelid = 'message_part'::regclass
   AND con.contype = 'f'
 ORDER BY con.conname
 LIMIT 20;

-- 对照：统计全库"被引用表是分区表"导致的 FK 展开副本总量
SELECT count(*) FILTER (WHERE conparentid <> 0) AS internal_clones,
       count(*) FILTER (WHERE conparentid = 0)  AS user_declared
  FROM pg_constraint
 WHERE contype = 'f';
