-- =============================================================================
-- V10：注册赠送额度与套餐口径对齐（第 5 批）
-- -----------------------------------------------------------------------------
-- 背景：V6 种子把 cr:signup.amount 写成 500 并标注 PENDING_CONFIRM，
--       而 subscription_plan 的 FREE 档 monthly_token_quota 是 200000。
--       结果是新用户注册只拿到 500 token：第 5 批实测一条普通对话
--       消耗 173 输入 + 24 输出 = 197 token，第二句话就直接 402 额度不足，
--       而且第一轮预扣 500（min(2048, 500)）会把余额整段占住。
--
-- 决策（D-089）：注册赠送额度以套餐的 monthly_token_quota 为准，
--       credit_rule.cr:signup 作为「额外赠送」退还为 0（不叠加，避免两套口径）。
--       这样改了套餐档位，新用户额度自动跟着走，不需要二次改数据。
--
-- 只改数据不改结构；已交付的 V6 保持原样（迁移只增不改）。
-- =============================================================================

UPDATE credit_rule
   SET amount         = 0,
       max_per_period = 0,
       status         = 'DISABLED',
       remark         = 'D-089：注册额度改由 subscription_plan.monthly_token_quota 决定，本规则停用（保留行以便追溯）',
       updated_at     = now()
 WHERE code = 'cr:signup'
   AND deleted_at IS NULL;

-- 自检：cr:signup 必须已停用，否则 AuthService 会再叠加一份赠送
DO $$
DECLARE
    v_status TEXT;
    v_plan   BIGINT;
BEGIN
    SELECT status INTO v_status FROM credit_rule WHERE code = 'cr:signup' AND deleted_at IS NULL;
    SELECT monthly_token_quota INTO v_plan
      FROM subscription_plan WHERE code = 'FREE' AND deleted_at IS NULL;

    IF v_status IS DISTINCT FROM 'DISABLED' THEN
        RAISE EXCEPTION 'V10 自检失败：cr:signup 未停用（status=%）', v_status;
    END IF;
    IF v_plan IS NULL OR v_plan <= 0 THEN
        RAISE EXCEPTION 'V10 自检失败：FREE 套餐 monthly_token_quota 非法（%）', v_plan;
    END IF;
    RAISE NOTICE 'V10 OK: cr:signup 已停用，注册额度改由 FREE 套餐 % 决定', v_plan;
END $$;
