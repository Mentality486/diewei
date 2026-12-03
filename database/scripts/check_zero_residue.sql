-- =============================================================================
-- 零残留自检（动态遍历所有带 tenant_id 的表）
-- =============================================================================
-- 用法：psql -v tenant_id=2 -f check_zero_residue.sql
-- 输出：每张残留非零的表一行 WARNING；最后汇总。残留合计为 0 才算通过。
--
-- 注意：psql 的 :var 不会在 DO $$ ... $$ 内部被替换（那是客户端替换，不穿透
-- 引号内的字符串）。所以先用 set_config 把参数塞进会话 GUC，DO 块再读出来。
-- =============================================================================

\set ON_ERROR_STOP on

SELECT set_config('diewei.check_tenant_id', :'tenant_id', false);

DO $$
DECLARE
    r        record;
    n        bigint;
    total    bigint := 0;
    tid      bigint := current_setting('diewei.check_tenant_id')::bigint;
    checked  int := 0;
BEGIN
    RAISE NOTICE '=== 扫描 tenant_id = % 的残留 ===', tid;
    FOR r IN
        SELECT c.relname
          FROM pg_class c
          JOIN pg_namespace n2 ON n2.oid = c.relnamespace
          JOIN pg_attribute a ON a.attrelid = c.oid
         WHERE n2.nspname = 'public'
           AND c.relkind IN ('r', 'p')
           AND NOT c.relispartition
           AND a.attname = 'tenant_id'
           AND a.attnum > 0
           AND NOT a.attisdropped
         ORDER BY c.relname
    LOOP
        EXECUTE format('SELECT count(*) FROM %I WHERE tenant_id = $1', r.relname)
           INTO n USING tid;
        checked := checked + 1;
        IF n > 0 THEN
            RAISE WARNING '  残留 % 行：%', n, r.relname;
            total := total + n;
        END IF;
    END LOOP;

    RAISE NOTICE '=== 已检查 % 张表，残留合计 % 行 ===', checked, total;
    IF total <> 0 THEN
        RAISE EXCEPTION '零残留自检失败：仍有 % 行归属租户 %', total, tid;
    END IF;
    RAISE NOTICE '=== 零残留自检通过 ===';
END $$;
