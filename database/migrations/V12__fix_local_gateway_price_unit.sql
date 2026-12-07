-- =============================================================================
-- V12: 修正本地网关三个模型的「每 1K token」价格单位（D-119）
-- =============================================================================
--
-- 缺陷：V9 把网关 /v1/models 返回的「每 token」价格原样写进了
--       model_definition.input_price_per_1k / output_price_per_1k（列名是 per 1K）。
--       网关返回值：prompt = 0.00000015 / completion = 0.00000060（每 token）。
--       V9 写进去的也是这两个数，等于把单价值缩小了 1000 倍。
--       正确值：×1000 → 0.000150 / 0.000600（每 1K token）。
--
-- 为什么不改 V9：AGENTS.md §6「迁移只用 Flyway，禁止手改线上表」，
--       且已交付的迁移只增不改（改了会触发 checksum mismatch）。
--       本次环境就真实踩过：V10/V11 是后补的，V9 早已在 flyway_schema_history 里。
--
-- 为什么没有同时补 billing_rule 行：
--       billing_rule.unit_price 是 numeric(14,6)，只到 1e-6。
--       这两个模型每 token 价是 1.5e-7 / 6e-7，除以 1000 后是 1.5e-10 / 6e-10，
--       **写进去会被四舍五入成 0.000000**——一条「价格为 0」的规则比没有规则
--       更危险：将来接上计费引擎时，它会安静地把这两次调用算成免费。
--       所以本迁移只修正「展示用」的 per-1K 价格（模型列表接口读的就是它），
--       计费规则留空，并在 TODO 里登记「等计费引擎落地时再定精度方案」。
--       当前状态下 model_usage.amount 恒为 0（只记 token 不记钱，用户 2026-12-07 拍板），
--       两边的口径是一致的。
-- =============================================================================

UPDATE model_definition
SET input_price_per_1k  = 0.000150,
    output_price_per_1k = 0.000600,
    updated_at          = now()
WHERE code = 'never-stuck'
  AND deleted_at IS NULL;

UPDATE model_definition
SET input_price_per_1k  = 0.000150,
    output_price_per_1k = 0.000600,
    updated_at          = now()
WHERE code = 'deepseek-v4.1'
  AND deleted_at IS NULL;

-- 免费模型：网关报的就是 0，无需修正；显式写一遍是为了让「三个本地网关模型都处理过」
-- 这件事在迁移里可见，而不是靠读者去猜为什么只改了两个。
UPDATE model_definition
SET input_price_per_1k  = 0,
    output_price_per_1k = 0,
    updated_at          = now()
WHERE code = 'hy4flash-free'
  AND deleted_at IS NULL;

-- -----------------------------------------------------------------------------
-- 自检：改完必须真的变对了。任何一条不满足就让迁移失败，
-- 避免「迁移跑过了但数据没变」（例如 code 拼错、行被软删）悄悄滑过去。
-- -----------------------------------------------------------------------------
DO $$
DECLARE
    bad INTEGER;
BEGIN
    SELECT count(*) INTO bad
      FROM model_definition
     WHERE deleted_at IS NULL
       AND code IN ('never-stuck', 'deepseek-v4.1')
       AND (input_price_per_1k <> 0.000150 OR output_price_per_1k <> 0.000600);
    IF bad > 0 THEN
        RAISE EXCEPTION 'V12 自检失败：仍有 % 个本地网关模型的 per-1K 价格不正确', bad;
    END IF;

    SELECT count(*) INTO bad
      FROM model_definition
     WHERE deleted_at IS NULL
       AND code = 'hy4flash-free'
       AND (input_price_per_1k <> 0 OR output_price_per_1k <> 0);
    IF bad > 0 THEN
        RAISE EXCEPTION 'V12 自检失败：hy4flash-free 的价格应保持 0，实际有 % 行非 0', bad;
    END IF;

    -- 三个模型都必须存在且可见，否则上面的 UPDATE 是空操作、缺陷根本没修
    SELECT count(*) INTO bad
      FROM model_definition
     WHERE deleted_at IS NULL
       AND code IN ('never-stuck', 'hy4flash-free', 'deepseek-v4.1');
    IF bad <> 3 THEN
        RAISE EXCEPTION 'V12 自检失败：期望 3 个本地网关模型可见，实际 %', bad;
    END IF;
END $$;

COMMENT ON COLUMN model_definition.input_price_per_1k IS
    '每 1K input token 的价格（人民币）。注意网关 /v1/models 报的是每 token 价，写入前必须 ×1000（D-119）。';
COMMENT ON COLUMN model_definition.output_price_per_1k IS
    '每 1K output token 的价格（人民币）。注意网关 /v1/models 报的是每 token 价，写入前必须 ×1000（D-119）。';
