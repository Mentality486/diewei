-- =====================================================================
-- V9__local_gateway_provider.sql
-- 阶段 6 第 5 批：把本机 OpenAI 兼容中转（http://127.0.0.1:3425）登记为
-- 平台供应商，并把它的模型设为 CHAT 默认。这样「开箱即可对话」成立，
-- 而不是一注册就报 1604（没有可用模型）或 1603（上游不可达）。
--
-- 为什么需要新迁移而不是改 V6：已交付的迁移只增不改（Flyway checksum），
-- 改 V6 会让所有已有环境的 validate-on-migrate 直接启动失败。
--
-- 安全：本迁移不写入任何密钥。3425 中转实测无需鉴权；将来换成需要 Key 的
-- 上游时，平台 Key 走环境变量（diewei.gateway.platform-keys.<providerCode>），
-- 不落库——这也是 ck_* 约束与 user_api_key 设计的分界线：
-- 用户自带 Key 加密落库，平台 Key 只来自部署环境。
-- =====================================================================

-- 1) 供应商 -----------------------------------------------------------------
-- model_provider 没有 remark 列（V4），说明放 name 里，不额外加列。
INSERT INTO model_provider
    (code, name, protocol, base_url, api_path, auth_type, timeout_ms, max_retries,
     supports_stream, status, sort_order)
VALUES
    ('local-gw', '本机中转网关', 'OPENAI_COMPATIBLE', 'http://127.0.0.1:3425/v1',
     '/chat/completions', 'BEARER', 120000, 2, TRUE, 'ENABLED', 1)
ON CONFLICT (code) WHERE deleted_at IS NULL DO NOTHING;

-- 2) 模型 -------------------------------------------------------------------
-- upstream_name 必须是中转认识的完整 id（形如 provider/model），
-- 它跟对外 code 是两件事：对外 code 是我们自己起的稳定名，换上游不用改契约。
INSERT INTO model_definition
    (provider_id, code, display_name, upstream_name, model_type, context_window,
     max_output_tokens, input_price_per_1k, output_price_per_1k, currency,
     is_platform, is_default, status, sort_order, remark)
SELECT p.id, v.code, v.display_name, v.upstream_name, 'CHAT', v.ctx, v.out,
       v.in_price, v.out_price, 'CNY', TRUE, FALSE, 'ENABLED', v.sort_order, v.remark
FROM model_provider p
CROSS JOIN (VALUES
    ('never-stuck',    'Never Stuck（自动路由）', 'group/never-stuck',          1000000, 128000, 0.00000015, 0.00000060, 10, 'D-087 自动路由组，上下文最长'),
    ('hy4flash-free',  'HY4 Flash（免费）',       'workbuddy/hy4flash-free',     960000,  64000,  0.00000000, 0.00000000, 20, 'D-087 免费档，实测 content 可能为 null、正文在 reasoning_content'),
    ('deepseek-v4.1',  'DeepSeek V4.1 Flash',    'workbuddy/deepseek-v4.1-flash',1000000,128000, 0.00000015, 0.00000060, 30, 'D-087 中转实测可用')
) AS v(code, display_name, upstream_name, ctx, out, in_price, out_price, sort_order, remark)
WHERE p.code = 'local-gw' AND p.deleted_at IS NULL
-- 冲突目标必须逐字带上部分索引的谓词，否则 PG 报
-- there is no unique or exclusion constraint matching the ON CONFLICT specification
ON CONFLICT (provider_id, code) WHERE deleted_at IS NULL DO NOTHING;

-- 3) 能力 -------------------------------------------------------------------
-- 三个模型实测都支持 STREAM 与图像输入（/v1/models 的 input_modalities 含 image）。
-- VISION 记 FULL 是因为「能收图」已实测；「能看懂图的效果」需要 TBD 验证，
-- 但契约的 1605 判定只关心「能不能收图」，故按实测值登记。
INSERT INTO model_capability (model_id, capability, level, remark)
SELECT m.id, c.capability, c.level, c.remark
FROM model_definition m
JOIN model_provider p ON p.id = m.provider_id AND p.deleted_at IS NULL
CROSS JOIN (VALUES
    ('STREAM',       'FULL', 'D-087 实测 SSE'),
    ('LONG_CONTEXT', 'FULL', 'D-087 上下文 >= 96 万'),
    ('VISION',       'FULL', 'D-087 /v1/models input_modalities 含 image'),
    ('TOOL_CALL',    'FULL', 'D-087 模型元数据 supported_parameters 含工具'),
    ('REASONING',    'PARTIAL', 'D-087 返回 reasoning_content，但推理过程不保证完整')
) AS c(capability, level, remark)
WHERE p.code = 'local-gw' AND m.deleted_at IS NULL
ON CONFLICT (model_id, capability) WHERE deleted_at IS NULL DO NOTHING;

-- 4) 默认 CHAT 模型切到本机中转 ----------------------------------------------
-- 必须先清旧默认：ux_model_definition_default 是「每个 model_type 只有一行为
-- default」的部分唯一索引，先插后清会在第二条 UPDATE 上报唯一冲突。
UPDATE model_definition
SET is_default = FALSE, updated_at = now()
WHERE model_type = 'CHAT' AND is_default = TRUE AND deleted_at IS NULL;

UPDATE model_definition m
SET is_default = TRUE, updated_at = now()
FROM model_provider p
WHERE p.id = m.provider_id AND p.code = 'local-gw'
  AND m.code = 'never-stuck' AND m.deleted_at IS NULL;

-- 5) 种子行数自检（与 V6 同风格：迁移后的关键计数） ---------------------------
DO $$
DECLARE
    provider_cnt INT;
    model_cnt    INT;
    cap_cnt      INT;
    default_cnt  INT;
BEGIN
    SELECT count(*) INTO provider_cnt FROM model_provider WHERE code = 'local-gw' AND deleted_at IS NULL;
    SELECT count(*) INTO model_cnt    FROM model_definition m
        JOIN model_provider p ON p.id = m.provider_id
        WHERE p.code = 'local-gw' AND m.deleted_at IS NULL;
    SELECT count(*) INTO cap_cnt      FROM model_capability c
        JOIN model_definition m ON m.id = c.model_id
        JOIN model_provider p ON p.id = m.provider_id
        WHERE p.code = 'local-gw' AND c.deleted_at IS NULL;
    SELECT count(*) INTO default_cnt  FROM model_definition
        WHERE model_type = 'CHAT' AND is_default = TRUE AND deleted_at IS NULL;

    IF provider_cnt <> 1 THEN
        RAISE EXCEPTION 'V9 期望 local-gw 供应商 1 行，实际 %', provider_cnt;
    END IF;
    IF model_cnt <> 3 THEN
        RAISE EXCEPTION 'V9 期望 local-gw 模型 3 行，实际 %', model_cnt;
    END IF;
    IF cap_cnt <> 15 THEN
        RAISE EXCEPTION 'V9 期望 local-gw 能力 15 行，实际 %', cap_cnt;
    END IF;
    IF default_cnt <> 1 THEN
        RAISE EXCEPTION 'V9 期望 CHAT 默认模型恰好 1 行，实际 %', default_cnt;
    END IF;
    RAISE NOTICE 'V9 OK: provider=%, models=%, capabilities=%, chat_default=%',
        provider_cnt, model_cnt, cap_cnt, default_cnt;
END $$;
