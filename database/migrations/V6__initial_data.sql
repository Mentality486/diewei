-- =============================================================================
-- DIEWEI 迭未 · V6 初始化数据（Initial Data）
-- -----------------------------------------------------------------------------
-- 文档编号：DW-DB-INIT-001
-- 上游依据：docs/01-product/PRD.md §4.2 角色权限矩阵、§5 FR-ADMIN-09
--           docs/01-product/ADMIN_PAGE_LIST.md §1 页面总表（权限码来源）
--           docs/02-architecture/MODULE_DESIGN.md §4.2 权限码规范
-- 执行前置：V1 ~ V5 全部执行成功
-- 幂等性    ：全部 INSERT 带 ON CONFLICT DO NOTHING，可重复执行
-- -----------------------------------------------------------------------------
-- 【重要】本文件中的金额、额度、价格数值均为「占位默认值」，
--         标记为 PENDING_CONFIRM，须由项目负责人在上线前确认后修改。
--         依据：docs/02-architecture/ARCHITECTURE_REVIEW.md §5 待决事项 ④
--               docs/02-architecture/STAGE2_ACCEPTANCE_REPORT.md §9.3
--         禁止把本文件的数值当作既定商业策略对外表述。
-- =============================================================================

BEGIN;

-- =============================================================================
-- 1. 内置管理员角色（6 个，与 PRD §4.2 一一对应）
-- =============================================================================
INSERT INTO role (code, name, description, builtin) VALUES
    ('SUPER_ADMIN',    '超级管理员', '全部权限，含管理员账号管理与系统配置发布', TRUE),
    ('PLATFORM_ADMIN', '平台管理员', '用户/Agent/模型/任务管理，不含财务与账号管理', TRUE),
    ('OPERATOR',       '运营人员',   '用户查询、订阅查看、任务重试，不含额度调整', TRUE),
    ('FINANCE',        '财务人员',   '订阅、额度调整、成本报表，不含用户封禁', TRUE),
    ('SUPPORT',        '客服人员',   '只读用户信息、设备、额度流水，不含系统配置', TRUE),
    ('AUDITOR',        '只读审计员', '全平台只读 + 审计日志，不含任何写操作', TRUE)
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 2. 权限点（21 个）
-- -----------------------------------------------------------------------------
-- 命名规范：<module>:<action>，action ∈ READ | WRITE | DELETE | EXECUTE | PUBLISH
-- 与后台 ADMIN_PAGE_LIST.md 的 17 个权限码一致；另外补充 4 个按钮级权限点：
--   user:write（封禁/解封）、job:write（任务重试）、admin:read（管理员查看）、
--   deletion:write（删除申请处理）——这 4 个在原清单中以按钮形式存在但未独立编号。
-- audit_log 等敏感读操作在服务端另行审计，不依赖本表。
-- =============================================================================
INSERT INTO permission (code, name, module, action, description) VALUES
    ('dashboard:read',    '数据总览查看', 'dashboard',    'READ',    'A-10 数据总览指标与图表'),
    ('user:read',         '用户查询',     'user',         'READ',    'A-20/A-21/A-22 用户列表与详情，不含聊天正文'),
    ('user:write',        '用户封禁解封', 'user',         'WRITE',   'A-20 封禁/解封，必填原因并写审计'),
    ('agent:read',        'Agent 查询',   'agent',        'READ',    'A-30/A-31 Agent 列表与配置状态，不含人格正文以外内容'),
    ('model:read',        '模型查看',     'model',        'READ',    'A-41/A-44/A-45 模型列表、失败记录、用量统计'),
    ('model:write',       '模型配置',     'model',        'WRITE',   'A-40/A-42/A-43 Provider 与模型增改、连接测试'),
    ('quota:read',        '额度查看',     'quota',        'READ',    'A-23/A-51/A-52/A-53 额度账户与流水'),
    ('quota:write',       '额度调整',     'quota',        'WRITE',   'A-50/A-51 额度规则与人工增减，必填原因'),
    ('subscription:read', '订阅查看',     'subscription', 'READ',    'A-61/A-62/A-63 订阅、续费退款、到期管理'),
    ('subscription:write','订阅管理',     'subscription', 'WRITE',   'A-60/A-61 套餐维护与订阅变更'),
    ('content:read',      '内容与存储查看','content',     'READ',    'A-70/A-71/A-72 文档任务、存储统计、清理任务，不含正文'),
    ('job:read',          '任务查看',     'job',          'READ',    'A-90/A-91/A-92 异步任务与执行日志'),
    ('job:write',         '任务重试',     'job',          'WRITE',   'A-91 失败任务重试与取消'),
    ('config:read',       '配置查看',     'config',       'READ',    'A-81 配置变更历史、安全策略查看'),
    ('config:write',      '配置发布',     'config',       'WRITE',   'A-80/A-82 系统配置与安全策略发布，带版本'),
    ('system:read',       '系统状态查看', 'system',       'READ',    'A-11 系统运行状态与依赖健康'),
    ('audit:read',        '审计日志查看', 'audit',        'READ',    'A-110/A-111 审计日志与详情'),
    ('admin:read',        '管理员查看',   'admin',        'READ',    'A-100/A-101 管理员与角色列表'),
    ('admin:write',       '管理员管理',   'admin',        'WRITE',   'A-100/A-101 创建管理员、分配角色'),
    ('deletion:read',     '删除申请查看', 'deletion',     'READ',    'A-24 数据删除申请列表（不含正文）'),
    ('deletion:write',    '删除申请处理', 'deletion',     'WRITE',   'A-24 执行/拒绝删除申请，写审计')
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 3. 角色-权限映射（严格对齐 PRD §4.2 权限矩阵）
-- -----------------------------------------------------------------------------
-- 矩阵原文要点：● 允许 / ○ 只读 / — 禁止
--   数据总览      SUPER● PLATFORM● OPERATOR○ FINANCE○ SUPPORT— AUDITOR○
--   用户查询      SUPER● PLATFORM● OPERATOR○ FINANCE○ SUPPORT○ AUDITOR○
--   用户封禁解封  SUPER● PLATFORM● 其余 —
--   用户额度调整  SUPER● PLATFORM● FINANCE● 其余 —
--   Agent 查询    SUPER● PLATFORM● OPERATOR○ SUPPORT○ AUDITOR○ FINANCE—
--   Agent 人格修改 全 —
--   模型配置      SUPER● PLATFORM● AUDITOR○ 其余 —
--   订阅管理      SUPER● FINANCE● 其余 ○
--   系统配置发布  SUPER● AUDITOR○ 其余 —
--   异步任务重试  SUPER● PLATFORM● OPERATOR● AUDITOR○ 其余 —
--   审计日志      SUPER● PLATFORM● FINANCE○ AUDITOR○ 其余 —
--   管理员账号管理 SUPER● 其余 —
--   聊天内容查看  全 —
-- =============================================================================

-- 3.1 SUPER_ADMIN：全部 21 项
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'SUPER_ADMIN' AND p.deleted_at IS NULL
ON CONFLICT DO NOTHING;

-- 3.2 PLATFORM_ADMIN：不含 subscription:write / config:write / admin:* / audit 以外的敏感项
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'PLATFORM_ADMIN'
  AND p.code IN (
      'dashboard:read', 'user:read', 'user:write',
      'agent:read', 'model:read', 'model:write',
      'quota:read', 'quota:write',
      'subscription:read',
      'content:read', 'job:read', 'job:write',
      'system:read', 'audit:read',
      'deletion:read', 'deletion:write')
ON CONFLICT DO NOTHING;

-- 3.3 OPERATOR：查询 + 任务重试，无额度调整、无配置发布
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'OPERATOR'
  AND p.code IN (
      'dashboard:read', 'user:read', 'agent:read',
      'subscription:read', 'content:read',
      'job:read', 'job:write', 'system:read')
ON CONFLICT DO NOTHING;

-- 3.4 FINANCE：订阅写 + 额度写 + 只读总览与审计，无用户封禁
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'FINANCE'
  AND p.code IN (
      'dashboard:read', 'user:read',
      'quota:read', 'quota:write',
      'subscription:read', 'subscription:write',
      'audit:read')
ON CONFLICT DO NOTHING;

-- 3.5 SUPPORT：只读用户/设备/额度流水 + Agent/订阅只读
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'SUPPORT'
  AND p.code IN (
      'user:read', 'agent:read',
      'quota:read', 'subscription:read')
ON CONFLICT DO NOTHING;

-- 3.6 AUDITOR：全平台只读（无任何 :write）
-- 例外：PRD §4.2 矩阵中「管理员账号管理」仅 SUPER_ADMIN 可用，故排除 admin:read。
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r CROSS JOIN permission p
WHERE r.code = 'AUDITOR'
  AND p.code LIKE '%:read'
  AND p.code NOT IN ('admin:read')
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 4. 模型供应商（3 个）
-- -----------------------------------------------------------------------------
-- base_url 为公开已知的官方端点；密钥一律来自部署环境变量
-- PLATFORM_<CODE>_API_KEY，绝不入库（AGENTS.md §5 质量禁令 6）。
-- status 保持 ENABLED；若对应环境变量缺失，服务启动期 @PostConstruct 强校验
-- 会直接失败（docs/02-architecture/DEPLOYMENT_ARCHITECTURE.md §5）。
-- =============================================================================
INSERT INTO model_provider (code, name, protocol, base_url, api_path, auth_type, timeout_ms, max_retries, supports_stream, status, sort_order) VALUES
    ('deepseek',  'DeepSeek',  'OPENAI_COMPATIBLE', 'https://api.deepseek.com/v1',      '/chat/completions',   'BEARER', 120000, 2, TRUE, 'ENABLED', 10),
    ('openai',    'OpenAI',    'OPENAI_COMPATIBLE', 'https://api.openai.com/v1',        '/chat/completions',   'BEARER', 120000, 2, TRUE, 'ENABLED', 20),
    ('anthropic', 'Anthropic', 'ANTHROPIC',         'https://api.anthropic.com/v1',     '/messages',           'HEADER', 120000, 2, TRUE, 'ENABLED', 30)
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 5. 平台模型（5 个：4 CHAT + 1 EMBEDDING）
-- -----------------------------------------------------------------------------
-- 【PENDING_CONFIRM】价格列 input_price_per_1k / output_price_per_1k 为参考公开价，
-- 币种 CNY，单位「元 / 1K tokens」。真实计费必须以上游账单核对后修改，
-- 对应 TBD-01（Provider 流式与 usage 差异）。核实前不得对外声称成本准确。
-- 只有一个 CHAT 模型可 is_default（ux_model_definition_default 保证）。
-- =============================================================================
INSERT INTO model_definition
    (provider_id, code, display_name, upstream_name, model_type, context_window, max_output_tokens,
     input_price_per_1k, output_price_per_1k, currency, is_platform, is_default, status, sort_order, remark)
SELECT p.id, v.code, v.display_name, v.upstream_name, v.model_type, v.context_window, v.max_output_tokens,
       v.in_price, v.out_price, 'CNY', TRUE, v.is_default, 'ENABLED', v.sort_order, v.remark
FROM (VALUES
    ('deepseek',  'deepseek-chat',              'DeepSeek Chat',        'deepseek-chat',                'CHAT',      65536,   8192, 0.001000::numeric, 0.002000::numeric, TRUE,  10, 'PENDING_CONFIRM 参考公开价；默认对话模型'),
    ('deepseek',  'deepseek-reasoner',          'DeepSeek Reasoner',    'deepseek-reasoner',            'CHAT',      65536,   8192, 0.004000::numeric, 0.016000::numeric, FALSE, 20, 'PENDING_CONFIRM 参考公开价；推理模型，不支持工具调用'),
    ('openai',    'gpt-4o-mini',                'GPT-4o mini',          'gpt-4o-mini',                  'CHAT',      128000, 16384, 0.001000::numeric, 0.005000::numeric, FALSE, 30, 'PENDING_CONFIRM 参考公开价'),
    ('openai',    'text-embedding-3-small',     'Embedding 3 Small',    'text-embedding-3-small',       'EMBEDDING', 8191,    0,    0.000020::numeric, 0.000000::numeric, FALSE, 40, 'PENDING_CONFIRM 向量维度固定 1536，与 halfvec(1536) 对齐'),
    ('anthropic', 'claude-sonnet-4',            'Claude Sonnet 4',      'claude-sonnet-4-20250514',     'CHAT',      200000,  8192, 0.021000::numeric, 0.108000::numeric, FALSE, 50, 'PENDING_CONFIRM 参考公开价')
) AS v(provider_code, code, display_name, upstream_name, model_type, context_window, max_output_tokens,
       in_price, out_price, is_default, sort_order, remark)
JOIN model_provider p ON p.code = v.provider_code AND p.deleted_at IS NULL
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 6. 模型能力矩阵
-- -----------------------------------------------------------------------------
-- 能力枚举由 ck_capability_name 限定：STREAM / VISION / AUDIO_INPUT / AUDIO_OUTPUT /
-- TOOL_CALL / JSON_MODE / EMBEDDING / LONG_CONTEXT / REASONING
-- 仅登记「非 NONE」的能力行；未登记视为 NONE（缺省即不支持，fail-closed）。
-- 【PENDING_CONFIRM】等级须按实测校正，对应 TBD-01。
-- =============================================================================
INSERT INTO model_capability (model_id, capability, level, remark)
SELECT m.id, v.capability, v.level, v.remark
FROM (VALUES
    ('deepseek',  'deepseek-chat',          'STREAM',       'FULL',    NULL),
    ('deepseek',  'deepseek-chat',          'TOOL_CALL',    'FULL',    NULL),
    ('deepseek',  'deepseek-chat',          'JSON_MODE',    'FULL',    NULL),
    ('deepseek',  'deepseek-chat',          'LONG_CONTEXT', 'PARTIAL', '64K 上下文'),
    ('deepseek',  'deepseek-reasoner',      'STREAM',       'FULL',    NULL),
    ('deepseek',  'deepseek-reasoner',      'REASONING',    'FULL',    NULL),
    ('deepseek',  'deepseek-reasoner',      'LONG_CONTEXT', 'PARTIAL', '64K 上下文'),
    ('openai',    'gpt-4o-mini',            'STREAM',       'FULL',    NULL),
    ('openai',    'gpt-4o-mini',            'VISION',       'FULL',    NULL),
    ('openai',    'gpt-4o-mini',            'TOOL_CALL',    'FULL',    NULL),
    ('openai',    'gpt-4o-mini',            'JSON_MODE',    'FULL',    NULL),
    ('openai',    'gpt-4o-mini',            'LONG_CONTEXT', 'FULL',    '128K 上下文'),
    ('openai',    'text-embedding-3-small', 'EMBEDDING',    'FULL',    '1536 维'),
    ('anthropic', 'claude-sonnet-4',        'STREAM',       'FULL',    NULL),
    ('anthropic', 'claude-sonnet-4',        'VISION',       'FULL',    NULL),
    ('anthropic', 'claude-sonnet-4',        'TOOL_CALL',    'FULL',    NULL),
    ('anthropic', 'claude-sonnet-4',        'LONG_CONTEXT', 'FULL',    '200K 上下文'),
    ('anthropic', 'claude-sonnet-4',        'REASONING',    'PARTIAL', NULL)
) AS v(provider_code, model_code, capability, level, remark)
JOIN model_provider   p ON p.code = v.provider_code AND p.deleted_at IS NULL
JOIN model_definition m ON m.provider_id = p.id AND m.code = v.model_code AND m.deleted_at IS NULL
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 7. 订阅套餐（2 个：FREE / PRO）
-- -----------------------------------------------------------------------------
-- 【PENDING_CONFIRM】price_monthly / price_yearly / monthly_token_quota /
-- storage_quota_bytes / knowledge_doc_limit 全部为占位默认值。
-- FR-BILL-05 明确：Pro ≠ 无限 Token，因此 PRO 也有 monthly_token_quota 上限。
-- V1 未接支付（C3/D-010），price_* 仅用于后台展示与 MRR 模拟，不产生真实账单。
-- =============================================================================
INSERT INTO subscription_plan
    (code, name, tier, price_monthly, price_yearly, currency, monthly_token_quota,
     storage_quota_bytes, knowledge_doc_limit, agent_limit, features, status, sort_order)
VALUES
    ('FREE', '免费版', 0, 0.00::numeric, 0.00::numeric, 'CNY', 200000::bigint,
     104857600::bigint, 3, 1,
     '{"push": false, "vision": true, "tts": false, "priority_queue": false, "byok": true, "export": true}'::jsonb,
     'ACTIVE', 10),
    ('PRO',  'Pro 版', 1, 39.00::numeric, 399.00::numeric, 'CNY', 5000000::bigint,
     2147483648::bigint, 50, 1,
     '{"push": false, "vision": true, "tts": true, "priority_queue": true, "byok": true, "export": true}'::jsonb,
     'ACTIVE', 20)
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 8. 计费规则
-- -----------------------------------------------------------------------------
-- 规则优先级：模型专属规则（model_id 非空）优先于兜底规则（model_id 为空），
-- 由 priority DESC 决定（ix_billing_rule_lookup）。
-- 【PENDING_CONFIRM】unit_price 为平台对用户计价的「元 / 单位」，须由财务确认。
-- V1 的计费单位是 token（FR-BILL-01），STT/TTS/STORAGE 规则先建但默认 DISABLED。
-- =============================================================================
-- 8.1 模型输入/输出（按模型，取 model_definition 的价格作为默认计费价）
INSERT INTO billing_rule (code, name, rule_type, model_id, unit, unit_price, currency, priority, status, remark)
SELECT 'br:' || m.code || ':input', m.display_name || ' 输入', 'MODEL_INPUT', m.id, 'TOKEN',
       m.input_price_per_1k / 1000::numeric, 'CNY', 100, 'ACTIVE',
       'PENDING_CONFIRM 由 model_definition.input_price_per_1k ÷ 1000 推导，财务复核后生效'
FROM model_definition m WHERE m.deleted_at IS NULL AND m.model_type = 'CHAT'
ON CONFLICT DO NOTHING;

INSERT INTO billing_rule (code, name, rule_type, model_id, unit, unit_price, currency, priority, status, remark)
SELECT 'br:' || m.code || ':output', m.display_name || ' 输出', 'MODEL_OUTPUT', m.id, 'TOKEN',
       m.output_price_per_1k / 1000::numeric, 'CNY', 100, 'ACTIVE',
       'PENDING_CONFIRM 由 model_definition.output_price_per_1k ÷ 1000 推导，财务复核后生效'
FROM model_definition m WHERE m.deleted_at IS NULL AND m.model_type = 'CHAT'
ON CONFLICT DO NOTHING;

-- 8.2 语音与存储（V1 默认关闭，V1.1 开启前必须确认供应商报价 —— TBD-02）
INSERT INTO billing_rule (code, name, rule_type, model_id, unit, unit_price, currency, priority, status, remark) VALUES
    ('br:stt:default',     '语音转写（按分钟）', 'STT',     NULL, 'MINUTE',   0.006000::numeric, 'CNY', 10, 'DISABLED', 'PENDING_CONFIRM 对应 TBD-02 ASR 选型未定'),
    ('br:tts:default',     '语音合成（按千字）', 'TTS',     NULL, 'CALL',     0.150000::numeric, 'CNY', 10, 'DISABLED', 'PENDING_CONFIRM 对应 TBD-02 TTS 选型未定'),
    ('br:storage:default', '附件存储（按 MB·天）','STORAGE', NULL, 'MB_DAY',  0.000100::numeric, 'CNY', 10, 'DISABLED', 'PENDING_CONFIRM 存储计价口径未经财务确认')
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 9. 积分/赠送规则
-- -----------------------------------------------------------------------------
-- 【PENDING_CONFIRM】SIGNUP 赠送额度的数值未在 PRD 中给定，此处为占位值。
-- =============================================================================
INSERT INTO credit_rule (code, name, trigger_event, amount, max_per_period, period, status, remark) VALUES
    ('cr:signup',     '注册赠送', 'SIGNUP',     500::bigint,  500::bigint,  'LIFETIME', 'ACTIVE',   'PENDING_CONFIRM 注册赠送 token 数待确认'),
    ('cr:first_chat', '首次对话', 'FIRST_CHAT', 200::bigint,  200::bigint,  'LIFETIME', 'ACTIVE',   'PENDING_CONFIRM 首次对话奖励待确认'),
    ('cr:invite',     '邀请好友', 'INVITE',     1000::bigint, 10000::bigint,'MONTHLY',  'DISABLED', 'V1 不做邀请功能，规则预置但关闭'),
    ('cr:compensation','人工补偿','COMPENSATION', 0::bigint,   NULL,         'LIFETIME','DISABLED', '由后台人工触发，amount 由操作人填写')
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 10. 系统配置（30 项，覆盖 FR-ADMIN-09 的 8 个分组）
-- -----------------------------------------------------------------------------
-- value_type ∈ STRING | NUMBER | BOOLEAN | JSON（ck_system_config_type 限定）
-- is_secret = TRUE 的项在后台只显示掩码，且不出现在任何导出（安全红线）。
-- 代码中不得硬编码下列阈值，一律经 ConfigService 读取（D-015）。
-- 【PENDING_CONFIRM】带该标记的项数值为占位默认值。
-- =============================================================================
INSERT INTO system_config (config_key, config_value, value_type, group_name, is_secret, editable, description) VALUES
    -- 10.1 额度
    ('quota.free_monthly_tokens',        '200000',   'NUMBER',  'quota',    FALSE, TRUE,  'PENDING_CONFIRM 免费版每月 token 额度'),
    ('quota.reset_day_of_month',         '1',        'NUMBER',  'quota',    FALSE, TRUE,  '月度额度重置日（1-28）'),
    ('quota.warn_ratio',                 '0.80',     'NUMBER',  'quota',    FALSE, TRUE,  '剩余额度低于该比例时向用户提示'),
    ('quota.byok_priority',              'true',     'BOOLEAN', 'quota',    FALSE, TRUE,  '双 Key 存在时优先使用用户 BYOK'),
    -- 10.2 记忆
    ('memory.auto_save_threshold',       '0.75',     'NUMBER',  'memory',   FALSE, TRUE,  'FR-MEM-03 自动保存置信度阈值'),
    ('memory.expire_days',               '180',      'NUMBER',  'memory',   FALSE, TRUE,  '长期记忆默认过期天数，0 表示不过期'),
    ('memory.max_count_free',            '200',      'NUMBER',  'memory',   FALSE, TRUE,  'PENDING_CONFIRM 免费版记忆条数上限'),
    ('memory.retrieval_top_k',           '6',        'NUMBER',  'memory',   FALSE, TRUE,  '检索注入的最大记忆条数'),
    -- 10.3 上下文
    ('context.default_message_limit',    '20',       'NUMBER',  'context',  FALSE, TRUE,  '默认携带的最近原始消息条数'),
    ('context.summary_trigger_messages', '30',       'NUMBER',  'context',  FALSE, TRUE,  '累计未摘要消息达到该值触发会话摘要'),
    ('context.media_budget_ratio',       '0.10',     'NUMBER',  'context',  FALSE, TRUE,  '媒体分析结果占上下文预算的比例'),
    -- 10.4 模型
    ('model.embedding_dimension',        '1536',     'NUMBER',  'model',    FALSE, FALSE, '向量维度，须与 halfvec(1536) 一致，改动需重新灌库'),
    ('model.stream_idle_timeout_sec',    '60',       'NUMBER',  'model',    FALSE, TRUE,  '流式响应无数据判定的空闲超时秒数'),
    ('model.max_context_utilization',    '0.80',     'NUMBER',  'model',    FALSE, TRUE,  '上下文占用超过该比例时开始裁剪低优先级区块'),
    -- 10.5 媒体与文件
    ('media.retention_days',             '30',       'NUMBER',  'media',    FALSE, TRUE,  'FR-MEDIA-07 媒体对象默认保留天数'),
    ('media.image_max_mb',               '10',       'NUMBER',  'media',    FALSE, TRUE,  '单张图片上传上限（MB）'),
    ('media.audio_max_minutes',          '10',       'NUMBER',  'media',    FALSE, TRUE,  '单段语音时长上限（分钟）'),
    ('media.cleanup_batch_size',         '200',      'NUMBER',  'media',    FALSE, TRUE,  '清理任务单批处理条数'),
    -- 10.6 知识库
    ('knowledge.max_docs_free',          '3',        'NUMBER',  'knowledge',FALSE, TRUE,  'PENDING_CONFIRM 免费版知识库文档数上限'),
    ('knowledge.chunk_size',             '800',      'NUMBER',  'knowledge',FALSE, TRUE,  '文档切片字符数'),
    ('knowledge.chunk_overlap',          '100',      'NUMBER',  'knowledge',FALSE, TRUE,  '切片重叠字符数'),
    ('knowledge.retrieval_top_k',        '5',        'NUMBER',  'knowledge',FALSE, TRUE,  '知识库检索召回条数'),
    -- 10.7 安全
    ('security.login_fail_limit',        '5',        'NUMBER',  'security', FALSE, TRUE,  'FR-AUTH-12 连续失败次数上限'),
    ('security.lock_minutes',            '15',       'NUMBER',  'security', FALSE, TRUE,  'FR-AUTH-12 锁定时长（分钟）'),
    ('security.access_token_ttl_minutes','30',       'NUMBER',  'security', FALSE, TRUE,  '访问令牌有效期'),
    ('security.refresh_token_ttl_days',  '30',       'NUMBER',  'security', FALSE, TRUE,  '刷新令牌有效期'),
    ('security.deletion_grace_days',     '7',        'NUMBER',  'security', FALSE, TRUE,  '账号注销冷静期天数'),
    -- 10.8 功能开关
    ('feature.push_enabled',             'false',    'BOOLEAN', 'feature',  FALSE, TRUE,  '推送开关（无 FCM/APNs 凭据时保持关闭，C3）'),
    ('feature.payment_enabled',          'false',    'BOOLEAN', 'feature',  FALSE, TRUE,  '真实支付开关（V1 未接支付，D-010）'),
    ('feature.channel_wechat_enabled',   'false',    'BOOLEAN', 'feature',  FALSE, TRUE,  '个人微信接入开关（V8 才做，V1 恒关闭）'),
    -- 10.9 数据保留期（D-041：注销后三张事实表脱敏保留，到期由 retention_sweep.sql 物理删除）
    ('data.retention_audit_days',        '1095',     'NUMBER',  'data',     FALSE, TRUE,  '审计日志脱敏后保留天数（1095 = 3 年）'),
    ('data.retention_usage_days',        '1095',     'NUMBER',  'data',     FALSE, TRUE,  '模型用量脱敏后保留天数（对账与成本核算依据）'),
    ('data.retention_quota_tx_days',     '1095',     'NUMBER',  'data',     FALSE, TRUE,  '额度流水脱敏后保留天数（账目事实）'),
    ('data.retention_batch_size',        '5000',     'NUMBER',  'data',     FALSE, TRUE,  '保留期清理每批删除行数（避免长事务与 WAL 暴涨）')
ON CONFLICT DO NOTHING;


-- =============================================================================
-- 11. 渠道能力表
-- -----------------------------------------------------------------------------
-- V1 不做任何外部渠道（个人微信/小程序/Web 聊天端），因此 channel_capability
-- 保持为空表。此处仅写一行迁移说明，不放业务数据。
-- 依据：PRD §3 范围边界（预留不做）+ ARCHITECTURE §14（channel_capability 恒为空）
-- =============================================================================
-- （无 INSERT）


COMMIT;

-- =============================================================================
-- 初始化数据自检（执行后人工核对，不参与事务）
-- -----------------------------------------------------------------------------
-- SELECT 'role', count(*) FROM role
-- UNION ALL SELECT 'permission', count(*) FROM permission
-- UNION ALL SELECT 'role_permission', count(*) FROM role_permission
-- UNION ALL SELECT 'model_provider', count(*) FROM model_provider
-- UNION ALL SELECT 'model_definition', count(*) FROM model_definition
-- UNION ALL SELECT 'model_capability', count(*) FROM model_capability
-- UNION ALL SELECT 'subscription_plan', count(*) FROM subscription_plan
-- UNION ALL SELECT 'billing_rule', count(*) FROM billing_rule
-- UNION ALL SELECT 'credit_rule', count(*) FROM credit_rule
-- UNION ALL SELECT 'system_config', count(*) FROM system_config
-- UNION ALL SELECT 'channel_capability', count(*) FROM channel_capability;
--
-- 期望：role 6 / permission 21 / role_permission 68 / model_provider 3 /
--       model_definition 5 / model_capability 18 / subscription_plan 2 /
--       billing_rule 11 / credit_rule 4 / system_config 30 / channel_capability 0
--       其中 role_permission 68 = SUPER_ADMIN 21 + PLATFORM_ADMIN 16 +
--       OPERATOR 8 + FINANCE 7 + SUPPORT 4 + AUDITOR 12
-- =============================================================================
