"""阶段 4 DTO 单一事实源（JSON Schema 片段）。

字段 DSL：
    F(name, type, desc, req=True, enum=[...], fmt=None, min=None, max=None,
      items="Type", ref="Type", example=None, nullable=False)

type 取值：string / int32 / int64 / number / boolean / object / array / any
- items 用于 array 的元素类型（基础类型名或 ref 名）
- ref 用于 object 引用（生成 $ref: #/components/schemas/<ref>）

所有字段说明里出现的单位、默认值、枚举都与 `docs/03-database/DATA_DICTIONARY.md` 对齐；
接口 DTO **不等于** 表结构：Entity 不出 controller（AGENTS §6），故这里只暴露必要字段。
"""


class F:
    __slots__ = ("name", "type", "desc", "req", "enum", "fmt", "min", "max",
                 "items", "ref", "example", "nullable")

    def __init__(self, name, type, desc, req=True, enum=None, fmt=None,
                 min=None, max=None, items=None, ref=None, example=None,
                 nullable=False):
        self.name = name
        self.type = type
        self.desc = desc
        self.req = req
        self.enum = enum
        self.fmt = fmt
        self.min = min
        self.max = max
        self.items = items
        self.ref = ref
        self.example = example
        self.nullable = nullable


def O(name, desc, fields, extra=None):
    """对象 schema。fields 里 req=True 的进入 required。

    extra 里的 doc_only=True 表示「只写进 API_SPEC 的数据模型章节，不作为
    OpenAPI component 输出」——用于 SSE 事件、通用包装这类不适合当 schema
    引用的结构，避免它们变成无人引用的 component。
    """
    return {"kind": "object", "name": name, "desc": desc, "fields": fields,
            "extra": extra or {}}


def ENUM(name, desc, values):
    return {"kind": "enum", "name": name, "desc": desc,
            "values": [(v, d) for v, d in values]}


# --------------------------------------------------------------------------- #
# 枚举（与迁移文件 CHECK 约束一一对应，见 DATA_DICTIONARY）
# --------------------------------------------------------------------------- #

SCHEMAS = []


def add(s):
    SCHEMAS.append(s)
    return s


add(ENUM("UserStatus", "用户状态（app_user.status）", [
    ("ACTIVE", "正常"), ("LOCKED", "锁定（连续登录失败）"),
    ("DISABLED", "已封禁"), ("PENDING_DELETION", "注销冷静期中"),
]))
add(ENUM("ThemeMode", "主题模式（user_setting.theme_mode）", [
    ("SYSTEM", "跟随系统"), ("LIGHT", "浅色"), ("DARK", "深色"),
]))
add(ENUM("PartType", "消息分段类型（message_part.part_type）", [
    ("TEXT", "文本"), ("IMAGE", "图片"), ("AUDIO", "音频"),
    ("FILE", "文件"), ("CITATION", "引用片段"),
]))
add(ENUM("ContentFormat", "正文格式（message.content_format）", [
    ("MARKDOWN", "Markdown"), ("PLAIN", "纯文本"),
]))
add(ENUM("ModelType", "模型类型（model_definition.model_type）", [
    ("CHAT", "对话"), ("EMBEDDING", "向量化"), ("ASR", "语音识别"),
    ("TTS", "语音合成"), ("IMAGE", "图像理解"),
]))
add(ENUM("CapabilityLevel", "能力支持程度（model_capability.level）", [
    ("FULL", "完全支持"), ("PARTIAL", "部分支持"), ("NONE", "不支持"),
]))
add(ENUM("ApiKeyStatus", "用户 API Key 状态（user_api_key.status）", [
    ("UNVERIFIED", "未验证"), ("VERIFIED", "已验证"), ("INVALID", "已失效"),
]))
add(ENUM("BillingCycle", "计费周期（subscription.billing_cycle）", [
    ("MONTHLY", "按月"), ("YEARLY", "按年"),
]))
add(ENUM("ProviderProtocol", "供应商协议（model_provider.protocol）", [
    ("OPENAI", "OpenAI 兼容"), ("ANTHROPIC", "Anthropic"),
    ("GEMINI", "Gemini"), ("CUSTOM", "自定义"),
]))
add(ENUM("AuthType", "上游鉴权方式（model_provider.auth_type）", [
    ("BEARER", "Authorization: Bearer"), ("HEADER", "自定义 Header"),
    ("QUERY", "查询参数"),
]))
add(ENUM("ProviderStatus", "供应商状态（model_provider.status）", [
    ("ACTIVE", "启用"), ("DISABLED", "停用"),
]))
add(ENUM("ModelStatus", "模型状态（model_definition.status）", [
    ("ACTIVE", "上架"), ("DISABLED", "下架"), ("DEPRECATED", "已废弃"),
]))
add(ENUM("SpaceStatus", "知识空间状态（knowledge_space.status）", [
    ("ACTIVE", "可用"), ("DISABLED", "停用"),
]))
add(ENUM("DeletionTaskStatus", "记忆删除任务状态（memory_deletion_task.status）", [
    ("PENDING", "待执行"), ("RUNNING", "执行中"), ("SUCCEEDED", "成功"),
    ("FAILED", "失败"), ("CANCELLED", "已取消"),
]))
add(ENUM("DeletionTaskScope", "记忆删除粒度（memory_deletion_task.scope_type）", [
    ("SINGLE_MEMORY", "单条记忆"), ("MESSAGE_RANGE", "消息区间"),
    ("FULL_ACCOUNT", "整个账号"),
]))
add(ENUM("AnalysisType", "图片分析类型（media_analysis.analysis_type）", [
    ("DESCRIBE", "描述画面"), ("OCR", "文字识别"), ("QA", "按提问回答"),
]))
add(ENUM("SpeechStatus", "语音生成状态（speech_generation.status）", [
    ("QUEUED", "排队中"), ("PROCESSING", "合成中"),
    ("READY", "可播放"), ("FAILED", "失败"),
]))
add(ENUM("CallStatus", "单次上游调用结果（media_analysis / audio_transcript）", [
    ("SUCCESS", "成功"), ("FAILED", "失败"),
]))
add(ENUM("PersonaChangeType", "人格版本变更来源（agent_persona_version.change_type）", [
    ("GUIDED", "引导式生成"), ("MANUAL_EDIT", "用户编辑"),
    ("REGENERATE", "重新生成"), ("ROLLBACK", "回滚"),
]))
add(ENUM("MessageRole", "消息角色（message.role）", [
    ("USER", "用户"), ("ASSISTANT", "助手"), ("SYSTEM", "系统"), ("TOOL", "工具结果"),
]))
add(ENUM("MessageStatus", "消息状态（message.status）", [
    ("PENDING", "已落库待生成"), ("STREAMING", "生成中"), ("COMPLETED", "完成"),
    ("FAILED", "失败"), ("CANCELLED", "已取消"),
]))
add(ENUM("AgentStatus", "Agent 状态（agent.status）", [
    ("ACTIVE", "可用"), ("ARCHIVED", "已归档（禁止对话，可恢复）"), ("DELETED", "已删除"),
]))
add(ENUM("ConversationStatus", "会话状态（conversation.status）", [
    ("ACTIVE", "活跃"), ("ARCHIVED", "已归档"), ("DELETED", "已删除"),
]))
add(ENUM("MemoryType", "记忆类型（agent_memory.memory_type）", [
    ("BASIC_PROFILE", "基本资料"), ("PREFERENCE", "偏好"), ("IMPORTANT_FACT", "重要事实"),
    ("RELATIONSHIP", "关系"), ("GOAL", "目标"), ("HABIT", "习惯"),
    ("BOUNDARY", "边界/禁忌"), ("EVENT", "事件"),
]))
add(ENUM("FactStatus", "记忆事实状态（agent_memory.fact_status）", [
    ("ACTIVE", "当前有效"), ("SUPERSEDED", "被新值取代"), ("EXPIRED", "已过期"),
    ("DELETED", "已删除"),
]))
add(ENUM("ConfirmationStatus", "记忆确认状态（agent_memory.confirmation_status）", [
    ("AUTO_SAVED", "自动保存"), ("PENDING_CONFIRM", "待确认（不注入 Prompt）"),
    ("CONFIRMED", "已确认"), ("REJECTED", "已拒绝"),
]))
add(ENUM("MemorySourceType", "记忆来源（agent_memory.source_type）", [
    ("MESSAGE", "对话提取"), ("MANUAL", "用户手填"), ("IMPORT", "导入"), ("SYSTEM", "系统生成"),
]))
add(ENUM("MemoryLayer", "记忆层次（agent_memory.layer_type）", [
    ("WORKING", "工作记忆"), ("DAILY", "短期"), ("LONG_TERM", "长期"), ("CORE", "核心事实"),
]))
add(ENUM("ConflictType", "冲突类型（memory_conflict.conflict_type）", [
    ("VALUE_DIFF", "值不同"), ("NEGATION", "否定"), ("TEMPORAL_CHANGE", "时态变化"),
    ("DUPLICATE", "重复"),
]))
add(ENUM("ConflictResolution", "冲突裁决（memory_conflict.resolution）", [
    ("PENDING", "待决"), ("KEEP_EXISTING", "保留既有"), ("TAKE_INCOMING", "采用新值"),
    ("MERGE", "合并"), ("USER_DECIDED", "用户裁决"),
]))
add(ENUM("MediaType", "媒体类型（media_asset.media_type）", [
    ("IMAGE", "图片"), ("AUDIO", "音频"), ("FILE", "通用文件"),
]))
add(ENUM("MediaStatus", "媒体状态（media_asset.status）", [
    ("PENDING", "待上传"), ("UPLOADING", "上传中"), ("READY", "可用"),
    ("FAILED", "失败"), ("DELETED", "已删除"),
]))
add(ENUM("DocumentStatus", "文档状态（knowledge_document.status）", [
    ("UPLOADING", "上传中"), ("PENDING_PARSE", "待解析"), ("PARSING", "解析中"),
    ("INDEXING", "向量化中"), ("READY", "可检索"), ("PARSE_FAILED", "解析失败"),
    ("INDEX_FAILED", "向量化失败"), ("DELETED", "已删除"),
]))
add(ENUM("ModelPurpose", "模型用途（agent_model_config.purpose）", [
    ("CHAT", "对话"), ("EMBEDDING", "向量化"), ("SUMMARY", "摘要"),
    ("MEMORY_EXTRACT", "记忆提取"), ("ASR", "语音转写"), ("TTS", "语音合成"),
]))
add(ENUM("CredentialMode", "凭证模式（agent_model_config.credential_mode）", [
    ("PLATFORM", "平台额度"), ("BYOK", "用户自带 Key"),
]))
add(ENUM("QuotaType", "额度类型（quota_account.quota_type）", [
    ("TOKEN", "模型 Token"), ("STORAGE", "存储"), ("CALL", "调用次数"),
]))
add(ENUM("TransactionType", "额度流水类型（quota_transaction.tx_type）", [
    ("GRANT", "发放"), ("RESERVE", "预扣"), ("SETTLE", "结算"), ("RELEASE", "释放"),
    ("REFUND", "退款"), ("EXPIRE", "过期"), ("ADMIN_ADJUST", "后台调整"),
]))
add(ENUM("SubscriptionStatus", "订阅状态（subscription.status）", [
    ("ACTIVE", "生效"), ("PAST_DUE", "欠费"), ("CANCELLED", "已取消"), ("EXPIRED", "已到期"),
]))
add(ENUM("Platform", "设备平台（user_device.platform）", [
    ("ANDROID", "Android"), ("IOS", "iOS"), ("WEB", "Web"), ("DESKTOP", "桌面端"),
]))
add(ENUM("JobStatus", "异步任务状态（async_job.status）", [
    ("PENDING", "排队中"), ("RUNNING", "执行中"), ("SUCCESS", "成功"),
    ("FAILED", "失败（可重试）"), ("DEAD", "重试耗尽"), ("CANCELLED", "已取消"),
]))
add(ENUM("DeletionStatus", "数据删除申请状态（data_deletion_request.status）", [
    ("COOLING", "冷静期"), ("RUNNING", "执行中"), ("SUCCEEDED", "已完成"),
    ("FAILED", "失败"), ("CANCELLED", "已撤销"),
]))
add(ENUM("DeletionScope", "删除粒度（data_deletion_request.scope_type）", [
    ("ACCOUNT", "账号全量"), ("CONVERSATION", "会话"), ("MEMORY", "记忆"),
    ("MEMORY_RANGE", "消息区间记忆"),
]))

# --------------------------------------------------------------------------- #
# 公共包装
# --------------------------------------------------------------------------- #
add(O("ApiResponse", "统一响应包装。所有 JSON 接口（SSE 除外）都返回此结构", [
    F("code", "string", "业务码，'0' 表示成功；非 0 见 ERROR_CODES.md", example="0"),
    F("message", "string", "面向用户的提示文案（中文）", example="成功"),
    F("data", "any", "业务数据；失败时为 null 或校验明细", req=False, nullable=True),
    F("requestId", "string", "请求追踪 ID（MDC），与响应头 X-Request-Id 一致", example="9f1c2a7e4b8d"),
    F("timestamp", "int64", "服务端时间戳（毫秒，UTC）", example=1764740000000),
], extra={"doc_only": True}))

add(O("CursorPage", "游标分页包装（不返回总数）", [
    F("items", "array", "当前页数据", items="any"),
    F("nextCursor", "string", "下一页游标；null 表示已到末页", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多（不计算 total，避免 COUNT(*)）"),
], extra={"doc_only": True}))

add(O("FieldError", "字段级校验错误", [
    F("field", "string", "字段路径，如 'email' / 'items[0].amount'"),
    F("message", "string", "该字段的错误原因"),
], extra={"doc_only": True}))

add(O("ValidationDetail", "INVALID_PARAM 的 data 结构", [
    F("fieldErrors", "array", "字段错误列表", items="FieldError", req=False),
], extra={"doc_only": True}))

add(O("RetryHint", "RATE_LIMITED / 熔断的 data 结构", [
    F("retryAfterSeconds", "int32", "建议重试间隔（秒），与 Retry-After 头一致"),
    F("scope", "string", "限流维度：IP / USER / DEVICE / ADMIN / GLOBAL", req=False),
], extra={"doc_only": True}))

# --------------------------------------------------------------------------- #
# 1. 认证
# --------------------------------------------------------------------------- #
add(O("RegisterRequest", "注册请求", [
    F("email", "string", "邮箱；服务端存 email_normalized（小写去空格）", fmt="email", max=255),
    F("password", "string", "密码：≥10 位且同时含字母与数字", min=10, max=128, fmt="password"),
    F("displayName", "string", "显示名，1~32 字符", min=1, max=32),
    F("deviceName", "string", "设备名（可选，注册后不自动登录）", req=False, max=64),
    F("platform", "string", "设备平台（可选）", req=False, enum=["ANDROID", "IOS", "WEB", "DESKTOP"]),
]))
add(O("RegisterResponse", "注册结果。**不签发 token**，需先验证邮箱再登录", [
    F("userId", "int64", "新用户 ID"),
    F("tenantId", "int64", "自动创建的个人租户 ID"),
    F("needEmailVerify", "boolean", "是否需邮箱验证（V1 恒 true）"),
    F("verifyExpiresIn", "int32", "验证码有效期（秒），默认 600"),
]))
add(O("VerifyEmailRequest", "邮箱验证请求", [
    F("email", "string", "邮箱", fmt="email"),
    F("code", "string", "6 位数字验证码", min=6, max=6),
]))
add(O("ResendVerificationRequest", "重发验证邮件请求", [
    F("email", "string", "邮箱", fmt="email"),
]))
add(O("LoginRequest", "登录请求", [
    F("email", "string", "邮箱", fmt="email"),
    F("password", "string", "密码", fmt="password"),
    F("deviceName", "string", "设备名，用于会话列表展示", max=64, req=False),
    F("platform", "string", "设备平台", enum=["ANDROID", "IOS", "WEB", "DESKTOP"], req=False),
    F("deviceId", "string", "设备指纹；同一 deviceId 重复登录会复用设备记录", max=64, req=False),
]))
add(O("TokenPair", "令牌对", [
    F("accessToken", "string", "JWT，aud=USER，有效期 900s"),
    F("refreshToken", "string", "不透明串（非 JWT），有效期 30 天；服务端只存 SHA-256"),
    F("expiresIn", "int32", "accessToken 有效期（秒）", example=900),
    F("tokenType", "string", "固定 'Bearer'", example="Bearer"),
]))
add(O("LoginResponse", "登录结果", [
    F("accessToken", "string", "JWT，aud=USER，有效期 900s"),
    F("refreshToken", "string", "不透明串，有效期 30 天"),
    F("expiresIn", "int32", "accessToken 有效期（秒）", example=900),
    F("tokenType", "string", "固定 'Bearer'"),
    F("user", "object", "当前用户简要信息", ref="UserBrief"),
    F("agent", "object", "默认 Agent（若已创建，客户端可直接进对话）", ref="AgentBrief", req=False, nullable=True),
]))
add(O("UserBrief", "用户简要信息", [
    F("id", "int64", "用户 ID"),
    F("tenantId", "int64", "租户 ID"),
    F("email", "string", "邮箱（已按权限脱敏时为 a***@b.com）"),
    F("displayName", "string", "显示名"),
    F("status", "string", "账号状态", enum=["ACTIVE", "LOCKED", "DISABLED", "PENDING_DELETION"]),
    F("emailVerified", "boolean", "邮箱是否已验证"),
    F("avatarUrl", "string", "头像访问 URL（短期签名）", req=False, nullable=True),
]))
add(O("RefreshRequest", "刷新令牌请求", [
    F("refreshToken", "string", "上一次签发的 refresh token"),
    F("deviceId", "string", "设备指纹；与签发时不一致会被拒", max=64),
]))
add(O("LogoutRequest", "登出请求", [
    F("refreshToken", "string", "要吊销的 refresh token", req=False),
    F("allDevices", "boolean", "true 则吊销该用户全部会话（SQ：安全事件后强制下线）", req=False),
]))
add(O("ForgotPasswordRequest", "找回密码——请求验证码", [
    F("email", "string", "邮箱", fmt="email"),
]))
add(O("ResetPasswordRequest", "找回密码——重置", [
    F("token", "string", "邮件中的重置 token"),
    F("newPassword", "string", "新密码：≥10 位且含字母与数字", min=10, max=128, fmt="password"),
]))
add(O("ChangePasswordRequest", "修改密码", [
    F("oldPassword", "string", "当前密码", fmt="password"),
    F("newPassword", "string", "新密码：≥10 位且含字母与数字", min=10, max=128, fmt="password"),
]))
add(O("SessionDto", "登录会话（user_session）", [
    F("id", "int64", "会话 ID"),
    F("deviceId", "string", "设备指纹"),
    F("deviceName", "string", "设备名", req=False, nullable=True),
    F("platform", "string", "平台", enum=["ANDROID", "IOS", "WEB", "DESKTOP"], req=False),
    F("ipAddress", "string", "登录 IP（脱敏展示）", req=False),
    F("issuedAt", "string", "签发时间", fmt="date-time"),
    F("lastActiveAt", "string", "最后活跃时间", fmt="date-time", req=False),
    F("current", "boolean", "是否为本次请求所用会话"),
]))
add(O("SessionList", "会话列表", [
    F("items", "array", "会话", items="SessionDto"),
]))

# --------------------------------------------------------------------------- #
# 2. 资料与设置
# --------------------------------------------------------------------------- #
add(O("MeResponse", "当前用户完整资料（GET /me）", [
    F("user", "object", "账号", ref="UserBrief"),
    F("profile", "object", "资料", ref="UserProfileDto"),
    F("settings", "object", "设置", ref="UserSettingDto"),
    F("quota", "object", "额度摘要（首页展示用）", ref="QuotaSummaryDto", req=False),
    F("subscription", "object", "当前订阅", ref="SubscriptionDto", req=False, nullable=True),
]))
add(O("UserProfileDto", "用户资料（user_profile）", [
    F("nickname", "string", "昵称", req=False, nullable=True),
    F("preferredName", "string", "希望被称呼的名字（注入 Prompt 时优先用它）", req=False, nullable=True),
    F("avatarUrl", "string", "头像访问 URL（短期签名）", req=False, nullable=True),
    F("bio", "string", "一句话简介", req=False, nullable=True),
    F("occupation", "string", "职业", req=False, nullable=True),
    F("timezone", "string", "时区，默认 Asia/Shanghai", example="Asia/Shanghai"),
    F("locale", "string", "语言，默认 zh-CN", example="zh-CN"),
]))
add(O("UserProfileUpdateRequest", "更新资料（只传要改的字段）", [
    F("nickname", "string", "昵称，≤32", max=32, req=False, nullable=True),
    F("preferredName", "string", "希望被称呼的名字，≤32", max=32, req=False, nullable=True),
    F("avatarMediaId", "int64", "头像媒体 ID（须先完成上传）", req=False, nullable=True),
    F("bio", "string", "简介，≤200", max=200, req=False, nullable=True),
    F("occupation", "string", "职业，≤64", max=64, req=False, nullable=True),
    F("timezone", "string", "IANA 时区名", req=False),
    F("locale", "string", "语言标签", req=False),
]))
add(O("UserSettingDto", "用户设置（user_setting）", [
    F("themeMode", "string", "主题", enum=["SYSTEM", "LIGHT", "DARK"]),
    F("fontScale", "number", "字号缩放，0.85~1.50，默认 1.00"),
    F("language", "string", "界面语言，默认 zh-CN"),
    F("notificationEnabled", "boolean", "总通知开关"),
    F("streamEnabled", "boolean", "是否使用流式输出（关闭则等完整回复）"),
    F("autoPlayTts", "boolean", "回复后自动播放语音"),
    F("memoryAutoSave", "boolean", "是否允许自动保存低风险偏好"),
    F("memoryConfirmThreshold", "number", "自动保存的置信度阈值，默认 0.750"),
    F("contextMessageLimit", "int32", "注入上下文的最近消息条数，默认 20，上限 100"),
    F("defaultModelId", "int64", "默认模型 ID", req=False, nullable=True),
]))
add(O("UserSettingUpdateRequest", "更新设置（只传要改的字段）", [
    F("themeMode", "string", "主题", enum=["SYSTEM", "LIGHT", "DARK"], req=False),
    F("fontScale", "number", "字号缩放 0.85~1.50", req=False),
    F("language", "string", "界面语言", req=False),
    F("notificationEnabled", "boolean", "总通知开关", req=False),
    F("streamEnabled", "boolean", "是否流式输出", req=False),
    F("autoPlayTts", "boolean", "自动播放语音", req=False),
    F("memoryAutoSave", "boolean", "允许自动保存", req=False),
    F("memoryConfirmThreshold", "number", "0.500~1.000", req=False),
    F("contextMessageLimit", "int32", "1~100", req=False),
    F("defaultModelId", "int64", "默认模型", req=False, nullable=True),
]))

# --------------------------------------------------------------------------- #
# 3. 设备
# --------------------------------------------------------------------------- #
add(O("DeviceRegisterRequest", "注册/更新设备", [
    F("deviceId", "string", "设备指纹（客户端生成并持久化），≤64", min=8, max=64),
    F("platform", "string", "平台", enum=["ANDROID", "IOS", "WEB", "DESKTOP"]),
    F("deviceModel", "string", "机型，≤64", req=False, max=64),
    F("osVersion", "string", "系统版本，≤32", req=False, max=32),
    F("appVersion", "string", "App 版本，≤32", req=False, max=32),
    F("pushToken", "string", "推送 token（可选）", req=False, max=512),
]))
add(O("DeviceDto", "设备（user_device）", [
    F("id", "int64", "设备记录 ID"),
    F("deviceId", "string", "设备指纹"),
    F("platform", "string", "平台", enum=["ANDROID", "IOS", "WEB", "DESKTOP"]),
    F("deviceModel", "string", "机型", req=False, nullable=True),
    F("osVersion", "string", "系统版本", req=False, nullable=True),
    F("appVersion", "string", "App 版本", req=False, nullable=True),
    F("lastActiveAt", "string", "最后活跃", fmt="date-time", req=False),
    F("current", "boolean", "是否为当前设备"),
    F("revoked", "boolean", "是否已吊销"),
]))
add(O("DeviceList", "设备列表", [
    F("items", "array", "设备", items="DeviceDto"),
]))

# --------------------------------------------------------------------------- #
# 4. Agent
# --------------------------------------------------------------------------- #
add(O("AgentBrief", "Agent 简要信息", [
    F("id", "int64", "Agent ID"),
    F("name", "string", "名字"),
    F("avatarUrl", "string", "头像 URL", req=False, nullable=True),
    F("status", "string", "状态", ref="AgentStatus"),
]))
add(O("AgentDto", "Agent（agent）", [
    F("id", "int64", "Agent ID"),
    F("name", "string", "名字，1~32"),
    F("avatarUrl", "string", "头像 URL", req=False, nullable=True),
    F("shortIntro", "string", "一句话介绍（由人格生成），≤200", req=False, nullable=True),
    F("status", "string", "状态", ref="AgentStatus"),
    F("isDefault", "boolean", "是否默认 Agent"),
    F("totalMessages", "int64", "累计消息数"),
    F("lastActiveAt", "string", "最后活跃", fmt="date-time", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("modelCode", "string", "当前对话模型 code", req=False),
    F("personaVersion", "int32", "当前人格版本号", req=False),
]))
add(O("AgentCreateRequest", "创建 Agent。V1 受套餐 agent_limit=1 限制", [
    F("name", "string", "名字，1~32 字符", min=1, max=32),
    F("identityText", "string", "身份设定（人格核心），≤2000", max=2000, req=False),
    F("personalityTraits", "array", "性格标签，最多 8 个", items="string", req=False),
    F("greetingText", "string", "开场白，≤500", max=500, req=False),
    F("avatarMediaId", "int64", "头像媒体 ID", req=False),
]))
add(O("AgentUpdateRequest", "更新 Agent（只传要改的字段）", [
    F("name", "string", "名字，1~32", min=1, max=32, req=False),
    F("avatarMediaId", "int64", "头像媒体 ID", req=False, nullable=True),
    F("shortIntro", "string", "一句话介绍，≤200", max=200, req=False, nullable=True),
]))
add(O("AgentList", "Agent 列表（个人租户最多 1 个，仍用分页结构以兼容组织租户）", [
    F("items", "array", "Agent", items="AgentDto"),
    F("hasMore", "boolean", "是否还有更多"),
]))
add(O("AgentSettingDto", "Agent 运行参数（agent_setting）。7 个可调项各自有取值域，越界返回 1001", [
    F("agentId", "int64", "Agent ID"),
    F("temperature", "number", "温度，0.00~2.00，默认 0.70；影响回复随机性",
      min=0, max=2, example=0.7),
    F("maxOutputTokens", "int32", "单次回复最大 token，64~32768，默认 2048",
      min=64, max=32768, example=2048),
    F("historyMessageLimit", "int32", "带入上下文的历史消息条数，1~200，默认 20",
      min=1, max=200, example=20),
    F("memoryEnabled", "boolean", "是否注入长期记忆"),
    F("knowledgeEnabled", "boolean", "是否检索专属知识库"),
    F("autoTtsEnabled", "boolean", "回复后是否自动语音播报（依赖 TTS 可用）"),
    F("extraPrompt", "string", "附加系统提示词，≤2000；为空表示不追加",
      req=False, nullable=True, max=2000),
    F("updatedAt", "string", "更新时间", fmt="date-time"),
]))
add(O("AgentSettingUpdateRequest", "更新 Agent 运行参数（只传要改的字段）", [
    F("temperature", "number", "温度，0.00~2.00", min=0, max=2, req=False),
    F("maxOutputTokens", "int32", "单次回复最大 token，64~32768", min=64, max=32768, req=False),
    F("historyMessageLimit", "int32", "历史消息条数，1~200", min=1, max=200, req=False),
    F("memoryEnabled", "boolean", "是否注入长期记忆", req=False),
    F("knowledgeEnabled", "boolean", "是否检索专属知识库", req=False),
    F("autoTtsEnabled", "boolean", "是否自动语音播报", req=False),
    F("extraPrompt", "string", "附加系统提示词，≤2000；显式传 null 表示清空",
      req=False, nullable=True, max=2000),
]))

# --------------------------------------------------------------------------- #
# 5. 人格
# --------------------------------------------------------------------------- #
add(O("PersonaDto", "Agent 人格（agent_persona 当前版本）", [
    F("agentId", "int64", "Agent ID"),
    F("versionNo", "int32", "版本号，从 1 开始"),
    F("identityText", "string", "身份设定", req=False, nullable=True),
    F("personalityTraits", "array", "性格标签", items="string", req=False),
    F("backgroundStory", "string", "背景故事", req=False, nullable=True),
    F("speakingStyle", "string", "说话风格", req=False, nullable=True),
    F("behaviorRules", "array", "行为规则/禁忌", items="string", req=False),
    F("greetingText", "string", "开场白", req=False, nullable=True),
    F("isUserEdited", "boolean", "是否被用户手动编辑过"),
    F("updatedAt", "string", "更新时间", fmt="date-time"),
]))
add(O("PersonaUpdateRequest", "保存人格（生成新版本，不覆盖历史）", [
    F("versionNo", "int32", "客户端持有的当前版本号；不一致返回 1204", req=False),
    F("identityText", "string", "身份设定，≤2000", max=2000, req=False, nullable=True),
    F("personalityTraits", "array", "性格标签，≤8 个", items="string", req=False),
    F("backgroundStory", "string", "背景故事，≤4000", max=4000, req=False, nullable=True),
    F("speakingStyle", "string", "说话风格，≤1000", max=1000, req=False, nullable=True),
    F("behaviorRules", "array", "行为规则，≤20 条", items="string", req=False),
    F("greetingText", "string", "开场白，≤500", max=500, req=False, nullable=True),
]))
add(O("PersonaGenerateRequest", "引导式人格生成的问卷答案。**无 Agent 依赖**，纯计算", [
    F("answers", "array", "问卷答案（问题键 → 用户回答），至少 1 条", items="PersonaAnswer"),
    F("styleHint", "string", "额外风格提示（如「温柔一点」「说话简短」），≤200", max=200, req=False),
    F("modelCode", "string", "指定生成模型（不传用平台默认）", req=False),
]))
add(O("PersonaAnswer", "单条问卷答案", [
    F("questionKey", "string", "问题键，如 name / relation / tone"),
    F("answer", "string", "用户回答，≤500", max=500),
]))
add(O("PersonaVersionDto", "人格历史版本（agent_persona_version）", [
    F("versionNo", "int32", "版本号"),
    F("changeType", "string", "变更来源", enum=["GUIDED", "MANUAL_EDIT", "REGENERATE", "ROLLBACK"]),
    F("changedBy", "int64", "操作人 ID（系统生成为空）", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("snapshot", "object", "该版本的完整快照", req=False),
]))
add(O("PersonaVersionList", "人格版本列表（游标分页，倒序）", [
    F("items", "array", "版本", items="PersonaVersionDto"),
    F("nextCursor", "string", "下一页游标", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))

# --------------------------------------------------------------------------- #
# 6. 成长
# --------------------------------------------------------------------------- #
add(O("GrowthDto", "Agent 成长档案（agent_growth_profile）。**无等级/经验/亲密度**（C6）", [
    F("agentId", "int64", "Agent ID"),
    F("interactionCount", "int64", "累计互动轮次"),
    F("memoryCount", "int64", "结构化记忆条数"),
    F("knowledgeDocCount", "int64", "知识库文档数"),
    F("familiarTopics", "array", "熟悉的话题标签（最多 10 个）", items="string"),
    F("growthSummary", "string", "成长摘要（自然语言，非评分）", req=False, nullable=True),
    F("lastUpdatedAt", "string", "最后更新时间", fmt="date-time"),
]))

# --------------------------------------------------------------------------- #
# 7. 对话
# --------------------------------------------------------------------------- #
add(O("ConversationDto", "会话（conversation）", [
    F("id", "int64", "会话 ID"),
    F("agentId", "int64", "所属 Agent"),
    F("title", "string", "标题，默认「新对话」，首条消息后异步生成"),
    F("messageCount", "int32", "消息条数"),
    F("lastSeq", "int32", "当前最大消息序号"),
    F("lastMessageAt", "string", "最后消息时间（游标排序键）", fmt="date-time", req=False, nullable=True),
    F("lastMessagePreview", "string", "最后一条消息摘要，≤80 字", req=False, nullable=True),
    F("status", "string", "状态", ref="ConversationStatus"),
    F("archivedAt", "string", "归档时间", fmt="date-time", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("ConversationCreateRequest", "新建会话", [
    F("agentId", "int64", "所属 Agent"),
    F("title", "string", "标题（不传则用「新对话」）", max=100, req=False),
]))
add(O("ConversationUpdateRequest", "更新会话（重命名/取消归档）", [
    F("title", "string", "标题，1~100", min=1, max=100, req=False),
    F("status", "string", "仅允许 ACTIVE（用于取消归档）", enum=["ACTIVE"], req=False),
]))
add(O("ConversationList", "会话列表（游标分页，按 lastMessageAt DESC, id DESC）", [
    F("items", "array", "会话", items="ConversationDto"),
    F("nextCursor", "string", "下一页游标，格式 `{lastMessageAtMs}_{id}`", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))

# --------------------------------------------------------------------------- #
# 8. 消息
# --------------------------------------------------------------------------- #
add(O("MessagePartDto", "消息分段（message_part）", [
    F("partIndex", "int32", "段序号，从 0 开始"),
    F("partType", "string", "段类型", enum=["TEXT", "IMAGE", "AUDIO", "FILE", "CITATION"]),
    F("text", "string", "文本内容（partType=TEXT/CITATION 时有值）", req=False, nullable=True),
    F("mediaId", "int64", "媒体 ID（partType=IMAGE/AUDIO/FILE 时有值）", req=False, nullable=True),
    F("mediaUrl", "string", "媒体访问 URL（短期签名）", req=False, nullable=True),
    F("metadata", "object", "附加元数据（如引用来源、页码）", req=False),
]))
add(O("MessageDto", "消息（message + parts）", [
    F("id", "int64", "消息 ID"),
    F("conversationId", "int64", "会话 ID"),
    F("seq", "int32", "会话内序号，严格递增"),
    F("role", "string", "角色", enum=["USER", "ASSISTANT", "SYSTEM", "TOOL"]),
    F("status", "string", "状态", enum=["PENDING", "STREAMING", "COMPLETED", "FAILED", "CANCELLED"]),
    F("content", "string", "完整文本（parts 的纯文本拼接，便于客户端直接渲染）", req=False, nullable=True),
    F("contentFormat", "string", "格式", enum=["MARKDOWN", "PLAIN"], req=False),
    F("parts", "array", "分段", items="MessagePartDto", req=False),
    F("modelCode", "string", "生成该消息的模型 code", req=False, nullable=True),
    F("promptTokens", "int32", "输入 token", req=False, nullable=True),
    F("completionTokens", "int32", "输出 token", req=False, nullable=True),
    F("latencyMs", "int32", "端到端耗时（毫秒）", req=False, nullable=True),
    F("errorCode", "string", "失败时的业务码（如 1603）", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("finishedAt", "string", "完成时间", fmt="date-time", req=False, nullable=True),
]))
add(O("SendMessageRequest", "发送消息。**幂等**：Idempotency-Key 必填", [
    F("content", "string", "文本内容，1~8000 字符（含媒体时可为空串）", max=8000),
    F("clientMessageId", "string", "客户端本地消息 ID，用于本地与服务端对齐，≤64", req=False, max=64),
    F("mediaAssetIds", "array", "附带媒体 ID（图片/音频），最多 4 个", items="int64", req=False),
    F("useKnowledge", "boolean", "是否启用知识库检索", req=False),
    F("spaceId", "int64", "知识空间 ID（useKnowledge=true 时必填）", req=False, nullable=True),
    F("stream", "boolean", "是否流式（默认取 user_setting.streamEnabled）", req=False),
]))
add(O("SendMessageResponse", "发送消息结果。客户端随后用 streamTicket 建立 SSE", [
    F("messageId", "int64", "用户消息 ID"),
    F("seq", "int32", "该消息在会话中的序号"),
    F("assistantMessageId", "int64", "预创建的助手消息 ID（SSE 会复用）"),
    F("streamTicket", "string", "一次性流式票据，TTL 300s，用后即焚"),
    F("streamUrl", "string", "建议的 SSE 地址（含 ticket 查询参数）"),
    F("estimatedCost", "int32", "预估消耗 token（平台模型预扣依据）", req=False),
    F("quotaBalanceAfter", "int64", "预扣后可用额度（平台模型）", req=False, nullable=True),
]))
add(O("MessageList", "消息列表（游标分页，按 seq ASC 或 DESC）", [
    F("items", "array", "消息", items="MessageDto"),
    F("nextCursor", "string", "下一页游标（seq 值）", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))
add(O("RegenerateRequest", "重新生成助手回复", [
    F("modelCode", "string", "指定模型（不传沿用当前）", req=False),
    F("idempotencyKey", "string", "客户端生成的幂等键", req=False),
]))

# --------------------------------------------------------------------------- #
# 9. 流式（SSE）
# --------------------------------------------------------------------------- #
add(O("SseMetaEvent", "SSE `meta` 事件", [
    F("messageId", "int64", "助手消息 ID"),
    F("conversationId", "int64", "会话 ID"),
    F("seq", "int32", "助手消息序号"),
    F("model", "string", "实际使用的模型 code"),
], extra={"doc_only": True}))
add(O("SseDeltaEvent", "SSE `delta` 事件", [
    F("text", "string", "本次增量文本（可能为空串，用于心跳语义）"),
], extra={"doc_only": True}))
add(O("SseUsageEvent", "SSE `usage` 事件", [
    F("inputTokens", "int32", "输入 token"),
    F("outputTokens", "int32", "输出 token"),
    F("estimated", "boolean", "是否为估算值（上游未返回 usage 时为 true）"),
], extra={"doc_only": True}))
add(O("SseDoneEvent", "SSE `done` 事件", [
    F("finishReason", "string", "结束原因", enum=["stop", "length", "cancelled", "error"]),
    F("messageId", "int64", "助手消息 ID"),
], extra={"doc_only": True}))
add(O("SseErrorEvent", "SSE `error` 事件", [
    F("code", "string", "业务码（见 ERROR_CODES.md）"),
    F("message", "string", "面向用户的提示"),
], extra={"doc_only": True}))

# --------------------------------------------------------------------------- #
# 10. 记忆
# --------------------------------------------------------------------------- #
add(O("MemoryDto", "记忆（agent_memory）", [
    F("id", "int64", "记忆 ID"),
    F("agentId", "int64", "所属 Agent"),
    F("memoryType", "string", "类型", enum=["BASIC_PROFILE", "PREFERENCE", "IMPORTANT_FACT",
                                            "RELATIONSHIP", "GOAL", "HABIT", "BOUNDARY", "EVENT"]),
    F("memoryKey", "string", "槽位键，如 name / diet_preference", req=False, nullable=True),
    F("memoryContent", "string", "记忆内容"),
    F("confidence", "number", "置信度 0~1"),
    F("layerType", "string", "层次", enum=["WORKING", "DAILY", "LONG_TERM", "CORE"]),
    F("factStatus", "string", "事实状态", enum=["ACTIVE", "SUPERSEDED", "EXPIRED", "DELETED"]),
    F("confirmationStatus", "string", "确认状态", enum=["AUTO_SAVED", "PENDING_CONFIRM", "CONFIRMED", "REJECTED"]),
    F("sourceType", "string", "来源", enum=["MESSAGE", "MANUAL", "IMPORT", "SYSTEM"]),
    F("isLocked", "boolean", "用户锁定（锁定后自动更新只产生建议）"),
    F("isSensitive", "boolean", "敏感记忆（不在列表中直接展示内容）"),
    F("reinforceCount", "int32", "被强化次数"),
    F("lastReinforcedAt", "string", "最后强化时间", fmt="date-time", req=False, nullable=True),
    F("versionNo", "int32", "版本号"),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("updatedAt", "string", "更新时间", fmt="date-time"),
]))
add(O("MemoryCreateRequest", "手动新增记忆", [
    F("agentId", "int64", "所属 Agent"),
    F("memoryType", "string", "类型", enum=["BASIC_PROFILE", "PREFERENCE", "IMPORTANT_FACT",
                                            "RELATIONSHIP", "GOAL", "HABIT", "BOUNDARY", "EVENT"]),
    F("memoryKey", "string", "槽位键（同类型下唯一），≤64", max=64, req=False),
    F("memoryContent", "string", "内容，1~1000", min=1, max=1000),
    F("layerType", "string", "层次（默认 LONG_TERM）", enum=["WORKING", "DAILY", "LONG_TERM", "CORE"], req=False),
    F("isSensitive", "boolean", "是否敏感", req=False),
]))
add(O("MemoryUpdateRequest", "更新记忆（用户编辑，confidence 置 1.0）", [
    F("memoryContent", "string", "内容，1~1000", min=1, max=1000, req=False),
    F("memoryKey", "string", "槽位键", max=64, req=False),
    F("layerType", "string", "层次", enum=["WORKING", "DAILY", "LONG_TERM", "CORE"], req=False),
    F("isSensitive", "boolean", "是否敏感", req=False),
    F("versionNo", "int32", "乐观锁版本号；不一致返回 1204 语义的 1006", req=False),
]))
add(O("MemoryList", "记忆列表（游标分页）", [
    F("items", "array", "记忆", items="MemoryDto"),
    F("nextCursor", "string", "下一页游标", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))
add(O("MemorySearchRequest", "语义检索记忆", [
    F("agentId", "int64", "所属 Agent"),
    F("query", "string", "检索语句，1~500", min=1, max=500),
    F("limit", "int32", "返回条数，1~50，默认 10", req=False),
    F("memoryTypes", "array", "限定类型", items="string", req=False),
]))
add(O("MemoryLockRequest", "锁定/解锁记忆", [
    F("memoryIds", "array", "目标记忆 ID（同一 Agent 下），1~50 条", items="int64"),
    F("locked", "boolean", "true 锁定，false 解锁"),
]))

add(O("MemorySearchHit", "检索命中", [
    F("memory", "object", "记忆", ref="MemoryDto"),
    F("score", "number", "相似度 0~1（1 - 余弦距离）"),
]))

# --------------------------------------------------------------------------- #
# 11. 记忆确认与冲突
# --------------------------------------------------------------------------- #
add(O("PendingMemoryDto", "待确认记忆（含「因为你说过这句话」的来源片段）", [
    F("memory", "object", "记忆本体", ref="MemoryDto"),
    F("confirmationId", "int64", "确认请求 ID"),
    F("questionText", "string", "要问用户的问题"),
    F("sourceExcerpt", "string", "来源片段（脱敏截断，≤200 字）", req=False, nullable=True),
    F("sourceMessageId", "int64", "来源消息 ID", req=False, nullable=True),
    F("expiresAt", "string", "确认请求过期时间", fmt="date-time", req=False, nullable=True),
]))
add(O("PendingMemoryList", "待确认列表", [
    F("items", "array", "待确认项", items="PendingMemoryDto"),
]))
add(O("MemoryConfirmRequest", "确认记忆", [
    F("editedContent", "string", "若用户修改后再确认，传修改后的内容，≤1000", max=1000, req=False),
]))
add(O("ConflictDto", "记忆冲突（memory_conflict）", [
    F("id", "int64", "冲突 ID"),
    F("conflictType", "string", "类型", enum=["VALUE_DIFF", "NEGATION", "TEMPORAL_CHANGE", "DUPLICATE"]),
    F("existing", "object", "既有记忆（可能已被软删，content 仍返回）", ref="ConflictSide"),
    F("incoming", "object", "新值", ref="ConflictSide"),
    F("resolution", "string", "裁决状态", enum=["PENDING", "KEEP_EXISTING", "TAKE_INCOMING", "MERGE", "USER_DECIDED"]),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("ConflictSide", "冲突一侧", [
    F("memoryId", "int64", "记忆 ID（未入库的新值为空）", req=False, nullable=True),
    F("content", "string", "内容"),
    F("confidence", "number", "置信度", req=False),
    F("sourceExcerpt", "string", "来源片段", req=False, nullable=True),
]))
add(O("ConflictList", "冲突列表", [
    F("items", "array", "冲突", items="ConflictDto"),
]))
add(O("ResolveConflictRequest", "用户裁决冲突", [
    F("winnerMemoryId", "int64", "胜出方记忆 ID（采用新值且新值未入库时用 0 表示）"),
    F("decision", "string", "裁决方式", enum=["KEEP_EXISTING", "TAKE_INCOMING", "MERGE"]),
    F("correctedValue", "string", "合并或修正后的最终内容，≤1000", max=1000, req=False),
]))

# --------------------------------------------------------------------------- #
# 12. 记忆删除任务
# --------------------------------------------------------------------------- #
add(O("DeletionTaskCreateRequest", "发起记忆删除任务（单条/消息区间）", [
    F("agentId", "int64", "所属 Agent"),
    F("scopeType", "string", "粒度", enum=["SINGLE_MEMORY", "MESSAGE_RANGE"]),
    F("targetId", "int64", "SINGLE_MEMORY 时为 memoryId", req=False, nullable=True),
    F("rangeFromSeq", "int32", "MESSAGE_RANGE 起始 seq（含）", req=False, nullable=True),
    F("rangeToSeq", "int32", "MESSAGE_RANGE 结束 seq（含）", req=False, nullable=True),
]))
add(O("DeletionTaskDto", "删除任务状态（memory_deletion_task）", [
    F("id", "int64", "任务 ID"),
    F("scopeType", "string", "粒度", enum=["SINGLE_MEMORY", "MESSAGE_RANGE", "FULL_ACCOUNT"]),
    F("status", "string", "状态", enum=["PENDING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED"]),
    F("deletedMemoryCount", "int32", "已删记忆条数"),
    F("deletedMessageCount", "int32", "已删消息条数"),
    F("deletedVectorCount", "int32", "已删向量条数"),
    F("executeAt", "string", "计划执行时间", fmt="date-time", req=False),
    F("startedAt", "string", "开始时间", fmt="date-time", req=False, nullable=True),
    F("finishedAt", "string", "结束时间", fmt="date-time", req=False, nullable=True),
    F("errorMessage", "string", "失败原因（已脱敏）", req=False, nullable=True),
]))

# --------------------------------------------------------------------------- #
# 13. 知识库
# --------------------------------------------------------------------------- #
add(O("SpaceDto", "知识空间（knowledge_space）", [
    F("id", "int64", "空间 ID"),
    F("agentId", "int64", "所属 Agent"),
    F("name", "string", "名称，1~64"),
    F("description", "string", "描述", req=False, nullable=True),
    F("docCount", "int32", "文档数"),
    F("chunkCount", "int32", "切片数"),
    F("totalBytes", "int64", "占用字节"),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"]),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("SpaceCreateRequest", "新建知识空间", [
    F("agentId", "int64", "所属 Agent"),
    F("name", "string", "名称，1~64", min=1, max=64),
    F("description", "string", "描述，≤500", max=500, req=False),
]))
add(O("SpaceList", "知识空间列表", [
    F("items", "array", "空间", items="SpaceDto"),
]))
add(O("PresignRequest", "申请上传预签名 URL（**文件不经过 API 中转**）", [
    F("spaceId", "int64", "知识空间 ID"),
    F("fileName", "string", "原始文件名，≤255", max=255),
    F("size", "int64", "字节数（服务端据此校验上限）"),
    F("mime", "string", "MIME 类型"),
    F("sha256", "string", "文件 SHA-256（十六进制，64 位）", min=64, max=64, req=False),
]))
add(O("PresignResponse", "预签名结果", [
    F("documentId", "int64", "文档记录 ID（状态 UPLOADING）"),
    F("uploadUrl", "string", "预签名 PUT URL，5 分钟有效"),
    F("expiresIn", "int32", "URL 有效期（秒）", example=300),
    F("method", "string", "上传方法，固定 PUT", example="PUT"),
    F("headers", "object", "上传时必须原样携带的请求头（如 Content-Type、Content-Length）", req=False),
]))
add(O("CompleteUploadRequest", "上传完成确认", [
    F("etag", "string", "对象存储返回的 ETag", req=False, max=128),
    F("sha256", "string", "实际文件 SHA-256（若预签名时未提供）", req=False),
]))
add(O("DocumentDto", "知识文档（knowledge_document）", [
    F("id", "int64", "文档 ID"),
    F("spaceId", "int64", "空间 ID"),
    F("fileName", "string", "文件名"),
    F("fileExt", "string", "扩展名"),
    F("mimeType", "string", "MIME"),
    F("fileSize", "int64", "字节数"),
    F("status", "string", "状态", enum=["UPLOADING", "PENDING_PARSE", "PARSING", "INDEXING",
                                        "READY", "PARSE_FAILED", "INDEX_FAILED", "DELETED"]),
    F("chunkCount", "int32", "切片数"),
    F("tokenCount", "int32", "token 数"),
    F("parseError", "string", "解析失败摘要（脱敏）", req=False, nullable=True),
    F("indexedAt", "string", "完成索引时间", fmt="date-time", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("DocumentList", "文档列表（游标分页）", [
    F("items", "array", "文档", items="DocumentDto"),
    F("nextCursor", "string", "下一页游标", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))
add(O("KnowledgeSearchRequest", "知识库检索（混合检索：向量 + 关键词）", [
    F("spaceId", "int64", "空间 ID"),
    F("query", "string", "检索语句，1~500", min=1, max=500),
    F("topK", "int32", "返回片段数，1~20，默认 5", req=False),
]))
add(O("KnowledgeSearchHit", "知识片段命中", [
    F("chunkId", "int64", "切片 ID"),
    F("documentId", "int64", "文档 ID"),
    F("documentName", "string", "文档名"),
    F("content", "string", "片段内容"),
    F("pageFrom", "int32", "起始页码（PDF）", req=False, nullable=True),
    F("pageTo", "int32", "结束页码", req=False, nullable=True),
    F("headingPath", "string", "标题路径", req=False, nullable=True),
    F("score", "number", "综合得分 0~1"),
]))

# --------------------------------------------------------------------------- #
# 14/15/16/17. 媒体与语音
# --------------------------------------------------------------------------- #
add(O("MediaPresignRequest", "媒体上传预签名", [
    F("type", "string", "媒体类型", enum=["IMAGE", "AUDIO", "FILE"]),
    F("mime", "string", "MIME 类型（白名单见 ERROR_CODES 1802）"),
    F("size", "int64", "字节数"),
    F("durationMs", "int32", "音频时长（毫秒），音频必填且 ≤120000", req=False),
]))
add(O("MediaPresignResponse", "媒体预签名结果", [
    F("assetId", "int64", "媒体 ID（状态 UPLOADING）"),
    F("uploadUrl", "string", "预签名 PUT URL"),
    F("expiresIn", "int32", "URL 有效期（秒）", example=300),
    F("method", "string", "上传方法", example="PUT"),
    F("headers", "object", "上传时必须携带的请求头", req=False),
]))
add(O("MediaDto", "媒体（media_asset）", [
    F("id", "int64", "媒体 ID"),
    F("mediaType", "string", "类型", enum=["IMAGE", "AUDIO", "FILE"]),
    F("url", "string", "访问 URL（短期签名）", req=False, nullable=True),
    F("fileName", "string", "文件名", req=False, nullable=True),
    F("mimeType", "string", "MIME"),
    F("fileSize", "int64", "字节数"),
    F("width", "int32", "宽（图片）", req=False, nullable=True),
    F("height", "int32", "高（图片）", req=False, nullable=True),
    F("durationMs", "int32", "时长（音频）", req=False, nullable=True),
    F("status", "string", "状态", enum=["PENDING", "UPLOADING", "READY", "FAILED", "DELETED"]),
    F("expiresAt", "string", "对象过期时间（默认 +30 天）", fmt="date-time", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("AnalyzeRequest", "请求图片分析", [
    F("prompt", "string", "自定义提问（不传则用默认描述）", max=500, req=False),
    F("modelCode", "string", "指定视觉模型（不传用默认 CHAT 模型）", req=False),
]))
add(O("AnalysisDto", "图片分析结果（media_analysis）", [
    F("id", "int64", "记录 ID"),
    F("mediaId", "int64", "媒体 ID"),
    F("analysisType", "string", "分析类型", enum=["DESCRIBE", "OCR", "QA"]),
    F("resultText", "string", "分析文本"),
    F("modelCode", "string", "模型 code"),
    F("latencyMs", "int32", "耗时（毫秒）"),
    F("status", "string", "状态", enum=["SUCCESS", "FAILED"]),
]))
add(O("TranscribeRequest", "请求音频转写", [
    F("language", "string", "语言代码（如 zh / en），不传自动识别", req=False),
    F("modelCode", "string", "指定 ASR 模型", req=False),
]))
add(O("TranscribeResponse", "转写任务受理结果", [
    F("jobId", "int64", "异步任务 ID（async_job）"),
    F("audioJobId", "int64", "audio_processing_job ID"),
    F("status", "string", "任务状态", enum=["PENDING", "RUNNING", "SUCCESS", "FAILED", "DEAD", "CANCELLED"]),
]))
add(O("TranscriptDto", "转写结果（audio_transcript）", [
    F("mediaId", "int64", "媒体 ID"),
    F("text", "string", "转写全文"),
    F("language", "string", "识别语言"),
    F("segments", "array", "分段（含起止毫秒）", items="any", req=False),
    F("durationMs", "int32", "音频时长"),
    F("confidence", "number", "置信度", req=False, nullable=True),
    F("status", "string", "状态", enum=["SUCCESS", "FAILED"]),
    F("errorMessage", "string", "失败原因", req=False, nullable=True),
]))
add(O("SpeechRequest", "为某条助手消息生成语音", [
    F("voiceCode", "string", "音色 code（不传用 Agent 人格默认）", req=False),
    F("modelCode", "string", "指定 TTS 模型", req=False),
]))
add(O("SpeechDto", "语音生成状态（speech_generation）", [
    F("messageId", "int64", "消息 ID"),
    F("status", "string", "状态", enum=["QUEUED", "PROCESSING", "READY", "FAILED"]),
    F("audioUrl", "string", "音频签名 URL（READY 时）", req=False, nullable=True),
    F("durationMs", "int32", "时长", req=False, nullable=True),
    F("expiresAt", "string", "音频过期时间", fmt="date-time", req=False, nullable=True),
    F("retryAfter", "int32", "建议轮询间隔（秒），PROCESSING 时给出", req=False),
    F("reason", "string", "失败原因（FAILED 时；文本仍可见）", req=False, nullable=True),
]))

# --------------------------------------------------------------------------- #
# 18/19/20. 模型与 Key
# --------------------------------------------------------------------------- #
add(O("ModelDto", "可用模型（model_definition，仅返回 is_platform 或用户可用的）", [
    F("id", "int64", "模型 ID"),
    F("code", "string", "模型 code，如 gpt-4o-mini"),
    F("displayName", "string", "展示名"),
    F("providerCode", "string", "供应商 code"),
    F("modelType", "string", "类型", enum=["CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE"]),
    F("contextWindow", "int32", "上下文窗口（token）"),
    F("maxOutputTokens", "int32", "最大输出 token"),
    F("capabilities", "array", "能力等级列表", items="ModelCapabilityDto", req=False),
    F("inputPricePer1k", "number", "输入单价（每 1k token）", req=False, nullable=True),
    F("outputPricePer1k", "number", "输出单价（每 1k token）", req=False, nullable=True),
    F("currency", "string", "币种", req=False),
    F("isDefault", "boolean", "是否平台默认"),
    F("credentialMode", "string", "当前用户可用方式", enum=["PLATFORM", "BYOK", "BOTH"], req=False),
]))
add(O("ModelCapabilityDto", "模型能力（model_capability）", [
    F("capability", "string", "能力项，如 vision / tool_call / json_mode / stream / audio_in"),
    F("level", "string", "支持程度", enum=["FULL", "PARTIAL", "NONE"]),
    F("remark", "string", "备注", req=False, nullable=True),
]))
add(O("ModelList", "模型列表", [
    F("items", "array", "模型", items="ModelDto"),
]))
add(O("ModelConfigDto", "Agent 的模型绑定（agent_model_config）", [
    F("purpose", "string", "用途", enum=["CHAT", "EMBEDDING", "SUMMARY", "MEMORY_EXTRACT", "ASR", "TTS"]),
    F("modelId", "int64", "模型 ID"),
    F("modelCode", "string", "模型 code"),
    F("credentialMode", "string", "凭证模式", enum=["PLATFORM", "BYOK"]),
    F("userApiKeyId", "int64", "使用的用户 Key（BYOK 时）", req=False, nullable=True),
    F("temperature", "number", "温度，0~2", req=False, nullable=True),
    F("maxOutputTokens", "int32", "最大输出 token", req=False, nullable=True),
    F("fallbackModelId", "int64", "备用模型", req=False, nullable=True),
]))
add(O("ModelConfigList", "Agent 模型绑定列表", [
    F("items", "array", "绑定", items="ModelConfigDto"),
]))
add(O("ModelSwitchRequest", "切换 Agent 的对话模型（**下一条消息生效**）", [
    F("modelCode", "string", "目标模型 code"),
    F("credentialMode", "string", "凭证模式（BYOK 时必须同时提供 userApiKeyId）", enum=["PLATFORM", "BYOK"], req=False),
    F("userApiKeyId", "int64", "使用的用户 Key", req=False, nullable=True),
    F("temperature", "number", "温度，0~2", req=False),
]))
add(O("ModelSwitchResponse", "切换结果", [
    F("modelCode", "string", "已生效的模型 code"),
    F("contextWindow", "int32", "该模型上下文窗口"),
    F("capabilities", "array", "能力列表", items="ModelCapabilityDto"),
    F("effectiveFrom", "string", "生效时机说明，固定 'NEXT_MESSAGE'", example="NEXT_MESSAGE"),
]))
add(O("ApiKeyDto", "用户 API Key（**永不返回明文**）", [
    F("id", "int64", "Key ID"),
    F("providerCode", "string", "供应商 code"),
    F("keyAlias", "string", "别名，≤64"),
    F("masked", "string", "掩码展示，如 sk-***abcd"),
    F("status", "string", "校验状态", enum=["UNVERIFIED", "VERIFIED", "INVALID"]),
    F("lastVerifiedAt", "string", "最后验证时间", fmt="date-time", req=False, nullable=True),
    F("verifyError", "string", "验证失败原因（脱敏）", req=False, nullable=True),
    F("baseUrl", "string", "自定义服务地址（仅自定义 Key 有值）", req=False, nullable=True),
    F("protocol", "string", "自定义服务协议（仅自定义 Key 有值）", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("ApiKeyList", "API Key 列表", [
    F("items", "array", "Key", items="ApiKeyDto"),
]))
add(O("ApiKeyCreateRequest", "添加 API Key", [
    F("provider", "string", "供应商 code，如 openai / anthropic；填了 baseUrl 走自定义服务时可省略", req=False, max=32),
    F("apiKey", "string", "明文 Key（服务端 AES-GCM 加密后存储，明文不落库、不进日志）", fmt="password"),
    F("label", "string", "别名，≤64", req=False, max=64),
    F("baseUrl", "string", "自定义 OpenAI 兼容服务根地址（如 https://api.example.com/v1）；非空即自定义服务", req=False, max=500),
]))
add(O("ApiKeyTestResult", "Key 连通性测试结果", [
    F("status", "string", "校验结果", enum=["VERIFIED", "INVALID", "UNREACHABLE"]),
    F("latencyMs", "int32", "上游往返耗时（毫秒）", req=False),
    F("models", "array", "上游返回的可用模型 code", items="string", req=False),
    F("message", "string", "结果说明（成功/无效/不可达）", req=False),
]))
add(O("UserModelDto", "用户可见模型（平台模型或自定义模型）", [
    F("id", "int64", "模型 ID"),
    F("code", "string", "模型标识（客户端用）"),
    F("displayName", "string", "显示名称"),
    F("modelType", "string", "类型", enum=["CHAT", "EMBEDDING", "ASR", "TTS", "VISION"]),
    F("upstreamName", "string", "上游真实模型名", req=False, nullable=True),
    F("custom", "boolean", "是否为用户自建模型（可删除）"),
    F("isDefault", "boolean", "是否该类型默认模型"),
    F("status", "string", "状态", enum=["ENABLED", "DISABLED", "DEPRECATED"]),
    F("contextWindow", "int32", "上下文窗口", req=False),
    F("maxOutputTokens", "int32", "最大输出 token", req=False),
]))
add(O("UserModelList", "我的模型列表", [
    F("items", "array", "模型", items="UserModelDto"),
]))
add(O("UserModelCreateRequest", "新建自定义模型", [
    F("code", "string", "模型标识（仅本人内唯一，如 my-gpt4o）", max=64),
    F("displayName", "string", "显示名称", max=100),
    F("modelType", "string", "类型", enum=["CHAT", "EMBEDDING", "ASR", "TTS", "VISION"]),
    F("upstreamName", "string", "上游真实模型名（留空用 code）", req=False, max=128),
]))

# --------------------------------------------------------------------------- #
# 21/22/23. 额度、用量、订阅
# --------------------------------------------------------------------------- #
add(O("QuotaAccountDto", "额度账户（quota_account）", [
    F("quotaType", "string", "类型", enum=["TOKEN", "STORAGE", "CALL"]),
    F("totalGranted", "int64", "累计发放"),
    F("usedAmount", "int64", "已使用"),
    F("reservedAmount", "int64", "预扣中"),
    F("availableAmount", "int64", "可用 = totalGranted - usedAmount - reservedAmount"),
    F("periodStart", "string", "周期开始", fmt="date-time", req=False),
    F("periodEnd", "string", "周期结束", fmt="date-time", req=False),
    F("storageUsedBytes", "int64", "已用存储（quotaType=STORAGE）", req=False, nullable=True),
    F("storageQuotaBytes", "int64", "存储配额", req=False, nullable=True),
]))
add(O("AdminQuotaAccountDto", "后台额度账户视图（在 QuotaAccountDto 之上补 accountId/userId，"
                        "供后台定位到具体账户与所属用户；用户端 QuotaAccountDto 仍不返回这两个字段）", [
    F("accountId", "int64", "额度账户 ID"),
    F("userId", "int64", "所属用户 ID"),
    F("quotaType", "string", "类型", enum=["TOKEN", "STORAGE", "CALL"]),
    F("totalGranted", "int64", "累计发放"),
    F("usedAmount", "int64", "已使用"),
    F("reservedAmount", "int64", "预扣中"),
    F("availableAmount", "int64", "可用 = totalGranted - usedAmount - reservedAmount"),
    F("periodStart", "string", "周期开始", fmt="date-time", req=False),
    F("periodEnd", "string", "周期结束", fmt="date-time", req=False),
    F("storageUsedBytes", "int64", "已用存储（quotaType=STORAGE）", req=False, nullable=True),
    F("storageQuotaBytes", "int64", "存储配额", req=False, nullable=True),
]))
add(O("QuotaSummaryDto", "额度摘要（首页/对话页顶部）", [
    F("token", "object", "Token 额度", ref="QuotaAccountDto", req=False),
    F("storage", "object", "存储额度", ref="QuotaAccountDto", req=False),
    F("planCode", "string", "当前套餐 code", req=False),
    F("resetAt", "string", "下次重置时间", fmt="date-time", req=False, nullable=True),
    F("canUseBYOK", "boolean", "额度耗尽时的备选路径是否可用"),
]))
add(O("QuotaTransactionDto", "额度流水（quota_transaction）", [
    F("id", "int64", "流水 ID"),
    F("quotaType", "string", "类型", enum=["TOKEN", "STORAGE", "CALL"]),
    F("txType", "string", "流水类型", enum=["GRANT", "RESERVE", "SETTLE", "RELEASE", "REFUND", "EXPIRE", "ADMIN_ADJUST"]),
    F("amount", "int64", "变动量（正负号表示增减）"),
    F("balanceAfter", "int64", "变动后余额"),
    F("refType", "string", "关联对象类型（MESSAGE / SUBSCRIPTION / ADMIN）", req=False, nullable=True),
    F("refId", "int64", "关联对象 ID", req=False, nullable=True),
    F("remark", "string", "备注", req=False, nullable=True),
    F("createdAt", "string", "发生时间", fmt="date-time"),
]))
add(O("QuotaTransactionList", "流水列表（游标分页，倒序）", [
    F("items", "array", "流水", items="QuotaTransactionDto"),
    F("nextCursor", "string", "下一页游标", req=False, nullable=True),
    F("hasMore", "boolean", "是否还有更多"),
]))
add(O("UsageSummaryDto", "用量汇总（按日聚合 model_usage）", [
    F("from", "string", "统计开始日期", fmt="date"),
    F("to", "string", "统计结束日期", fmt="date"),
    F("requestCount", "int64", "调用次数"),
    F("promptTokens", "int64", "输入 token 合计"),
    F("completionTokens", "int64", "输出 token 合计"),
    F("totalTokens", "int64", "总 token"),
    F("estimatedCost", "number", "估算成本（币种见 currency）"),
    F("currency", "string", "币种", req=False),
    F("failureRate", "number", "失败率 0~1", req=False),
]))
add(O("UsageByModelDto", "按模型的用量", [
    F("modelCode", "string", "模型 code"),
    F("modelName", "string", "模型名"),
    F("requestCount", "int64", "调用次数"),
    F("totalTokens", "int64", "总 token"),
    F("estimatedCost", "number", "估算成本"),
]))
add(O("UsageByModelList", "按模型用量列表", [
    F("items", "array", "按模型", items="UsageByModelDto"),
]))
add(O("PlanDto", "订阅套餐（subscription_plan）", [
    F("code", "string", "套餐 code"),
    F("name", "string", "名称"),
    F("tier", "string", "档位"),
    F("priceMonthly", "number", "月付价格"),
    F("priceYearly", "number", "年付价格", req=False, nullable=True),
    F("currency", "string", "币种"),
    F("monthlyTokenQuota", "int64", "每月 token 额度"),
    F("storageQuotaBytes", "int64", "存储配额"),
    F("knowledgeDocLimit", "int32", "知识文档上限"),
    F("agentLimit", "int32", "Agent 上限"),
    F("features", "object", "特性开关（byok_enabled / tts_enabled / export_enabled 等）", req=False),
]))
add(O("PlanList", "套餐列表", [
    F("items", "array", "套餐", items="PlanDto"),
]))
add(O("AdminPlanDto", "后台套餐视图（PlanDto 之上补 id/status/sortOrder，供后台按 id 编辑并显示上下架与排序）", [
    F("id", "int64", "套餐 ID"),
    F("code", "string", "套餐 code"),
    F("name", "string", "名称"),
    F("tier", "string", "档位", req=False),
    F("priceMonthly", "number", "月付价格"),
    F("priceYearly", "number", "年付价格", req=False, nullable=True),
    F("currency", "string", "币种"),
    F("monthlyTokenQuota", "int64", "每月 token 额度"),
    F("storageQuotaBytes", "int64", "存储配额"),
    F("knowledgeDocLimit", "int32", "知识文档上限"),
    F("agentLimit", "int32", "Agent 上限"),
    F("features", "object", "特性开关（byok_enabled / tts_enabled / export_enabled 等）", req=False),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"]),
    F("sortOrder", "int32", "排序（越小越靠前）"),
]))
add(O("AdminPlanList", "后台套餐列表", [
    F("items", "array", "套餐", items="AdminPlanDto"),
]))
add(O("SubscriptionDto", "订阅（subscription）", [
    F("id", "int64", "订阅 ID"),
    F("planCode", "string", "套餐 code"),
    F("planName", "string", "套餐名"),
    F("status", "string", "状态", enum=["ACTIVE", "PAST_DUE", "CANCELLED", "EXPIRED"]),
    F("billingCycle", "string", "计费周期", enum=["MONTHLY", "YEARLY"]),
    F("currentPeriodStart", "string", "当前周期开始", fmt="date-time"),
    F("currentPeriodEnd", "string", "当前周期结束", fmt="date-time"),
    F("autoRenew", "boolean", "是否自动续费"),
    F("cancelledAt", "string", "取消时间", fmt="date-time", req=False, nullable=True),
    F("entitlements", "object", "当前生效的权益键值", req=False),
]))
add(O("SubscriptionChangeRequest", "变更订阅", [
    F("planCode", "string", "目标套餐 code"),
    F("billingCycle", "string", "计费周期", enum=["MONTHLY", "YEARLY"]),
    F("idempotencyKey", "string", "客户端幂等键（1 小时内重复提交返回同一结果）", req=False),
]))

# --------------------------------------------------------------------------- #
# 24. 管理员认证
# --------------------------------------------------------------------------- #
add(O("AdminLoginRequest", "管理员登录", [
    F("username", "string", "管理员账号", max=64),
    F("password", "string", "密码", fmt="password"),
    F("totpCode", "string", "动态验证码（已启用 TOTP 时必填，6 位）", min=6, max=6, req=False),
]))
add(O("AdminLoginResponse", "管理员登录结果", [
    F("accessToken", "string", "JWT，aud=ADMIN，有效期 900s（独立密钥）"),
    F("refreshToken", "string", "refresh token，有效期 8 小时"),
    F("expiresIn", "int32", "accessToken 有效期（秒）", example=900),
    F("admin", "object", "管理员信息", ref="AdminMeDto"),
]))
add(O("AdminMeDto", "当前管理员（GET /admin/me）", [
    F("id", "int64", "管理员 ID"),
    F("username", "string", "账号"),
    F("displayName", "string", "显示名"),
    F("roles", "array", "角色 code", items="string"),
    F("permissions", "array", "权限码（按钮级守卫用）", items="string"),
    F("totpEnabled", "boolean", "是否启用 TOTP"),
    F("lastLoginAt", "string", "最后登录时间", fmt="date-time", req=False, nullable=True),
]))
add(O("AdminAccountDto", "管理员账号（admin_account）", [
    F("id", "int64", "管理员 ID"),
    F("username", "string", "账号"),
    F("displayName", "string", "显示名"),
    F("email", "string", "邮箱（脱敏）", req=False, nullable=True),
    F("roles", "array", "角色 code", items="string"),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED", "LOCKED"]),
    F("totpEnabled", "boolean", "是否启用 TOTP"),
    F("lastLoginAt", "string", "最后登录", fmt="date-time", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))

add(O("AdminPasswordChangeRequest", "修改管理员密码", [
    F("oldPassword", "string", "当前密码", fmt="password"),
    F("newPassword", "string", "新密码：≥12 位且含大小写字母、数字、符号中的三类", min=12, max=128, fmt="password"),
    F("totpCode", "string", "动态验证码（已启用时必填）", req=False),
]))

# --------------------------------------------------------------------------- #
# 25. 后台用户管理
# --------------------------------------------------------------------------- #
add(O("AdminUserDto", "后台用户视图（**仅元数据，无聊天/记忆内容**，C7/D-011）", [
    F("id", "int64", "用户 ID"),
    F("tenantId", "int64", "租户 ID"),
    F("email", "string", "邮箱（按权限脱敏）"),
    F("displayName", "string", "显示名"),
    F("status", "string", "状态", enum=["ACTIVE", "LOCKED", "DISABLED", "PENDING_DELETION"]),
    F("planCode", "string", "套餐 code"),
    F("agentCount", "int32", "Agent 数"),
    F("deviceCount", "int32", "设备数"),
    F("messageCount", "int64", "累计消息数（仅计数，不含内容）", req=False),
    F("tokenUsedThisMonth", "int64", "本月 token 用量", req=False),
    F("registeredAt", "string", "注册时间", fmt="date-time"),
    F("lastLoginAt", "string", "最后登录", fmt="date-time", req=False, nullable=True),
    F("recentErrorCodes", "array", "最近错误码统计（最多 5 项）", items="ErrorCountDto", req=False),
]))
add(O("ErrorCountDto", "错误码计数", [
    F("code", "string", "业务码"),
    F("count", "int64", "次数"),
]))
add(O("AdminUserList", "后台用户列表（服务端分页）", [
    F("items", "array", "用户", items="AdminUserDto"),
    F("total", "int64", "总数（后台允许 COUNT，需配合索引）"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))
add(O("UserStatusUpdateRequest", "变更用户状态（封禁/解封）", [
    F("status", "string", "目标状态（V1 仅支持 ACTIVE / DISABLED）", enum=["ACTIVE", "DISABLED"]),
    F("reason", "string", "操作原因，≥5 字符（必填，进审计）", min=5, max=500),
    F("revokeSessions", "boolean", "是否立即吊销全部会话（封禁时建议 true，否则最长 15 分钟仍可访问）", req=False),
]))
add(O("QuotaAdjustRequest", "后台调整额度", [
    F("quotaType", "string", "额度类型", enum=["TOKEN", "STORAGE", "CALL"]),
    F("amount", "int64", "调整量（正数增加，负数扣减，不可为 0）"),
    F("reason", "string", "操作原因，≥5 字符（必填）", min=5, max=500),
    F("expireAt", "string", "本次发放的过期时间（不传则随周期）", fmt="date-time", req=False, nullable=True),
]))
add(O("QuotaAdjustResponse", "调整结果", [
    F("transactionId", "int64", "生成的额度流水 ID"),
    F("newBalance", "int64", "调整后可用额度"),
    F("quotaType", "string", "额度类型", enum=["TOKEN", "STORAGE", "CALL"]),
]))
add(O("AdminDeviceDto", "后台设备视图", [
    F("id", "int64", "设备记录 ID"),
    F("deviceId", "string", "设备指纹"),
    F("platform", "string", "平台", enum=["ANDROID", "IOS", "WEB", "DESKTOP"]),
    F("deviceModel", "string", "机型", req=False, nullable=True),
    F("appVersion", "string", "App 版本", req=False, nullable=True),
    F("lastActiveAt", "string", "最后活跃", fmt="date-time", req=False),
    F("ipAddress", "string", "最近 IP（按权限脱敏）", req=False, nullable=True),
    F("revoked", "boolean", "是否已吊销"),
]))
add(O("AdminDeviceList", "后台设备列表", [
    F("items", "array", "设备", items="AdminDeviceDto"),
]))

# --------------------------------------------------------------------------- #
# 26. 后台模型管理
# --------------------------------------------------------------------------- #
add(O("ProviderDto", "模型供应商（model_provider）", [
    F("id", "int64", "ID"),
    F("code", "string", "code，如 openai"),
    F("name", "string", "名称"),
    F("protocol", "string", "协议", enum=["OPENAI", "ANTHROPIC", "GEMINI", "CUSTOM"]),
    F("baseUrl", "string", "基址"),
    F("apiPath", "string", "调用路径", req=False),
    F("authType", "string", "鉴权方式", enum=["BEARER", "HEADER", "QUERY"], req=False),
    F("timeoutMs", "int32", "超时（毫秒）", req=False),
    F("maxRetries", "int32", "最大重试", req=False),
    F("supportsStream", "boolean", "是否支持流式", req=False),
    F("status", "string", "状态", ref="ProviderStatus"),
    F("sortOrder", "int32", "排序", req=False),
]))
add(O("ProviderList", "供应商列表", [
    F("items", "array", "供应商", items="ProviderDto"),
]))
add(O("ProviderUpsertRequest", "新建/更新供应商（**不接受密钥明文**，密钥走环境变量）", [
    F("code", "string", "code（创建后不可改）", max=32, req=False),
    F("name", "string", "名称", max=64, req=False),
    F("protocol", "string", "协议", enum=["OPENAI", "ANTHROPIC", "GEMINI", "CUSTOM"], req=False),
    F("baseUrl", "string", "基址", req=False),
    F("apiPath", "string", "调用路径", req=False),
    F("authType", "string", "鉴权方式", enum=["BEARER", "HEADER", "QUERY"], req=False),
    F("timeoutMs", "int32", "超时（毫秒），1000~300000", req=False),
    F("maxRetries", "int32", "最大重试，0~5", req=False),
    F("supportsStream", "boolean", "是否支持流式", req=False),
    F("status", "string", "状态", ref="ProviderStatus", req=False),
    F("sortOrder", "int32", "排序", req=False),
]))
add(O("AdminModelDto", "后台模型视图（含价格与状态）", [
    F("id", "int64", "模型 ID"),
    F("providerCode", "string", "供应商 code"),
    F("code", "string", "模型 code"),
    F("displayName", "string", "展示名"),
    F("upstreamName", "string", "上游模型名"),
    F("modelType", "string", "类型", enum=["CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE"]),
    F("contextWindow", "int32", "上下文窗口"),
    F("maxOutputTokens", "int32", "最大输出"),
    F("inputPricePer1k", "number", "输入单价", req=False, nullable=True),
    F("outputPricePer1k", "number", "输出单价", req=False, nullable=True),
    F("currency", "string", "币种", req=False),
    F("isPlatform", "boolean", "是否平台提供"),
    F("isDefault", "boolean", "是否默认"),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED", "DEPRECATED"]),
    F("capabilities", "array", "能力", items="ModelCapabilityDto", req=False),
]))
add(O("AdminModelList", "后台模型列表", [
    F("items", "array", "模型", items="AdminModelDto"),
]))
add(O("AdminModelUpsertRequest", "新建/更新模型", [
    F("providerCode", "string", "供应商 code", req=False),
    F("code", "string", "模型 code（创建后不可改）", max=64, req=False),
    F("displayName", "string", "展示名", max=64, req=False),
    F("upstreamName", "string", "上游模型名", max=128, req=False),
    F("modelType", "string", "类型", enum=["CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE"], req=False),
    F("contextWindow", "int32", "上下文窗口", req=False),
    F("maxOutputTokens", "int32", "最大输出", req=False),
    F("inputPricePer1k", "number", "输入单价", req=False, nullable=True),
    F("outputPricePer1k", "number", "输出单价", req=False, nullable=True),
    F("currency", "string", "币种", req=False),
    F("isPlatform", "boolean", "是否平台提供", req=False),
    F("isDefault", "boolean", "是否默认", req=False),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED", "DEPRECATED"], req=False),
    F("capabilities", "array", "能力列表（全量替换）", items="ModelCapabilityInput", req=False),
]))
add(O("ModelCapabilityInput", "能力输入", [
    F("capability", "string", "能力项"),
    F("level", "string", "支持程度", enum=["FULL", "PARTIAL", "NONE"]),
    F("remark", "string", "备注", req=False),
]))
add(O("ModelTestRequest", "模型连通性测试", [
    F("prompt", "string", "测试提示词（默认 'ping'）", req=False, max=200),
    F("credentialMode", "string", "使用平台 Key 还是指定用户 Key", enum=["PLATFORM", "BYOK"], req=False),
]))
add(O("ModelTestResult", "模型测试结果", [
    F("ok", "boolean", "是否成功"),
    F("httpStatus", "int32", "上游 HTTP 状态", req=False),
    F("latencyMs", "int32", "往返耗时（毫秒）", req=False),
    F("normalizedError", "string", "归一化错误码（成功时为空）", req=False, nullable=True),
    F("rawError", "string", "原始错误摘要（**已脱敏，不含密钥**）", req=False, nullable=True),
    F("replyPreview", "string", "回复前 100 字", req=False, nullable=True),
]))
add(O("ModelFailureDto", "调用失败记录（model_usage.status='FAILED' 视图）", [
    F("id", "int64", "记录 ID"),
    F("modelCode", "string", "模型 code"),
    F("userId", "int64", "用户 ID"),
    F("errorCode", "string", "错误码"),
    F("latencyMs", "int32", "耗时"),
    F("requestId", "string", "请求追踪 ID"),
    F("createdAt", "string", "发生时间", fmt="date-time"),
]))
add(O("ModelFailureList", "失败记录列表（服务端分页）", [
    F("items", "array", "记录", items="ModelFailureDto"),
    F("total", "int64", "总数"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))

# --------------------------------------------------------------------------- #
# 27. 后台系统配置
# --------------------------------------------------------------------------- #
add(O("ConfigItemDto", "配置项（system_config，is_secret 的值永不返回）", [
    F("configKey", "string", "配置键，如 data.retention_audit_days"),
    F("configValue", "string", "配置值（is_secret=true 时为 '***'）"),
    F("valueType", "string", "类型", enum=["STRING", "NUMBER", "BOOLEAN", "JSON"]),
    F("groupName", "string", "分组", req=False),
    F("description", "string", "说明", req=False),
    F("isSecret", "boolean", "是否密钥类（值不回显）"),
    F("editable", "boolean", "是否允许接口修改"),
    F("updatedAt", "string", "更新时间", fmt="date-time", req=False),
]))
add(O("ConfigList", "配置列表", [
    F("items", "array", "配置项", items="ConfigItemDto"),
]))
add(O("ConfigUpdateRequest", "更新配置（支持批量）", [
    F("items", "array", "要更新的项", items="ConfigPatchItem"),
    F("reason", "string", "变更原因，≥5 字符（必填，进 system_config_history）", min=5, max=500),
]))
add(O("ConfigPatchItem", "单个配置变更", [
    F("configKey", "string", "配置键"),
    F("configValue", "string", "新值"),
]))
add(O("ConfigHistoryDto", "配置变更历史（system_config_history）", [
    F("id", "int64", "记录 ID"),
    F("configKey", "string", "配置键"),
    F("oldValue", "string", "旧值（is_secret 为 '***'）", req=False, nullable=True),
    F("newValue", "string", "新值（is_secret 为 '***'）"),
    F("changedBy", "int64", "操作人"),
    F("changeReason", "string", "变更原因", req=False),
    F("requestId", "string", "请求追踪 ID", req=False),
    F("createdAt", "string", "变更时间", fmt="date-time"),
]))
add(O("ConfigHistoryList", "配置变更历史列表（服务端分页）", [
    F("items", "array", "记录", items="ConfigHistoryDto"),
    F("total", "int64", "总数"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))
add(O("SecurityPolicyDto", "安全策略（映射到 system_config.security.* 若干键）", [
    F("passwordMinLength", "int32", "密码最小长度（默认 10）"),
    F("passwordRequireLetterDigit", "boolean", "必须含字母与数字"),
    F("loginFailLockThreshold", "int32", "登录失败锁定阈值（默认 5）"),
    F("loginLockMinutes", "int32", "锁定时长（分钟，默认 15）"),
    F("accessTokenTtlSeconds", "int32", "access token 有效期（默认 900）"),
    F("refreshTokenTtlDays", "int32", "refresh token 有效期（默认 30）"),
    F("adminSessionTtlHours", "int32", "后台会话有效期（小时，默认 8）"),
    F("adminIpWhitelist", "array", "后台 IP 白名单（空表示不限制）", items="string", req=False),
    F("sensitiveOpRequireConfirm", "boolean", "敏感操作二次确认"),
]))
add(O("DashboardOverviewDto", "数据总览（A-10）", [
    F("userTotal", "int64", "用户总数"),
    F("userActiveToday", "int64", "今日活跃用户"),
    F("agentTotal", "int64", "Agent 总数"),
    F("messageTotalToday", "int64", "今日消息数"),
    F("tokenUsedToday", "int64", "今日 token 消耗"),
    F("errorRateToday", "number", "今日错误率 0~1"),
    F("jobFailedCount", "int32", "失败任务数"),
    F("pendingDeletionCount", "int32", "待执行注销数"),
]))
add(O("HealthDto", "系统运行状态（A-11）", [
    F("status", "string", "总体状态", enum=["UP", "DEGRADED", "DOWN"]),
    F("components", "array", "组件状态", items="HealthComponentDto"),
    F("checkedAt", "string", "检查时间", fmt="date-time"),
]))
add(O("HealthComponentDto", "组件状态", [
    F("name", "string", "组件名（postgres / redis / object-storage / model-gateway）"),
    F("status", "string", "状态", enum=["UP", "DEGRADED", "DOWN"]),
    F("latencyMs", "int32", "探测耗时", req=False),
    F("message", "string", "说明", req=False, nullable=True),
]))

# --------------------------------------------------------------------------- #
# 28. 后台任务
# --------------------------------------------------------------------------- #
add(O("JobDto", "异步任务（async_job，**不含 payload 正文**）", [
    F("id", "int64", "任务 ID"),
    F("jobType", "string", "任务类型", enum=["MEMORY_EXTRACT", "CONV_SUMMARY", "DOC_PARSE",
                                             "DOC_EMBED", "MEMORY_EMBED", "ASR", "TTS",
                                             "MEDIA_CLEANUP", "DELETION"]),
    F("status", "string", "状态", enum=["PENDING", "RUNNING", "SUCCESS", "FAILED", "DEAD", "CANCELLED"]),
    F("attempts", "int32", "已尝试次数"),
    F("maxAttempts", "int32", "最大尝试次数"),
    F("tenantId", "int64", "租户 ID", req=False, nullable=True),
    F("userId", "int64", "用户 ID", req=False, nullable=True),
    F("scheduledAt", "string", "计划执行时间", fmt="date-time", req=False),
    F("startedAt", "string", "开始时间", fmt="date-time", req=False, nullable=True),
    F("finishedAt", "string", "结束时间", fmt="date-time", req=False, nullable=True),
    F("errorMessage", "string", "错误摘要（**已脱敏，无正文**）", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
]))
add(O("JobList", "任务列表（服务端分页）", [
    F("items", "array", "任务", items="JobDto"),
    F("total", "int64", "总数"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))
add(O("JobDetailDto", "任务详情（含执行日志，仍不含 payload 正文）", [
    F("job", "object", "任务", ref="JobDto"),
    F("payloadKeys", "array", "payload 的键名（只给键，不给值）", items="string", req=False),
    F("executions", "array", "执行日志", items="JobExecutionDto", req=False),
]))
add(O("JobExecutionDto", "任务执行日志（job_execution_log）", [
    F("attemptNo", "int32", "第几次尝试"),
    F("workerId", "string", "执行者标识"),
    F("status", "string", "状态", enum=["RUNNING", "SUCCESS", "FAILED"]),
    F("durationMs", "int32", "耗时", req=False, nullable=True),
    F("errorMessage", "string", "错误摘要", req=False, nullable=True),
    F("stackDigest", "string", "堆栈摘要哈希（**不返回堆栈原文**）", req=False, nullable=True),
    F("startedAt", "string", "开始时间", fmt="date-time"),
]))

# --------------------------------------------------------------------------- #
# 29. 后台审计
# --------------------------------------------------------------------------- #
add(O("AuditLogDto", "审计日志（audit_log，**detail 已脱敏**）", [
    F("id", "int64", "日志 ID"),
    F("actorType", "string", "操作者类型", enum=["USER", "ADMIN", "SYSTEM"]),
    F("actorId", "int64", "操作者 ID", req=False, nullable=True),
    F("actorName", "string", "操作者名称（脱敏）", req=False, nullable=True),
    F("action", "string", "动作，如 AGENT_CREATE / QUOTA_ADJUST / ACCOUNT_DELETED"),
    F("resourceType", "string", "资源类型", req=False, nullable=True),
    F("resourceId", "int64", "资源 ID", req=False, nullable=True),
    F("result", "string", "结果", enum=["SUCCESS", "FAILURE", "DENIED"]),
    F("reason", "string", "原因（后台敏感操作必填）", req=False, nullable=True),
    F("ipAddress", "string", "来源 IP（按权限脱敏）", req=False, nullable=True),
    F("requestId", "string", "请求追踪 ID", req=False, nullable=True),
    F("createdAt", "string", "发生时间", fmt="date-time"),
]))
add(O("AuditLogList", "审计列表（服务端分页）", [
    F("items", "array", "日志", items="AuditLogDto"),
    F("total", "int64", "总数"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))
add(O("AuditLogDetailDto", "审计详情（detail 字段已按白名单裁剪）", [
    F("log", "object", "日志", ref="AuditLogDto"),
    F("detail", "object", "结构化细节（**禁止含聊天/记忆正文**）", req=False),
    F("userAgent", "string", "客户端 UA", req=False, nullable=True),
]))

# --------------------------------------------------------------------------- #
# 30. 数据删除
# --------------------------------------------------------------------------- #
add(O("AccountDeletionRequest", "账号注销申请", [
    F("password", "string", "当前密码（二次确认）", fmt="password"),
    F("reason", "string", "注销原因（可选，仅用于产品改进，脱敏后统计）", max=500, req=False),
]))
add(O("AccountDeletionResponse", "注销申请受理结果", [
    F("requestId", "int64", "申请 ID"),
    F("status", "string", "状态", enum=["COOLING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED"]),
    F("executeAt", "string", "计划执行时间（默认 now+7d）", fmt="date-time"),
    F("cancellable", "boolean", "冷静期内是否可撤销"),
]))
add(O("ExportRequestView", "数据导出申请状态（异步生成 JSON 包）", [
    F("requestId", "int64", "导出任务 ID（async_job.id）"),
    F("status", "string", "状态：生成中 / 可下载 / 已过期 / 失败",
      enum=["PROCESSING", "READY", "EXPIRED", "FAILED"]),
    F("requestedAt", "string", "发起时间", fmt="date-time"),
    F("expiresAt", "string", "产物保留到期时间（生成后 7 天）", fmt="date-time",
      req=False, nullable=True),
    F("sizeBytes", "int64", "导出包字节数", req=False, nullable=True),
    F("downloadUrl", "string",
      "预签名下载链接（仅 status=READY 且未过期时有值，有效期 10 分钟）",
      req=False, nullable=True),
]))
add(O("DeletionRequestDto", "注销申请（后台视图）", [
    F("id", "int64", "申请 ID"),
    F("userId", "int64", "用户 ID（脱敏后为空）", req=False, nullable=True),
    F("userEmail", "string", "用户邮箱（脱敏）", req=False, nullable=True),
    F("scopeType", "string", "删除粒度", enum=["ACCOUNT", "CONVERSATION", "MEMORY", "MEMORY_RANGE"]),
    F("status", "string", "状态", enum=["COOLING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED"]),
    F("requestedAt", "string", "申请时间", fmt="date-time"),
    F("executeAt", "string", "计划执行时间", fmt="date-time", req=False),
    F("startedAt", "string", "开始执行", fmt="date-time", req=False, nullable=True),
    F("finishedAt", "string", "完成时间", fmt="date-time", req=False, nullable=True),
    F("stepStatus", "object", "分步执行进度（表名 → DONE/FAILED/SKIPPED）", req=False),
    F("errorMessage", "string", "失败原因", req=False, nullable=True),
]))
add(O("DeletionRequestList", "注销申请列表（服务端分页）", [
    F("items", "array", "申请", items="DeletionRequestDto"),
    F("total", "int64", "总数"),
    F("page", "int32", "当前页"),
    F("size", "int32", "每页大小"),
]))


# --------------------------------------------------------------------------- #
# 补充：列表接口的分页元素、后台写请求 DTO
# （接口侧用 page_items= / body= 引用，保证没有「无人引用」的孤儿 schema）
# --------------------------------------------------------------------------- #
add(O("QuotaRuleDto", "额度与计费规则（billing_rule / credit_rule 的统一视图）", [
    F("id", "int64", "规则 ID"),
    F("ruleType", "string", "规则类型：BILLING=按量计费，CREDIT=发放/赠送", enum=["BILLING", "CREDIT"]),
    F("code", "string", "规则 code（唯一）"),
    F("name", "string", "名称"),
    F("unit", "string", "计费单位（如 1k_tokens / call / request）", req=False, nullable=True),
    F("unitPrice", "number", "单价", req=False, nullable=True),
    F("currency", "string", "币种", req=False, nullable=True),
    F("triggerEvent", "string", "触发事件（CREDIT 专用，如 SUBSCRIBE / DAILY_LOGIN）", req=False, nullable=True),
    F("amount", "int64", "发放数量（CREDIT 专用）", req=False, nullable=True),
    F("maxPerPeriod", "int64", "每周期上限（CREDIT 专用）", req=False, nullable=True),
    F("period", "string", "周期（CREDIT 专用）", req=False, nullable=True),
    F("priority", "int32", "优先级（数值越大越优先）", req=False),
    F("effectiveFrom", "string", "生效开始", fmt="date-time", req=False, nullable=True),
    F("effectiveTo", "string", "生效结束（null 表示长期）", fmt="date-time", req=False, nullable=True),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"]),
    F("remark", "string", "备注", req=False, nullable=True),
]))
add(O("QuotaRuleList", "计费与赠送规则列表（BILLING + CREDIT 合并视图）", [
    F("items", "array", "规则", items="QuotaRuleDto"),
]))
add(O("QuotaRuleUpsertRequest", "更新计费/赠送规则（按 code upsert，整批生效）", [
    F("items", "array", "规则列表（全量提交，未出现的 code 不受影响）", items="QuotaRuleUpsertItem"),
    F("reason", "string", "变更原因，≥5 字符（必填，进 audit_log）", min=5, max=500),
]))
add(O("QuotaRuleUpsertItem", "单条规则变更", [
    F("ruleType", "string", "规则类型", enum=["BILLING", "CREDIT"]),
    F("code", "string", "规则 code"),
    F("name", "string", "名称"),
    F("unit", "string", "计费单位", req=False),
    F("unitPrice", "number", "单价", req=False),
    F("currency", "string", "币种", req=False),
    F("triggerEvent", "string", "触发事件", req=False),
    F("amount", "int64", "发放数量", req=False),
    F("maxPerPeriod", "int64", "每周期上限", req=False),
    F("period", "string", "周期", req=False),
    F("priority", "int32", "优先级", req=False),
    F("effectiveFrom", "string", "生效开始", fmt="date-time", req=False),
    F("effectiveTo", "string", "生效结束", fmt="date-time", req=False),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"], req=False),
    F("remark", "string", "备注", req=False),
]))
add(O("QuotaAnomalyDto", "额度异常（负余额 / 超发 / 结算差异）", [
    F("accountId", "int64", "额度账户 ID"),
    F("userId", "int64", "用户 ID"),
    F("quotaType", "string", "额度类型", enum=["TOKEN", "STORAGE", "CALL"]),
    F("anomalyType", "string", "异常类型", enum=["NEGATIVE_BALANCE", "OVER_GRANT", "SETTLE_MISMATCH"]),
    F("balance", "int64", "当前余额"),
    F("expected", "int64", "应有值（按流水推算）", req=False, nullable=True),
    F("diff", "int64", "差异值", req=False, nullable=True),
    F("detectedAt", "string", "发现时间", fmt="date-time"),
]))
add(O("UsageAggregateDto", "用量聚合行（按日 / 按模型 / 按用户）", [
    F("key", "string", "分组键（日期 / 模型 code / 用户 ID）"),
    F("day", "string", "日期（groupBy=DAY 时有值）", fmt="date", req=False, nullable=True),
    F("modelCode", "string", "模型 code（groupBy=MODEL 时有值）", req=False, nullable=True),
    F("userId", "int64", "用户 ID（groupBy=USER 时有值）", req=False, nullable=True),
    F("requestCount", "int64", "调用次数"),
    F("promptTokens", "int64", "输入 token"),
    F("completionTokens", "int64", "输出 token"),
    F("totalTokens", "int64", "总 token"),
    F("failureCount", "int64", "失败次数", req=False),
    F("estimatedCost", "number", "估算成本"),
    F("currency", "string", "币种", req=False),
]))
add(O("RoleDto", "后台角色（role）", [
    F("id", "int64", "角色 ID"),
    F("code", "string", "角色 code，如 SUPER_ADMIN"),
    F("name", "string", "名称"),
    F("description", "string", "说明", req=False, nullable=True),
    F("builtin", "boolean", "是否内置（内置角色不可删）"),
    F("permissions", "array", "该角色的权限码集合", items="string", req=False),
]))
add(O("PermissionDto", "权限码（permission）", [
    F("code", "string", "权限码，如 admin:user:read"),
    F("name", "string", "名称"),
    F("module", "string", "所属模块"),
    F("action", "string", "动作", enum=["READ", "WRITE", "DELETE", "EXECUTE", "PUBLISH"]),
    F("description", "string", "说明", req=False, nullable=True),
]))
add(O("KnowledgeStorageDto", "知识库存储统计（按空间聚合，**不含正文**）", [
    F("spaceId", "int64", "空间 ID"),
    F("spaceName", "string", "空间名"),
    F("agentId", "int64", "所属 Agent"),
    F("docCount", "int32", "文档数"),
    F("chunkCount", "int32", "切片数"),
    F("totalBytes", "int64", "占用字节"),
    F("updatedAt", "string", "最后更新", fmt="date-time", req=False, nullable=True),
]))
add(O("CleanupTaskDto", "媒体清理任务（media_cleanup_task，含前后计数 SQ-07）", [
    F("id", "int64", "任务 ID"),
    F("mediaId", "int64", "媒体 ID"),
    F("reason", "string", "清理原因",
      enum=["EXPIRED", "ORPHAN", "USER_DELETED", "ACCOUNT_DELETED", "FAILED_UPLOAD"]),
    F("status", "string", "状态", enum=["PENDING", "RUNNING", "SUCCESS", "FAILED", "DEAD", "CANCELLED"]),
    F("beforeCount", "int32", "清理前引用计数", req=False, nullable=True),
    F("afterCount", "int32", "清理后引用计数", req=False, nullable=True),
    F("executeAt", "string", "计划执行时间", fmt="date-time", req=False, nullable=True),
    F("finishedAt", "string", "完成时间", fmt="date-time", req=False, nullable=True),
    F("errorMessage", "string", "失败原因（已脱敏）", req=False, nullable=True),
]))
add(O("AdminCreateRequest", "新建管理员账号（初始密码通过邮件发送，不经此接口）", [
    F("username", "string", "登录账号，4~64 位", min=4, max=64),
    F("displayName", "string", "显示名", max=64),
    F("email", "string", "邮箱（接收初始密码）", fmt="email"),
    F("roleCodes", "array", "角色 code 列表（至少一个）", items="string"),
    F("sendInvite", "boolean", "是否立即发送邀请邮件（默认 true）", req=False),
]))
add(O("AdminUpdateRequest", "更新管理员账号", [
    F("displayName", "string", "显示名", max=64, req=False),
    F("roleCodes", "array", "角色 code 列表（全量替换）", items="string", req=False),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"], req=False),
    F("reason", "string", "操作原因，≥5 字符（必填，进审计）", min=5, max=500),
]))
add(O("AdminPasswordResetRequest", "重置管理员初始口令（仅超级管理员，需填原因）", [
    F("reason", "string", "操作原因，≥5 字符（必填，进审计）", min=5, max=500),
]))
add(O("AdminPasswordResetResponse", "重置口令结果：一次性初始口令（明文，仅本端点返回，须当面/安全渠道转交）", [
    F("username", "string", "被重置管理员的登录名"),
    F("initialPassword", "string", "新的一次性初始口令（24 位随机串，首次登录后应立即更换）"),
]))
add(O("PlanUpsertRequest", "新建/更新套餐（code 创建后不可改）", [
    F("code", "string", "套餐 code", req=False, max=32),
    F("name", "string", "名称", req=False, max=64),
    F("tier", "string", "档位", req=False),
    F("priceMonthly", "number", "月付价格", req=False),
    F("priceYearly", "number", "年付价格", req=False, nullable=True),
    F("currency", "string", "币种", req=False),
    F("monthlyTokenQuota", "int64", "每月 token 额度", req=False),
    F("storageQuotaBytes", "int64", "存储配额", req=False),
    F("knowledgeDocLimit", "int32", "知识文档上限", req=False),
    F("agentLimit", "int32", "Agent 上限", req=False),
    F("features", "object", "特性开关", req=False),
    F("status", "string", "状态", enum=["ACTIVE", "DISABLED"], req=False),
    F("sortOrder", "int32", "排序", req=False),
    F("reason", "string", "变更原因，≥5 字符（必填）", min=5, max=500),
]))
add(O("SecurityPolicyUpdateRequest", "更新安全策略（只传要改的项）", [
    F("passwordMinLength", "int32", "密码最小长度（8~64）", req=False),
    F("passwordRequireLetterDigit", "boolean", "必须含字母与数字", req=False),
    F("loginFailLockThreshold", "int32", "登录失败锁定阈值", req=False),
    F("loginLockMinutes", "int32", "锁定时长（分钟）", req=False),
    F("accessTokenTtlSeconds", "int32", "access token 有效期（秒）", req=False),
    F("refreshTokenTtlDays", "int32", "refresh token 有效期（天）", req=False),
    F("adminSessionTtlHours", "int32", "后台会话有效期（小时）", req=False),
    F("adminIpWhitelist", "array", "后台 IP 白名单（空数组表示不限制）", items="string", req=False),
    F("sensitiveOpRequireConfirm", "boolean", "敏感操作二次确认", req=False),
    F("reason", "string", "变更原因，≥5 字符（必填）", min=5, max=500),
]))
add(O("MediaCompleteRequest", "媒体上传完成确认（服务端据此回源校验大小与校验和）", [
    F("size", "int64", "实际字节数（必须与预签名声明一致）"),
    F("checksum", "string", "对象存储返回的 ETag 或 MD5", req=False, max=128),
    F("width", "int32", "图片宽度（IMAGE 必填）", req=False, nullable=True),
    F("height", "int32", "图片高度（IMAGE 必填）", req=False, nullable=True),
    F("durationMs", "int32", "音频时长（AUDIO 必填）", req=False, nullable=True),
]))
add(O("DeletionExecuteRequest", "后台立即执行注销（跳过冷静期）", [
    F("reason", "string", "执行原因，≥5 字符（必填，进审计）", min=5, max=500),
    F("confirmSubjectHash", "string", "二次确认：需与目标的 subject_hash 一致（防误操作）"),
]))
add(O("JobRetryRequest", "重试异步任务", [
    F("reason", "string", "重试原因，≥5 字符（必填，进审计）", min=5, max=500),
    F("resetAttempts", "boolean", "是否把 attempts 重置为 0（默认 true）", req=False),
]))

# ---------- 支付（§payments） ----------
add(O("PaymentCreateRequest", "创建支付订单（金额由服务端按套餐价计算，客户端不能传金额）", [
    F("planCode", "string", "目标套餐 code"),
    F("billingCycle", "string", "计费周期", enum=["MONTHLY", "YEARLY"]),
    F("channel", "string", "支付渠道", enum=["WECHAT", "ALIPAY"]),
]))
add(O("PaymentOrderDto", "支付订单", [
    F("orderNo", "string", "商户订单号"),
    F("channel", "string", "支付渠道", enum=["WECHAT", "ALIPAY"]),
    F("status", "string", "订单状态", enum=["CREATED", "PAID", "CLOSED", "FAILED"]),
    F("amountCents", "int64", "金额（分）"),
    F("currency", "string", "币种"),
    F("planCode", "string", "目标套餐 code"),
    F("billingCycle", "string", "计费周期", enum=["MONTHLY", "YEARLY"]),
    F("subject", "string", "商品标题"),
    F("payPayload", "string", "支付参数（微信 code_url / 支付宝 qr_code；已支付或失败时为空）", req=False, nullable=True),
    F("expiresAt", "string", "订单过期时间", fmt="date-time"),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("paidAt", "string", "支付时间", fmt="date-time", req=False, nullable=True),
]))
add(O("PaymentOrderList", "我的支付订单列表", [
    F("items", "array", "订单", items="PaymentOrderDto"),
    F("total", "int64", "总数"),
]))
add(O("AdminPaymentOrderDto", "后台支付订单视图（补用户与渠道交易号，供排障）", [
    F("orderNo", "string", "商户订单号"),
    F("userId", "int64", "用户 ID"),
    F("username", "string", "用户名", req=False, nullable=True),
    F("channel", "string", "支付渠道", enum=["WECHAT", "ALIPAY"]),
    F("status", "string", "订单状态", enum=["CREATED", "PAID", "CLOSED", "FAILED"]),
    F("amountCents", "int64", "金额（分）"),
    F("currency", "string", "币种"),
    F("planCode", "string", "目标套餐 code"),
    F("billingCycle", "string", "计费周期", enum=["MONTHLY", "YEARLY"]),
    F("externalTradeNo", "string", "渠道交易号", req=False, nullable=True),
    F("failReason", "string", "失败原因", req=False, nullable=True),
    F("createdAt", "string", "创建时间", fmt="date-time"),
    F("paidAt", "string", "支付时间", fmt="date-time", req=False, nullable=True),
]))
add(O("AdminPaymentOrderList", "后台支付订单列表", [
    F("items", "array", "订单", items="AdminPaymentOrderDto"),
    F("total", "int64", "总数"),
]))
