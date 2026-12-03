-- =============================================================================
-- 保留期到期清理：三张事实表脱敏后满 3 年，物理删除（D-041）
-- =============================================================================
-- 背景：账号注销时 audit_log / model_usage / quota_transaction 做脱敏保留（见
--       anonymize_and_purge_account.sql），保留 3 年用于对账、成本核算与反滥用追溯。
--       满期后必须物理删除，否则"保留 3 年"就成了一句空话。
--
-- 设计要点：
--   1. 只删 anonymized_at 非空（即已脱敏）的行，未注销的活跃数据永不触碰；
--   2. 保留天数读 system_config.data.retention_*_days（默认 1095），
--      不硬编码在 SQL 里，运营可调；
--   3. 分批删除（默认每批 5000 行），避免长事务与 WAL 暴涨；
--      循环上限 200 批，防止配置写错时无限跑；
--   4. 三张表都是分区表，DELETE 走分区裁剪；
--      整月分区已全部过期时优先 DROP PARTITION（更快、不产生死元组），见第 3 段；
--   5. quota_transaction / audit_log 受追加型保护触发器约束，需开会话开关。
--
-- 调度：每日 05:00 由 worker 的 RetentionSweepJob 调用（见 MODULE_DESIGN §worker 定时任务）。
-- 用法：psql -v ON_ERROR_STOP=1 -f retention_sweep.sql
-- =============================================================================

\set ON_ERROR_STOP on

BEGIN;

SET LOCAL diewei.allow_append_only_mutation = 'on';

-- -----------------------------------------------------------------------------
-- 保留天数（从 system_config 读，缺失则用 1095 天）
-- -----------------------------------------------------------------------------
CREATE TEMP TABLE _cfg ON COMMIT DROP AS
SELECT
    coalesce((SELECT config_value::int FROM system_config
               WHERE config_key = 'data.retention_audit_days' AND deleted_at IS NULL), 1095)    AS audit_days,
    coalesce((SELECT config_value::int FROM system_config
               WHERE config_key = 'data.retention_usage_days' AND deleted_at IS NULL), 1095)    AS usage_days,
    coalesce((SELECT config_value::int FROM system_config
               WHERE config_key = 'data.retention_quota_tx_days' AND deleted_at IS NULL), 1095) AS quota_tx_days,
    coalesce((SELECT config_value::int FROM system_config
               WHERE config_key = 'data.retention_batch_size' AND deleted_at IS NULL), 5000)    AS batch_size;

-- -----------------------------------------------------------------------------
-- 第 1 段：分批删除已脱敏且超期的行
-- -----------------------------------------------------------------------------
-- 为什么按主键删而不是按 ctid：三张表都是分区表，ctid 只在单个分区内唯一。
-- 实测教训（2026-12-03 演练）：用 `ctid IN (SELECT ctid ...)` 会跨分区误删——
-- quota_transaction 的活跃行（tenant_id=1，落在 p1）与超期脱敏行（tenant_id=0，落在 p0）
-- 恰好 ctid 相同 (0,1)，结果活跃行被一起删掉。必须用主键做批次锚点。
DO $$
DECLARE
    cfg        record;
    cutoff     timestamptz;
    n          bigint;
    total      bigint;
    rounds     int;
BEGIN
    SELECT * INTO cfg FROM _cfg;

    -- audit_log（主键 id, created_at）
    cutoff := clock_timestamp() - make_interval(days => cfg.audit_days);
    total  := 0; rounds := 0;
    LOOP
        DELETE FROM audit_log a
         WHERE (a.id, a.created_at) IN (
                 SELECT id, created_at FROM audit_log
                  WHERE anonymized_at IS NOT NULL
                    AND anonymized_at < cutoff
                  LIMIT cfg.batch_size);
        GET DIAGNOSTICS n = ROW_COUNT;
        total := total + n; rounds := rounds + 1;
        EXIT WHEN n = 0 OR rounds >= 200;
    END LOOP;
    RAISE NOTICE 'audit_log 清理 % 行（截止 %，% 批）', total, cutoff, rounds;

    -- model_usage（主键 id, created_at）
    cutoff := clock_timestamp() - make_interval(days => cfg.usage_days);
    total  := 0; rounds := 0;
    LOOP
        DELETE FROM model_usage m
         WHERE (m.id, m.created_at) IN (
                 SELECT id, created_at FROM model_usage
                  WHERE anonymized_at IS NOT NULL
                    AND anonymized_at < cutoff
                  LIMIT cfg.batch_size);
        GET DIAGNOSTICS n = ROW_COUNT;
        total := total + n; rounds := rounds + 1;
        EXIT WHEN n = 0 OR rounds >= 200;
    END LOOP;
    RAISE NOTICE 'model_usage 清理 % 行（截止 %，% 批）', total, cutoff, rounds;

    -- quota_transaction（主键 id, tenant_id）
    cutoff := clock_timestamp() - make_interval(days => cfg.quota_tx_days);
    total  := 0; rounds := 0;
    LOOP
        DELETE FROM quota_transaction q
         WHERE (q.id, q.tenant_id) IN (
                 SELECT id, tenant_id FROM quota_transaction
                  WHERE anonymized_at IS NOT NULL
                    AND anonymized_at < cutoff
                  LIMIT cfg.batch_size);
        GET DIAGNOSTICS n = ROW_COUNT;
        total := total + n; rounds := rounds + 1;
        EXIT WHEN n = 0 OR rounds >= 200;
    END LOOP;
    RAISE NOTICE 'quota_transaction 清理 % 行（截止 %，% 批）', total, cutoff, rounds;
END $$;

-- -----------------------------------------------------------------------------
-- 第 2 段：整体过期的月分区（仅 audit_log / model_usage 是按时间 RANGE 分区）
-- -----------------------------------------------------------------------------
-- 保守策略：不自动 DROP。原因——分区里可能混有"未注销"的活跃行，
-- 只有确认该分区内已无 anonymized_at IS NULL 的行才可整区丢弃。
-- 这里只输出"分区上界早于保留起点 且 区内已无活跃行"的候选清单，由运维人工执行
-- DROP TABLE；这样做既省掉大量 DELETE 与 WAL，又不会误伤活跃数据。
-- 分区名后缀即 YYYYMM（V4/V5 建分区时的命名约定），据此解析上界，避免解析 relpartbound 文本。
DO $$
DECLARE
    cfg      record;
    r        record;
    cutoff   timestamptz;
    live     bigint;
    cand     int := 0;
BEGIN
    SELECT * INTO cfg FROM _cfg;

    FOR r IN
        SELECT p.relname AS parent_name,
               c.relname AS part_name,
               substring(c.relname from '(\d{6})$') AS ym
          FROM pg_class c
          JOIN pg_inherits i ON i.inhrelid = c.oid
          JOIN pg_class p     ON p.oid = i.inhparent
         WHERE p.relname IN ('audit_log', 'model_usage')
           AND c.relname NOT LIKE '%default'
    LOOP
        CONTINUE WHEN r.ym IS NULL;

        cutoff := clock_timestamp() - make_interval(days =>
                    CASE WHEN r.parent_name = 'audit_log' THEN cfg.audit_days ELSE cfg.usage_days END);

        -- 分区上界 = 该月 + 1 个月；上界 <= cutoff 才算整区过期
        IF (to_date(r.ym || '01', 'YYYYMMDD') + interval '1 month') > cutoff THEN
            CONTINUE;
        END IF;

        -- 区内是否还有未脱敏的活跃行
        EXECUTE format('SELECT count(*) FROM %I WHERE anonymized_at IS NULL', r.part_name)
           INTO live;

        IF live = 0 THEN
            cand := cand + 1;
            RAISE NOTICE '可 DROP 的分区（整区已过期且无活跃行）：DROP TABLE %;', r.part_name;
        ELSE
            RAISE NOTICE '分区已过期但含 % 行活跃数据，保留并改为逐行删除：%', live, r.part_name;
        END IF;
    END LOOP;

    IF cand = 0 THEN
        RAISE NOTICE '本次没有可整区丢弃的分区';
    END IF;
END $$;

COMMIT;

-- -----------------------------------------------------------------------------
-- 第 3 段：执行后自检（用与清理阶段同一套配置读法，避免自检口径与执行口径不一致）
-- -----------------------------------------------------------------------------
WITH cfg AS (
    SELECT coalesce((SELECT config_value::int FROM system_config
                      WHERE config_key = 'data.retention_audit_days' AND deleted_at IS NULL), 1095)    AS audit_days,
           coalesce((SELECT config_value::int FROM system_config
                      WHERE config_key = 'data.retention_usage_days' AND deleted_at IS NULL), 1095)    AS usage_days,
           coalesce((SELECT config_value::int FROM system_config
                      WHERE config_key = 'data.retention_quota_tx_days' AND deleted_at IS NULL), 1095) AS quota_tx_days
)
SELECT 'audit_log 残留超期' AS check_name, count(*) AS rows
  FROM audit_log, cfg
 WHERE anonymized_at IS NOT NULL
   AND anonymized_at < clock_timestamp() - make_interval(days => cfg.audit_days)
UNION ALL
SELECT 'model_usage 残留超期', count(*)
  FROM model_usage, cfg
 WHERE anonymized_at IS NOT NULL
   AND anonymized_at < clock_timestamp() - make_interval(days => cfg.usage_days)
UNION ALL
SELECT 'quota_transaction 残留超期', count(*)
  FROM quota_transaction, cfg
 WHERE anonymized_at IS NOT NULL
   AND anonymized_at < clock_timestamp() - make_interval(days => cfg.quota_tx_days);
