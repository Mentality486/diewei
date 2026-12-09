-- V15__custom_user_models.sql
--
-- 个人自定义 OpenAI 兼容服务（D-168）。
--
-- 目标：用户用自己的 Key 调自己的模型（对话/摘要/记忆抽取/向量化都能用），
-- 不依赖平台是否采购了该模型。两个最小的结构支撑：
--   1) user_api_key 记住「服务地址 + 协议」，不再强制挂到平台供应商；
--   2) model_definition 增加 owner_user_id：用户自建的模型行只对他自己可见。
--
-- 刻意不做的事：
--   * 不给 model_definition 加 tenant_id —— 模型定义是「模型元数据」不是「业务数据」，
--     加租户列会让 findUsable/listUsable 这类平台查询全部要改成租户感知，风险远大于收益；
--   * 不新建表 —— agent_model_config.model_id 是 NOT NULL FK，复用 model_definition
--     是唯一不改契约与既有解析链的路；
--   * 不写死任何密钥 —— Key 仍然只加密落 user_api_key。

ALTER TABLE user_api_key
    ADD COLUMN IF NOT EXISTS base_url VARCHAR(500),
    ADD COLUMN IF NOT EXISTS protocol VARCHAR(32);

-- 自定义服务的 key 没有对应的平台供应商行；provider_id 必须可为空。
ALTER TABLE user_api_key ALTER COLUMN provider_id DROP NOT NULL;

-- 同一用户同一个服务地址只允许一条 Key（避免列表里出现两条一模一样的服务）。
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_api_key_base_url
    ON user_api_key (tenant_id, user_id, base_url)
    WHERE base_url IS NOT NULL AND deleted_at IS NULL;

-- 自定义服务的协议与鉴权方式固定为 OpenAI 兼容 + Bearer；base_url 为空时
-- 只能靠 user_api_key.base_url 提供地址（缺地址在解析路由时明确报 1601）。
INSERT INTO model_provider (code, name, protocol, base_url, api_path, auth_type,
                            timeout_ms, max_retries, supports_stream, status, sort_order)
SELECT 'custom-byok', '自定义 OpenAI 兼容服务', 'OPENAI_COMPATIBLE', NULL,
       '/chat/completions', 'BEARER', 120000, 1, TRUE, 'ENABLED', 90
WHERE NOT EXISTS (SELECT 1 FROM model_provider WHERE code = 'custom-byok');

ALTER TABLE model_definition
    ADD COLUMN IF NOT EXISTS owner_user_id BIGINT REFERENCES app_user(id);

CREATE INDEX IF NOT EXISTS ix_model_definition_owner
    ON model_definition (owner_user_id, model_type)
    WHERE owner_user_id IS NOT NULL;

-- 平台模型的 code 全局唯一由运营保证；用户自建模型的 code 只需在该用户内唯一。
CREATE UNIQUE INDEX IF NOT EXISTS ux_model_definition_owner_code
    ON model_definition (owner_user_id, code)
    WHERE owner_user_id IS NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_name = 'user_api_key' AND column_name = 'base_url') THEN
        RAISE EXCEPTION 'V15: user_api_key.base_url 缺失';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_name = 'model_definition' AND column_name = 'owner_user_id') THEN
        RAISE EXCEPTION 'V15: model_definition.owner_user_id 缺失';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM model_provider WHERE code = 'custom-byok') THEN
        RAISE EXCEPTION 'V15: custom-byok 供应商未初始化';
    END IF;
END $$;
