"""阶段 4 错误码单一事实源。

约定（与 docs/02-architecture/MODULE_DESIGN.md §2.3 一致）：
- 0 成功；1xxx 通用；11xx 认证；12xx Agent；13xx 会话；14xx 记忆；15xx 知识；
  16xx 模型；17xx 额度/订阅；18xx 媒体；19xx 任务/删除；20xx 后台。
- 每个错误码只出现一次，`ERROR_CODES.md` 与 `OPENAPI.yaml` 均由本文件生成。
- `retry` 表示客户端是否可原样重试（不含修改请求）。
"""

# 框架级错误码：任何接口都可能返回，不在每个接口的 errors 里逐条登记。
# 它们由全局异常处理器 / 过滤器链 / 网关统一产出（MODULE_DESIGN.md §4.1、§7.2）。
GLOBAL_CODES = ("1007", "1008", "1009", "1010", "1013")

# 异步任务结果码：不通过 HTTP 返回，写在 async_job.result / error_message 里，
# 由任务查询接口以数据字段呈现（故不需要登记到某个接口的 errors）。
JOB_RESULT_CODES = ("1508",)

# 防御性错误码：正常流程不会触发，仅作越权/违规访问的兜底
# （如 ArchUnit 保证后台 DTO 不含正文，一旦出现说明代码违规）。
DEFENSIVE_CODES = ("2013",)

# 以上三类之外，每个错误码必须至少被一个接口的 errors 登记（gen_openapi.py 校验）。
EXEMPT_CODES = GLOBAL_CODES + JOB_RESULT_CODES + DEFENSIVE_CODES

# code, 常量名, HTTP 状态, 中文提示（面向用户，不含内部细节）, 是否可重试, 触发条件与处理建议
ERRORS = [
    # ---------- 通用 1xxx ----------
    ("0", "OK", 200, "成功", False, "唯一成功码；HTTP 状态按具体接口，可为 200/201/202/204。"),
    ("1001", "INVALID_PARAM", 400, "参数不合法", False,
     "字段校验失败。响应 data.fieldErrors 给出 字段名 → 原因；客户端应就地提示，不重试。"),
    ("1002", "UNAUTHENTICATED", 401, "未登录或登录已失效", False,
     "缺少/过期/签名不符的 access token，或 refresh token 无效。客户端应跳登录页；登录接口的密码错误也用它（不区分邮箱是否存在）。"),
    ("1003", "FORBIDDEN", 403, "无权访问", False,
     "已登录但缺少所需权限码或作用域（如端用户 token 访问 /admin/**）。越权访问他人资源统一返回 1004，不用本码。"),
    ("1004", "NOT_FOUND", 404, "资源不存在", False,
     "资源不存在，或存在但不属于当前租户/用户。**故意不区分**，避免泄露资源存在性（SQ-04）。"),
    ("1005", "RATE_LIMITED", 429, "请求过于频繁，请稍后再试", True,
     "令牌桶耗尽。响应头 Retry-After 给出秒数；登录连续失败锁定也用本码。"),
    ("1006", "CONFLICT", 409, "资源状态冲突", False,
     "唯一约束冲突或状态不允许当前操作（如邮箱已注册、重复提交）。"),
    ("1007", "INTERNAL_ERROR", 500, "服务器内部错误", True,
     "未预期异常。响应含 requestId，日志可据此检索；**不返回堆栈**。"),
    ("1008", "SERVICE_UNAVAILABLE", 503, "服务暂时不可用", True,
     "依赖不可用（数据库/Redis/对象存储）或熔断打开。"),
    ("1009", "PAYLOAD_TOO_LARGE", 413, "请求体过大", False,
     "超过接口声明的大小上限（文件走预签名，不进本接口）。"),
    ("1010", "UNSUPPORTED_MEDIA_TYPE", 415, "不支持的内容类型", False,
     "Content-Type 不在接口允许列表，或文件扩展名/MIME 不在白名单。"),
    ("1011", "IDEMPOTENCY_IN_PROGRESS", 409, "相同请求正在处理中", True,
     "同一 Idempotency-Key 的首次请求尚未完成。客户端应等待后重试或轮询结果。"),
    ("1012", "IDEMPOTENCY_MISMATCH", 409, "幂等键已用于不同请求", False,
     "同一 Idempotency-Key 携带了不同请求体。客户端应换新 key；这是客户端缺陷。"),
    ("1013", "IDEMPOTENCY_KEY_REQUIRED", 400, "缺少 Idempotency-Key", False,
     "写接口要求该头（见各接口「幂等要求」），缺失即拒。"),

    # ---------- 认证 11xx ----------
    ("1101", "EMAIL_ALREADY_REGISTERED", 409, "邮箱已注册", False,
     "注册时邮箱（规范化后）已存在。**与 1006 并存**：注册接口优先返回本码以便客户端定位到邮箱字段。"),
    ("1102", "PASSWORD_TOO_WEAK", 400, "密码强度不足", False,
     "少于 10 位、或不同时含字母与数字。响应 data.hint 给出具体未满足项。"),
    ("1103", "ACCOUNT_LOCKED", 423, "账号已锁定", False,
     "连续 5 次密码错误，锁定 15 分钟。响应 data.lockedUntil 给出解锁时间（UTC）。"),
    ("1104", "ACCOUNT_DISABLED", 403, "账号已被禁用", False,
     "status=DISABLED（后台封禁）。需联系客服，客户端不提供自助解封。"),
    ("1105", "EMAIL_NOT_VERIFIED", 403, "邮箱未验证", False,
     "登录前置校验未通过。客户端引导至验证页并允许重发验证码。"),
    ("1106", "REFRESH_TOKEN_INVALID", 401, "登录状态已失效", False,
     "refresh token 不存在、已过期或哈希不匹配。客户端清本地凭证并跳登录。"),
    ("1107", "REFRESH_TOKEN_REUSED", 401, "检测到凭证重放，请重新登录", False,
     "已 ROTATED 的 refresh token 被再次使用 → 吊销该 device 全部会话（安全响应）。客户端必须清凭证。"),
    ("1108", "VERIFY_CODE_INVALID", 400, "验证码不正确", False, "验证码与目标不匹配。"),
    ("1109", "VERIFY_CODE_EXPIRED", 400, "验证码已过期", False, "验证码超过有效期（默认 10 分钟）或已使用。"),
    ("1110", "RESET_TOKEN_INVALID", 400, "重置链接已失效", False, "找回密码 token 无效、过期或已使用。"),
    ("1111", "SESSION_NOT_FOUND", 404, "会话不存在", False, "登出指定会话/设备时目标不存在或已吊销。"),
    ("1112", "DEVICE_NOT_FOUND", 404, "设备不存在", False, "设备注册/解绑时目标不存在或不属于当前用户。"),
    ("1113", "ACCOUNT_PENDING_DELETION", 403, "账号注销处理中", False,
     "status=PENDING_DELETION 期间禁止登录与写操作；仅允许查询注销状态与撤销注销。"),

    # ---------- Agent 12xx ----------
    ("1201", "AGENT_QUOTA_EXCEEDED", 403, "Agent 数量已达上限", False,
     "套餐 agent_limit（V1=1）已用满。响应 data 附 current/limit 与升级引导；客户端可提示归档或升级。"),
    ("1202", "AGENT_NOT_FOUND", 404, "Agent 不存在", False, "含越权访问。"),
    ("1203", "AGENT_ARCHIVED", 409, "Agent 已归档", False,
     "归档状态下禁止对话、改人格、换模型；需先 restore。"),
    ("1204", "PERSONA_VERSION_CONFLICT", 409, "人格版本冲突", False,
     "并发编辑：请求携带的 versionNo 与当前不一致。客户端应刷新后重试。"),
    ("1205", "AGENT_NAME_INVALID", 400, "Agent 名称不合法", False, "空、超长（>32）或含控制字符。"),
    ("1206", "PERSONA_EMPTY", 400, "人格内容不能为空", False, "保存人格时 identity_text 与 greeting_text 均为空。"),
    ("1207", "GROWTH_NOT_AVAILABLE", 404, "成长档案尚未生成", False, "Agent 首次对话后才生成成长档案；客户端展示空态。"),

    # ---------- 会话 13xx ----------
    ("1301", "CONVERSATION_NOT_FOUND", 404, "会话不存在", False, "含越权访问。"),
    ("1302", "MESSAGE_NOT_FOUND", 404, "消息不存在", False, "含越权访问。"),
    ("1303", "MESSAGE_NOT_CANCELLABLE", 409, "当前消息状态不可取消", False,
     "仅 PENDING/STREAMING 可取消；终态（COMPLETED/FAILED/CANCELLED）返回本码。"),
    ("1304", "STREAM_TICKET_INVALID", 403, "流式票据无效", False,
     "ticket 不存在、已使用或不属于当前租户+用户。客户端需重新发送消息获取新 ticket。"),
    ("1305", "STREAM_TICKET_EXPIRED", 410, "流式票据已过期", False, "ticket TTL（300s）到期。"),
    ("1306", "STREAM_ALREADY_ACTIVE", 409, "该消息已有活跃流", False,
     "同一 messageId 已有 SSE 连接。客户端应先断开或改用 resume。"),
    ("1307", "MESSAGE_TOO_LONG", 400, "消息内容超长", False, "content 超过 message.max_length（默认 8000 字符）。"),
    ("1308", "CONTENT_BLOCKED", 400, "内容不合规", False,
     "命中敏感词/内容安全规则。响应不返回命中的具体词（避免对抗性试探）。"),
    ("1309", "CONVERSATION_ARCHIVED", 409, "会话已归档", False, "归档会话禁止发消息；需先取消归档。"),
    ("1310", "STREAM_CONCURRENCY_LIMIT", 429, "并发流式连接过多", True,
     "单用户 SSE 并发超限（默认 3）或实例信号量耗尽（默认 150）。Retry-After 给出建议间隔。"),
    ("1311", "SEQ_CONFLICT", 409, "消息序号冲突", True,
     "seq 分配并发冲突（应极少发生，内部重试一次后仍失败才外抛）。"),
    ("1312", "MESSAGE_NOT_DELETABLE", 409, "当前消息状态不可删除", False, "STREAMING 中禁止删除。"),

    # ---------- 记忆 14xx ----------
    ("1401", "MEMORY_NOT_FOUND", 404, "记忆不存在", False, "含越权访问。"),
    ("1402", "MEMORY_CONFLICT_NOT_FOUND", 404, "冲突记录不存在", False, "含越权访问。"),
    ("1403", "MEMORY_ALREADY_RESOLVED", 409, "冲突已裁决", False,
     "resolution 已不是 PENDING。客户端应刷新列表。"),
    ("1404", "MEMORY_LOCKED", 409, "记忆已锁定", False,
     "is_locked=true 时自动更新一律转为待确认建议（C14），不允许直接改写值。"),
    ("1405", "MEMORY_CONFIRMATION_EXPIRED", 410, "确认请求已过期", False, "memory_confirmation 超过 expires_at 自动置 EXPIRED。"),
    ("1406", "MEMORY_SLOT_DUPLICATE", 409, "同槽位记忆已存在", False,
     "手动新增时 (agent_id, memory_type, memory_key) 已存在有效记忆；应改用 PATCH。"),
    ("1407", "MEMORY_DELETION_IN_PROGRESS", 409, "删除任务进行中", False, "同一目标已有 PENDING/RUNNING 的删除任务。"),

    # ---------- 知识 15xx ----------
    ("1501", "SPACE_NOT_FOUND", 404, "知识空间不存在", False, "含越权访问。"),
    ("1502", "DOCUMENT_NOT_FOUND", 404, "文档不存在", False, "含越权访问。"),
    ("1503", "DOCUMENT_TYPE_UNSUPPORTED", 415, "不支持的文档类型", False,
     "扩展名/MIME 不在白名单（pdf/docx/txt/md）。"),
    ("1504", "DOCUMENT_TOO_LARGE", 413, "文档超过大小上限", False, "单文件上限见 system_config.knowledge.max_file_bytes（默认 20 MiB）。"),
    ("1505", "SPACE_DOC_LIMIT_EXCEEDED", 403, "文档数量已达上限", False, "套餐 knowledge_doc_limit 已满。"),
    ("1506", "SPACE_STORAGE_LIMIT_EXCEEDED", 403, "知识库存储已满", False, "空间 total_bytes 超过配额。"),
    ("1507", "DOCUMENT_NOT_UPLOADED", 409, "对象尚未上传", False,
     "complete 时对象存储 HEAD 不到对象，或大小与声明不一致。"),
    ("1508", "DOCUMENT_PARSE_FAILED", 422, "文档解析失败", False,
     "解析任务失败（加密 PDF、损坏文件等）。data.parseError 给脱敏摘要；可删后重传。"),
    ("1509", "EMBEDDING_FAILED", 502, "向量化失败", True,
     "embedding 上游错误或超时。文档保持 INDEXING，可触发 reindex。"),
    ("1510", "DOCUMENT_STATE_INVALID", 409, "文档当前状态不支持该操作", False,
     "如对 READY 文档重复 complete。data.currentStatus 给出实际状态。"),

    # ---------- 模型 16xx ----------
    ("1601", "APIKEY_INVALID", 400, "API Key 无效", False,
     "上游返回 401/403。user_api_key.status 置 INVALID，引用它的 agent_model_config 标记不可用。"),
    ("1602", "APIKEY_QUOTA", 402, "API Key 余额不足或超限", False,
     "上游返回 402/429（欠费）。**不改 status**；提示用户充值或换 key。"),
    ("1603", "MODEL_UPSTREAM_TIMEOUT", 504, "模型服务响应超时", True,
     "上游网络错误/超时。**不改 key status**（区别于 1601）；客户端可重试。BYOK 测试场景此前记为 APIKEY_UNREACHABLE，语义相同，统一用本码。"),
    ("1604", "MODEL_NOT_AVAILABLE", 409, "模型不可用", False,
     "模型已下线/被禁用，或当前租户无权使用。响应 data 附缺失能力明细。"),
    ("1605", "MODEL_LACKS_VISION", 409, "当前模型不支持图片", False,
     "会话含图片但所选模型 supports_image=false。客户端提示切换模型（附可用视觉模型列表）。"),
    ("1606", "MODEL_UPSTREAM_ERROR", 502, "模型服务返回错误", True,
     "上游 4xx/5xx（非鉴权、非限流）。已按指数退避重试 max_retries 次仍失败。"),
    ("1607", "MODEL_RATE_LIMITED", 429, "模型服务限流", True, "上游 429。网关已退避重试；最终失败外抛本码。"),
    ("1608", "APIKEY_DUPLICATE", 409, "该 Key 已添加", False, "同 provider 下 key 指纹重复。"),
    ("1609", "APIKEY_NOT_FOUND", 404, "API Key 不存在", False, "含越权访问。"),
    ("1610", "PROVIDER_NOT_FOUND", 404, "模型供应商不存在", False, "provider code 不存在或已禁用。"),
    ("1611", "MODEL_CIRCUIT_OPEN", 503, "模型服务熔断中", True,
     "Resilience4j 熔断打开。Retry-After 给出冷却剩余秒数。"),
    ("1612", "BYOK_NOT_ENABLED", 403, "当前套餐不支持自带 Key", False,
     "entitlement.byok_enabled=false。响应 data 附升级引导。"),

    # ---------- 额度/订阅 17xx ----------
    ("1701", "QUOTA_ACCOUNT_NOT_FOUND", 404, "额度账户不存在", False, "未初始化或类型不支持。"),
    ("1702", "QUOTA_EXHAUSTED", 402, "额度已用尽", False,
     "available_amount < 预估消耗。**只阻断平台模型**；Agent/记忆/会话/知识库仍可用（C12）。响应 data 含 canUseBYOK/resetAt/plans。"),
    ("1703", "QUOTA_RESERVE_FAILED", 409, "额度预扣失败", True,
     "乐观锁版本冲突（并发扣减）。整事务回滚，消息不落库；客户端可重试。"),
    ("1704", "PLAN_NOT_FOUND", 404, "套餐不存在", False, "plan code 不存在或已下架。"),
    ("1705", "SUBSCRIPTION_NOT_FOUND", 404, "订阅不存在", False, "用户无有效订阅记录。"),
    ("1706", "SUBSCRIPTION_STATE_INVALID", 409, "订阅状态不支持该操作", False, "如已 CANCELLED 再取消。"),
    ("1707", "ENTITLEMENT_DENIED", 403, "当前套餐未包含该能力", False,
     "entitlement 校验失败（tts_enabled/export_enabled 等）。data.entitlementKey 指出具体项。"),
    ("1708", "QUOTA_AMOUNT_INVALID", 400, "额度数量不合法", False, "amount 为 0 或超出单次调整上限。"),
    ("1709", "PAYMENT_CHANNEL_UNAVAILABLE", 503, "支付通道不可用", True,
     "所选渠道未配置商户参数（diewei.payment.* 缺失）或上游下单失败。**明确失败，不伪造已支付**；"
     "响应 data 含已配置的可用渠道列表；可重试或改选其它渠道。"),
    ("1710", "PAYMENT_ORDER_NOT_FOUND", 404, "支付订单不存在", False, "orderNo 不存在或不属于当前用户（含越权）。"),

    # ---------- 媒体 18xx ----------
    ("1801", "MEDIA_NOT_FOUND", 404, "媒体资源不存在", False, "含越权访问。"),
    ("1802", "MEDIA_TYPE_UNSUPPORTED", 415, "不支持的媒体类型", False,
     "媒体类型/格式不在白名单（IMAGE: jpg/png/webp；AUDIO: m4a/wav/mp3）。"),
    ("1803", "MEDIA_TOO_LARGE", 413, "媒体文件过大", False, "图片 >10 MiB、音频 >25 MiB 或时长 >120s。"),
    ("1804", "MEDIA_NOT_UPLOADED", 409, "媒体尚未上传完成", False, "complete 时对象不存在或大小不符。"),
    ("1805", "MEDIA_EXPIRED", 410, "媒体已过期", False, "超过 expires_at 且已被清理任务删除；需重新上传。"),
    ("1806", "ASR_NOT_CONFIGURED", 503, "语音转写服务未配置", False,
     "TBD-02 未落地。**明确失败，不伪造文本**；任务置 FAILED，error=SERVICE_NOT_CONFIGURED。"),
    ("1807", "TTS_NOT_CONFIGURED", 503, "语音合成服务未配置", False, "同上，任务置 FAILED；文本仍可见（AC-MM-04）。"),
    ("1808", "TRANSCRIBE_JOB_NOT_FOUND", 404, "转写任务不存在", False, "jobId 不存在或不属于当前用户。"),
    ("1809", "MEDIA_REFERENCED", 409, "媒体仍被引用", False, "ref_count > 0 时禁止硬删，应先解除引用。"),

    # ---------- 任务/删除 19xx ----------
    ("1901", "JOB_NOT_FOUND", 404, "任务不存在", False, "async_job 不存在。"),
    ("1902", "JOB_STATE_INVALID", 409, "任务状态不支持该操作", False,
     "仅 FAILED/DEAD 可重试；PENDING/RUNNING 拒绝。data.currentStatus 给出实际状态。"),
    ("1903", "JOB_RETRY_EXHAUSTED", 409, "任务重试次数已用尽", False, "attempts >= max_attempts，需人工介入。"),
    ("1904", "DELETION_REQUEST_NOT_FOUND", 404, "注销申请不存在", False, "当前用户无进行中的注销申请。"),
    ("1905", "DELETION_ALREADY_EXECUTED", 409, "注销已执行，无法撤销", False,
     "status 已进入 RUNNING/SUCCEEDED。数据已不可恢复。"),
    ("1906", "DELETION_COOLING_OFF", 409, "冷静期内不可重复申请", False, "已有 COOLING 申请，需先撤销。"),
    ("1907", "PASSWORD_MISMATCH", 400, "密码不正确", False, "敏感操作（注销、改密）的二次校验失败。"),

    # ---------- 后台 20xx ----------
    ("2001", "ADMIN_AUTH_REQUIRED", 401, "请先登录管理后台", False,
     "缺少 ADMIN audience 的 token。**端用户 token 访问 /admin/** 也返回本码**（域隔离，不提示 token 有效但域错）。"),
    ("2002", "ADMIN_PERMISSION_DENIED", 403, "缺少操作权限", False,
     "RBAC 权限码不匹配。data.requiredPermission 指出所需权限码，便于前端引导。"),
    ("2003", "ADMIN_ACCOUNT_LOCKED", 423, "管理员账号已锁定", False, "连续失败锁定，或账号被停用。"),
    ("2004", "ADMIN_TOTP_REQUIRED", 401, "需要动态验证码", False, "已启用 TOTP 但本次请求未携带；客户端切到验证码输入。"),
    ("2005", "ADMIN_TOTP_INVALID", 401, "动态验证码不正确", False, "TOTP 校验失败（含时间窗偏移过大）。"),
    ("2006", "ADMIN_CANNOT_MODIFY_SELF", 409, "不能对当前登录账号执行该操作", False,
     "禁止自我停用/自我降权，避免把自己锁在门外。"),
    ("2007", "ADMIN_LAST_SUPER_ADMIN", 409, "至少保留一个超级管理员", False, "删除/降权最后一个 SUPER_ADMIN 被拒。"),
    ("2008", "CONFIG_NOT_EDITABLE", 409, "该配置项不允许通过接口修改", False,
     "editable=false（如内部开关）。"),
    ("2009", "CONFIG_VALUE_INVALID", 400, "配置值不合法", False,
     "类型与 value_type 不符，或超出允许范围。data.expectedType 给出期望类型。"),
    ("2010", "USER_NOT_FOUND", 404, "用户不存在", False, "后台按 id/邮箱查询无结果。"),
    ("2011", "USER_STATE_INVALID", 409, "用户状态不支持该操作", False,
     "如对 PENDING_DELETION 用户执行封禁。"),
    ("2012", "REASON_REQUIRED", 400, "必须填写操作原因", False,
     "后台敏感操作（调整额度、封禁、改配置、删数据）reason 必填且 ≥5 字符。"),
    ("2013", "CONTENT_ACCESS_FORBIDDEN", 403, "后台不得读取用户内容", False,
     "红线（C7/D-011）：任何后台接口都不得返回聊天/记忆/文档正文。此码表示请求触达了被禁止的字段。"),
    ("2014", "ADMIN_ONBOARDING_UNAVAILABLE", 503, "管理员开通通道不可用", False,
     "新建管理员时 sendInvite=true 但邮件通道未接入（diewei.mail.* 未配置），无法下发初始密码。"
     "改用 sendInvite=false 建号后再调用『重置初始口令』接口下发。"),
]

# 码 → 记录
BY_CODE = {e[0]: e for e in ERRORS}

# 按区段分组的标题
SEGMENTS = [
    ("1xxx", "通用", 1000, 1099),
    ("11xx", "认证与账号", 1100, 1199),
    ("12xx", "Agent", 1200, 1299),
    ("13xx", "会话与消息", 1300, 1399),
    ("14xx", "记忆", 1400, 1499),
    ("15xx", "知识库", 1500, 1599),
    ("16xx", "模型与 API Key", 1600, 1699),
    ("17xx", "额度与订阅", 1700, 1799),
    ("18xx", "媒体与语音", 1800, 1899),
    ("19xx", "异步任务与数据删除", 1900, 1999),
    ("20xx", "管理后台", 2000, 2099),
]


def segment_of(code: str):
    n = int(code)
    for key, title, lo, hi in SEGMENTS:
        if lo <= n <= hi:
            return key, title
    return "0", "成功"
