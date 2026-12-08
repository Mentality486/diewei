package com.diewei.common.api;

import org.springframework.http.HttpStatus;

/**
 * 平台错误码。
 *
 * <p>本文件由 {@code tools/codegen/gen_java_errorcode.py} 从阶段 4 的单一事实源
 * {@code tools/api/api_errors.py} 生成，<b>请勿手工编辑</b>。
 * 需要新增或修改错误码时，改源文件后重新执行：
 * <pre>python3 tools/codegen/gen_java_errorcode.py</pre>
 * 并用 {@code --check} 断言产物与源数据一致（CI 门禁）。
 *
 * <p>分段约定：
 * <ul>
 *   <li>{@code 0} —— 成功</li>
 *   <li>{@code 1xxx} —— 通用（1001~1013）</li>
 *   <li>{@code 11xx} —— 认证与账号</li>
 *   <li>{@code 12xx} —— Agent</li>
 *   <li>{@code 13xx} —— 会话与消息</li>
 *   <li>{@code 14xx} —— 记忆</li>
 *   <li>{@code 15xx} —— 知识库</li>
 *   <li>{@code 16xx} —— 模型与 API Key</li>
 *   <li>{@code 17xx} —— 额度与订阅</li>
 *   <li>{@code 18xx} —— 媒体与语音</li>
 *   <li>{@code 19xx} —— 异步任务与数据删除</li>
 *   <li>{@code 20xx} —— 管理后台</li>
 * </ul>
 *
 * <p>约定（与 {@code docs/04-api/ERROR_CODES.md} 一致）：
 * <ul>
 *   <li>业务码给客户端判分支，HTTP 状态码给网关与监控，两者同时设置。</li>
 *   <li>越权一律 {@link #NOT_FOUND}（不泄露资源存在性）；已认证但缺权限码用 {@link #FORBIDDEN}。</li>
 *   <li>{@code retryable} 表示客户端可在不改请求的前提下原样重试。</li>
 * </ul>
 */
public enum ErrorCode {

    /**
     * 唯一成功码；HTTP 状态按具体接口，可为 200/201/202/204。
     * <p>分段：成功；接口级，需在接口 errors 中登记。
     */
    OK("0", HttpStatus.OK, "成功", false),

    /**
     * 字段校验失败。响应 data.fieldErrors 给出 字段名 → 原因；客户端应就地提示，不重试。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    INVALID_PARAM("1001", HttpStatus.BAD_REQUEST, "参数不合法", false),

    /**
     * 缺少/过期/签名不符的 access token，或 refresh token 无效。客户端应跳登录页；登录接口的密码错误也用它（不区分邮箱是否存在）。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    UNAUTHENTICATED("1002", HttpStatus.UNAUTHORIZED, "未登录或登录已失效", false),

    /**
     * 已登录但缺少所需权限码或作用域（如端用户 token 访问 /admin/**）。越权访问他人资源统一返回 1004，不用本码。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    FORBIDDEN("1003", HttpStatus.FORBIDDEN, "无权访问", false),

    /**
     * 资源不存在，或存在但不属于当前租户/用户。**故意不区分**，避免泄露资源存在性（SQ-04）。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    NOT_FOUND("1004", HttpStatus.NOT_FOUND, "资源不存在", false),

    /**
     * 令牌桶耗尽。响应头 Retry-After 给出秒数；登录连续失败锁定也用本码。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    RATE_LIMITED("1005", HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试", true),

    /**
     * 唯一约束冲突或状态不允许当前操作（如邮箱已注册、重复提交）。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    CONFLICT("1006", HttpStatus.CONFLICT, "资源状态冲突", false),

    /**
     * 未预期异常。响应含 requestId，日志可据此检索；**不返回堆栈**。
     * <p>分段：通用；框架级，由全局异常处理器统一产出。
     */
    INTERNAL_ERROR("1007", HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误", true),

    /**
     * 依赖不可用（数据库/Redis/对象存储）或熔断打开。
     * <p>分段：通用；框架级，由全局异常处理器统一产出。
     */
    SERVICE_UNAVAILABLE("1008", HttpStatus.SERVICE_UNAVAILABLE, "服务暂时不可用", true),

    /**
     * 超过接口声明的大小上限（文件走预签名，不进本接口）。
     * <p>分段：通用；框架级，由全局异常处理器统一产出。
     */
    PAYLOAD_TOO_LARGE("1009", HttpStatus.PAYLOAD_TOO_LARGE, "请求体过大", false),

    /**
     * Content-Type 不在接口允许列表，或文件扩展名/MIME 不在白名单。
     * <p>分段：通用；框架级，由全局异常处理器统一产出。
     */
    UNSUPPORTED_MEDIA_TYPE("1010", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "不支持的内容类型", false),

    /**
     * 同一 Idempotency-Key 的首次请求尚未完成。客户端应等待后重试或轮询结果。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    IDEMPOTENCY_IN_PROGRESS("1011", HttpStatus.CONFLICT, "相同请求正在处理中", true),

    /**
     * 同一 Idempotency-Key 携带了不同请求体。客户端应换新 key；这是客户端缺陷。
     * <p>分段：通用；接口级，需在接口 errors 中登记。
     */
    IDEMPOTENCY_MISMATCH("1012", HttpStatus.CONFLICT, "幂等键已用于不同请求", false),

    /**
     * 写接口要求该头（见各接口「幂等要求」），缺失即拒。
     * <p>分段：通用；框架级，由全局异常处理器统一产出。
     */
    IDEMPOTENCY_KEY_REQUIRED("1013", HttpStatus.BAD_REQUEST, "缺少 Idempotency-Key", false),

    /**
     * 注册时邮箱（规范化后）已存在。**与 1006 并存**：注册接口优先返回本码以便客户端定位到邮箱字段。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    EMAIL_ALREADY_REGISTERED("1101", HttpStatus.CONFLICT, "邮箱已注册", false),

    /**
     * 少于 10 位、或不同时含字母与数字。响应 data.hint 给出具体未满足项。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    PASSWORD_TOO_WEAK("1102", HttpStatus.BAD_REQUEST, "密码强度不足", false),

    /**
     * 连续 5 次密码错误，锁定 15 分钟。响应 data.lockedUntil 给出解锁时间（UTC）。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    ACCOUNT_LOCKED("1103", HttpStatus.LOCKED, "账号已锁定", false),

    /**
     * status=DISABLED（后台封禁）。需联系客服，客户端不提供自助解封。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    ACCOUNT_DISABLED("1104", HttpStatus.FORBIDDEN, "账号已被禁用", false),

    /**
     * 登录前置校验未通过。客户端引导至验证页并允许重发验证码。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    EMAIL_NOT_VERIFIED("1105", HttpStatus.FORBIDDEN, "邮箱未验证", false),

    /**
     * refresh token 不存在、已过期或哈希不匹配。客户端清本地凭证并跳登录。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    REFRESH_TOKEN_INVALID("1106", HttpStatus.UNAUTHORIZED, "登录状态已失效", false),

    /**
     * 已 ROTATED 的 refresh token 被再次使用 → 吊销该 device 全部会话（安全响应）。客户端必须清凭证。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    REFRESH_TOKEN_REUSED("1107", HttpStatus.UNAUTHORIZED, "检测到凭证重放，请重新登录", false),

    /**
     * 验证码与目标不匹配。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    VERIFY_CODE_INVALID("1108", HttpStatus.BAD_REQUEST, "验证码不正确", false),

    /**
     * 验证码超过有效期（默认 10 分钟）或已使用。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    VERIFY_CODE_EXPIRED("1109", HttpStatus.BAD_REQUEST, "验证码已过期", false),

    /**
     * 找回密码 token 无效、过期或已使用。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    RESET_TOKEN_INVALID("1110", HttpStatus.BAD_REQUEST, "重置链接已失效", false),

    /**
     * 登出指定会话/设备时目标不存在或已吊销。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    SESSION_NOT_FOUND("1111", HttpStatus.NOT_FOUND, "会话不存在", false),

    /**
     * 设备注册/解绑时目标不存在或不属于当前用户。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    DEVICE_NOT_FOUND("1112", HttpStatus.NOT_FOUND, "设备不存在", false),

    /**
     * status=PENDING_DELETION 期间禁止登录与写操作；仅允许查询注销状态与撤销注销。
     * <p>分段：认证与账号；接口级，需在接口 errors 中登记。
     */
    ACCOUNT_PENDING_DELETION("1113", HttpStatus.FORBIDDEN, "账号注销处理中", false),

    /**
     * 套餐 agent_limit（V1=1）已用满。响应 data 附 current/limit 与升级引导；客户端可提示归档或升级。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    AGENT_QUOTA_EXCEEDED("1201", HttpStatus.FORBIDDEN, "Agent 数量已达上限", false),

    /**
     * 含越权访问。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    AGENT_NOT_FOUND("1202", HttpStatus.NOT_FOUND, "Agent 不存在", false),

    /**
     * 归档状态下禁止对话、改人格、换模型；需先 restore。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    AGENT_ARCHIVED("1203", HttpStatus.CONFLICT, "Agent 已归档", false),

    /**
     * 并发编辑：请求携带的 versionNo 与当前不一致。客户端应刷新后重试。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    PERSONA_VERSION_CONFLICT("1204", HttpStatus.CONFLICT, "人格版本冲突", false),

    /**
     * 空、超长（>32）或含控制字符。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    AGENT_NAME_INVALID("1205", HttpStatus.BAD_REQUEST, "Agent 名称不合法", false),

    /**
     * 保存人格时 identity_text 与 greeting_text 均为空。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    PERSONA_EMPTY("1206", HttpStatus.BAD_REQUEST, "人格内容不能为空", false),

    /**
     * Agent 首次对话后才生成成长档案；客户端展示空态。
     * <p>分段：Agent；接口级，需在接口 errors 中登记。
     */
    GROWTH_NOT_AVAILABLE("1207", HttpStatus.NOT_FOUND, "成长档案尚未生成", false),

    /**
     * 含越权访问。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    CONVERSATION_NOT_FOUND("1301", HttpStatus.NOT_FOUND, "会话不存在", false),

    /**
     * 含越权访问。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    MESSAGE_NOT_FOUND("1302", HttpStatus.NOT_FOUND, "消息不存在", false),

    /**
     * 仅 PENDING/STREAMING 可取消；终态（COMPLETED/FAILED/CANCELLED）返回本码。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    MESSAGE_NOT_CANCELLABLE("1303", HttpStatus.CONFLICT, "当前消息状态不可取消", false),

    /**
     * ticket 不存在、已使用或不属于当前租户+用户。客户端需重新发送消息获取新 ticket。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    STREAM_TICKET_INVALID("1304", HttpStatus.FORBIDDEN, "流式票据无效", false),

    /**
     * ticket TTL（300s）到期。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    STREAM_TICKET_EXPIRED("1305", HttpStatus.GONE, "流式票据已过期", false),

    /**
     * 同一 messageId 已有 SSE 连接。客户端应先断开或改用 resume。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    STREAM_ALREADY_ACTIVE("1306", HttpStatus.CONFLICT, "该消息已有活跃流", false),

    /**
     * content 超过 message.max_length（默认 8000 字符）。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    MESSAGE_TOO_LONG("1307", HttpStatus.BAD_REQUEST, "消息内容超长", false),

    /**
     * 命中敏感词/内容安全规则。响应不返回命中的具体词（避免对抗性试探）。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    CONTENT_BLOCKED("1308", HttpStatus.BAD_REQUEST, "内容不合规", false),

    /**
     * 归档会话禁止发消息；需先取消归档。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    CONVERSATION_ARCHIVED("1309", HttpStatus.CONFLICT, "会话已归档", false),

    /**
     * 单用户 SSE 并发超限（默认 3）或实例信号量耗尽（默认 150）。Retry-After 给出建议间隔。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    STREAM_CONCURRENCY_LIMIT("1310", HttpStatus.TOO_MANY_REQUESTS, "并发流式连接过多", true),

    /**
     * seq 分配并发冲突（应极少发生，内部重试一次后仍失败才外抛）。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    SEQ_CONFLICT("1311", HttpStatus.CONFLICT, "消息序号冲突", true),

    /**
     * STREAMING 中禁止删除。
     * <p>分段：会话与消息；接口级，需在接口 errors 中登记。
     */
    MESSAGE_NOT_DELETABLE("1312", HttpStatus.CONFLICT, "当前消息状态不可删除", false),

    /**
     * 含越权访问。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_NOT_FOUND("1401", HttpStatus.NOT_FOUND, "记忆不存在", false),

    /**
     * 含越权访问。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_CONFLICT_NOT_FOUND("1402", HttpStatus.NOT_FOUND, "冲突记录不存在", false),

    /**
     * resolution 已不是 PENDING。客户端应刷新列表。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_ALREADY_RESOLVED("1403", HttpStatus.CONFLICT, "冲突已裁决", false),

    /**
     * is_locked=true 时自动更新一律转为待确认建议（C14），不允许直接改写值。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_LOCKED("1404", HttpStatus.CONFLICT, "记忆已锁定", false),

    /**
     * memory_confirmation 超过 expires_at 自动置 EXPIRED。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_CONFIRMATION_EXPIRED("1405", HttpStatus.GONE, "确认请求已过期", false),

    /**
     * 手动新增时 (agent_id, memory_type, memory_key) 已存在有效记忆；应改用 PATCH。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_SLOT_DUPLICATE("1406", HttpStatus.CONFLICT, "同槽位记忆已存在", false),

    /**
     * 同一目标已有 PENDING/RUNNING 的删除任务。
     * <p>分段：记忆；接口级，需在接口 errors 中登记。
     */
    MEMORY_DELETION_IN_PROGRESS("1407", HttpStatus.CONFLICT, "删除任务进行中", false),

    /**
     * 含越权访问。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    SPACE_NOT_FOUND("1501", HttpStatus.NOT_FOUND, "知识空间不存在", false),

    /**
     * 含越权访问。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    DOCUMENT_NOT_FOUND("1502", HttpStatus.NOT_FOUND, "文档不存在", false),

    /**
     * 扩展名/MIME 不在白名单（pdf/docx/txt/md）。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    DOCUMENT_TYPE_UNSUPPORTED("1503", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "不支持的文档类型", false),

    /**
     * 单文件上限见 system_config.knowledge.max_file_bytes（默认 20 MiB）。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    DOCUMENT_TOO_LARGE("1504", HttpStatus.PAYLOAD_TOO_LARGE, "文档超过大小上限", false),

    /**
     * 套餐 knowledge_doc_limit 已满。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    SPACE_DOC_LIMIT_EXCEEDED("1505", HttpStatus.FORBIDDEN, "文档数量已达上限", false),

    /**
     * 空间 total_bytes 超过配额。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    SPACE_STORAGE_LIMIT_EXCEEDED("1506", HttpStatus.FORBIDDEN, "知识库存储已满", false),

    /**
     * complete 时对象存储 HEAD 不到对象，或大小与声明不一致。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    DOCUMENT_NOT_UPLOADED("1507", HttpStatus.CONFLICT, "对象尚未上传", false),

    /**
     * 解析任务失败（加密 PDF、损坏文件等）。data.parseError 给脱敏摘要；可删后重传。
     * <p>分段：知识库；框架级，由全局异常处理器统一产出。
     */
    DOCUMENT_PARSE_FAILED("1508", HttpStatus.UNPROCESSABLE_ENTITY, "文档解析失败", false),

    /**
     * embedding 上游错误或超时。文档保持 INDEXING，可触发 reindex。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    EMBEDDING_FAILED("1509", HttpStatus.BAD_GATEWAY, "向量化失败", true),

    /**
     * 如对 READY 文档重复 complete。data.currentStatus 给出实际状态。
     * <p>分段：知识库；接口级，需在接口 errors 中登记。
     */
    DOCUMENT_STATE_INVALID("1510", HttpStatus.CONFLICT, "文档当前状态不支持该操作", false),

    /**
     * 上游返回 401/403。user_api_key.status 置 INVALID，引用它的 agent_model_config 标记不可用。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    APIKEY_INVALID("1601", HttpStatus.BAD_REQUEST, "API Key 无效", false),

    /**
     * 上游返回 402/429（欠费）。**不改 status**；提示用户充值或换 key。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    APIKEY_QUOTA("1602", HttpStatus.PAYMENT_REQUIRED, "API Key 余额不足或超限", false),

    /**
     * 上游网络错误/超时。**不改 key status**（区别于 1601）；客户端可重试。BYOK 测试场景此前记为 APIKEY_UNREACHABLE，语义相同，统一用本码。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_UPSTREAM_TIMEOUT("1603", HttpStatus.GATEWAY_TIMEOUT, "模型服务响应超时", true),

    /**
     * 模型已下线/被禁用，或当前租户无权使用。响应 data 附缺失能力明细。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_NOT_AVAILABLE("1604", HttpStatus.CONFLICT, "模型不可用", false),

    /**
     * 会话含图片但所选模型 supports_image=false。客户端提示切换模型（附可用视觉模型列表）。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_LACKS_VISION("1605", HttpStatus.CONFLICT, "当前模型不支持图片", false),

    /**
     * 上游 4xx/5xx（非鉴权、非限流）。已按指数退避重试 max_retries 次仍失败。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_UPSTREAM_ERROR("1606", HttpStatus.BAD_GATEWAY, "模型服务返回错误", true),

    /**
     * 上游 429。网关已退避重试；最终失败外抛本码。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_RATE_LIMITED("1607", HttpStatus.TOO_MANY_REQUESTS, "模型服务限流", true),

    /**
     * 同 provider 下 key 指纹重复。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    APIKEY_DUPLICATE("1608", HttpStatus.CONFLICT, "该 Key 已添加", false),

    /**
     * 含越权访问。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    APIKEY_NOT_FOUND("1609", HttpStatus.NOT_FOUND, "API Key 不存在", false),

    /**
     * provider code 不存在或已禁用。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    PROVIDER_NOT_FOUND("1610", HttpStatus.NOT_FOUND, "模型供应商不存在", false),

    /**
     * Resilience4j 熔断打开。Retry-After 给出冷却剩余秒数。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    MODEL_CIRCUIT_OPEN("1611", HttpStatus.SERVICE_UNAVAILABLE, "模型服务熔断中", true),

    /**
     * entitlement.byok_enabled=false。响应 data 附升级引导。
     * <p>分段：模型与 API Key；接口级，需在接口 errors 中登记。
     */
    BYOK_NOT_ENABLED("1612", HttpStatus.FORBIDDEN, "当前套餐不支持自带 Key", false),

    /**
     * 未初始化或类型不支持。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    QUOTA_ACCOUNT_NOT_FOUND("1701", HttpStatus.NOT_FOUND, "额度账户不存在", false),

    /**
     * available_amount < 预估消耗。**只阻断平台模型**；Agent/记忆/会话/知识库仍可用（C12）。响应 data 含 canUseBYOK/resetAt/plans。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    QUOTA_EXHAUSTED("1702", HttpStatus.PAYMENT_REQUIRED, "额度已用尽", false),

    /**
     * 乐观锁版本冲突（并发扣减）。整事务回滚，消息不落库；客户端可重试。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    QUOTA_RESERVE_FAILED("1703", HttpStatus.CONFLICT, "额度预扣失败", true),

    /**
     * plan code 不存在或已下架。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    PLAN_NOT_FOUND("1704", HttpStatus.NOT_FOUND, "套餐不存在", false),

    /**
     * 用户无有效订阅记录。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    SUBSCRIPTION_NOT_FOUND("1705", HttpStatus.NOT_FOUND, "订阅不存在", false),

    /**
     * 如已 CANCELLED 再取消。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    SUBSCRIPTION_STATE_INVALID("1706", HttpStatus.CONFLICT, "订阅状态不支持该操作", false),

    /**
     * entitlement 校验失败（tts_enabled/export_enabled 等）。data.entitlementKey 指出具体项。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    ENTITLEMENT_DENIED("1707", HttpStatus.FORBIDDEN, "当前套餐未包含该能力", false),

    /**
     * amount 为 0 或超出单次调整上限。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    QUOTA_AMOUNT_INVALID("1708", HttpStatus.BAD_REQUEST, "额度数量不合法", false),

    /**
     * 所选渠道未配置商户参数（diewei.payment.* 缺失）或上游下单失败。**明确失败，不伪造已支付**；响应 data 含已配置的可用渠道列表；可重试或改选其它渠道。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    PAYMENT_CHANNEL_UNAVAILABLE("1709", HttpStatus.SERVICE_UNAVAILABLE, "支付通道不可用", true),

    /**
     * orderNo 不存在或不属于当前用户（含越权）。
     * <p>分段：额度与订阅；接口级，需在接口 errors 中登记。
     */
    PAYMENT_ORDER_NOT_FOUND("1710", HttpStatus.NOT_FOUND, "支付订单不存在", false),

    /**
     * 含越权访问。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_NOT_FOUND("1801", HttpStatus.NOT_FOUND, "媒体资源不存在", false),

    /**
     * 媒体类型/格式不在白名单（IMAGE: jpg/png/webp；AUDIO: m4a/wav/mp3）。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_TYPE_UNSUPPORTED("1802", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "不支持的媒体类型", false),

    /**
     * 图片 >10 MiB、音频 >25 MiB 或时长 >120s。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_TOO_LARGE("1803", HttpStatus.PAYLOAD_TOO_LARGE, "媒体文件过大", false),

    /**
     * complete 时对象不存在或大小不符。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_NOT_UPLOADED("1804", HttpStatus.CONFLICT, "媒体尚未上传完成", false),

    /**
     * 超过 expires_at 且已被清理任务删除；需重新上传。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_EXPIRED("1805", HttpStatus.GONE, "媒体已过期", false),

    /**
     * TBD-02 未落地。**明确失败，不伪造文本**；任务置 FAILED，error=SERVICE_NOT_CONFIGURED。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    ASR_NOT_CONFIGURED("1806", HttpStatus.SERVICE_UNAVAILABLE, "语音转写服务未配置", false),

    /**
     * 同上，任务置 FAILED；文本仍可见（AC-MM-04）。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    TTS_NOT_CONFIGURED("1807", HttpStatus.SERVICE_UNAVAILABLE, "语音合成服务未配置", false),

    /**
     * jobId 不存在或不属于当前用户。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    TRANSCRIBE_JOB_NOT_FOUND("1808", HttpStatus.NOT_FOUND, "转写任务不存在", false),

    /**
     * ref_count > 0 时禁止硬删，应先解除引用。
     * <p>分段：媒体与语音；接口级，需在接口 errors 中登记。
     */
    MEDIA_REFERENCED("1809", HttpStatus.CONFLICT, "媒体仍被引用", false),

    /**
     * async_job 不存在。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    JOB_NOT_FOUND("1901", HttpStatus.NOT_FOUND, "任务不存在", false),

    /**
     * 仅 FAILED/DEAD 可重试；PENDING/RUNNING 拒绝。data.currentStatus 给出实际状态。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    JOB_STATE_INVALID("1902", HttpStatus.CONFLICT, "任务状态不支持该操作", false),

    /**
     * attempts >= max_attempts，需人工介入。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    JOB_RETRY_EXHAUSTED("1903", HttpStatus.CONFLICT, "任务重试次数已用尽", false),

    /**
     * 当前用户无进行中的注销申请。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    DELETION_REQUEST_NOT_FOUND("1904", HttpStatus.NOT_FOUND, "注销申请不存在", false),

    /**
     * status 已进入 RUNNING/SUCCEEDED。数据已不可恢复。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    DELETION_ALREADY_EXECUTED("1905", HttpStatus.CONFLICT, "注销已执行，无法撤销", false),

    /**
     * 已有 COOLING 申请，需先撤销。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    DELETION_COOLING_OFF("1906", HttpStatus.CONFLICT, "冷静期内不可重复申请", false),

    /**
     * 敏感操作（注销、改密）的二次校验失败。
     * <p>分段：异步任务与数据删除；接口级，需在接口 errors 中登记。
     */
    PASSWORD_MISMATCH("1907", HttpStatus.BAD_REQUEST, "密码不正确", false),

    /**
     * 缺少 ADMIN audience 的 token。**端用户 token 访问 /admin/** 也返回本码**（域隔离，不提示 token 有效但域错）。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_AUTH_REQUIRED("2001", HttpStatus.UNAUTHORIZED, "请先登录管理后台", false),

    /**
     * RBAC 权限码不匹配。data.requiredPermission 指出所需权限码，便于前端引导。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_PERMISSION_DENIED("2002", HttpStatus.FORBIDDEN, "缺少操作权限", false),

    /**
     * 连续失败锁定，或账号被停用。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_ACCOUNT_LOCKED("2003", HttpStatus.LOCKED, "管理员账号已锁定", false),

    /**
     * 已启用 TOTP 但本次请求未携带；客户端切到验证码输入。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_TOTP_REQUIRED("2004", HttpStatus.UNAUTHORIZED, "需要动态验证码", false),

    /**
     * TOTP 校验失败（含时间窗偏移过大）。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_TOTP_INVALID("2005", HttpStatus.UNAUTHORIZED, "动态验证码不正确", false),

    /**
     * 禁止自我停用/自我降权，避免把自己锁在门外。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_CANNOT_MODIFY_SELF("2006", HttpStatus.CONFLICT, "不能对当前登录账号执行该操作", false),

    /**
     * 删除/降权最后一个 SUPER_ADMIN 被拒。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_LAST_SUPER_ADMIN("2007", HttpStatus.CONFLICT, "至少保留一个超级管理员", false),

    /**
     * editable=false（如内部开关）。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    CONFIG_NOT_EDITABLE("2008", HttpStatus.CONFLICT, "该配置项不允许通过接口修改", false),

    /**
     * 类型与 value_type 不符，或超出允许范围。data.expectedType 给出期望类型。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    CONFIG_VALUE_INVALID("2009", HttpStatus.BAD_REQUEST, "配置值不合法", false),

    /**
     * 后台按 id/邮箱查询无结果。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    USER_NOT_FOUND("2010", HttpStatus.NOT_FOUND, "用户不存在", false),

    /**
     * 如对 PENDING_DELETION 用户执行封禁。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    USER_STATE_INVALID("2011", HttpStatus.CONFLICT, "用户状态不支持该操作", false),

    /**
     * 后台敏感操作（调整额度、封禁、改配置、删数据）reason 必填且 ≥5 字符。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    REASON_REQUIRED("2012", HttpStatus.BAD_REQUEST, "必须填写操作原因", false),

    /**
     * 红线（C7/D-011）：任何后台接口都不得返回聊天/记忆/文档正文。此码表示请求触达了被禁止的字段。
     * <p>分段：管理后台；框架级，由全局异常处理器统一产出。
     */
    CONTENT_ACCESS_FORBIDDEN("2013", HttpStatus.FORBIDDEN, "后台不得读取用户内容", false),

    /**
     * 新建管理员时 sendInvite=true 但邮件通道未接入（diewei.mail.* 未配置），无法下发初始密码。改用 sendInvite=false 建号后再调用『重置初始口令』接口下发。
     * <p>分段：管理后台；接口级，需在接口 errors 中登记。
     */
    ADMIN_ONBOARDING_UNAVAILABLE("2014", HttpStatus.SERVICE_UNAVAILABLE, "管理员开通通道不可用", false);

    private final String code;
    private final HttpStatus httpStatus;
    private final String message;
    private final boolean retryable;

    ErrorCode(String code, HttpStatus httpStatus, String message, boolean retryable) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.message = message;
        this.retryable = retryable;
    }

    /** 业务码字符串，如 {@code "1603"}。响应体 {@code code} 字段即取自此处。 */
    public String code() {
        return code;
    }

    /** 对应的 HTTP 状态码。 */
    public HttpStatus httpStatus() {
        return httpStatus;
    }

    /** 面向用户的默认中文提示，不含内部细节。 */
    public String message() {
        return message;
    }

    /** 客户端是否可原样重试（不含修改请求体）。 */
    public boolean retryable() {
        return retryable;
    }

    /** HTTP 状态码数值，便于写入日志与指标。 */
    public int httpStatusValue() {
        return httpStatus.value();
    }

    /**
     * 按业务码查枚举。
     *
     * @param code 业务码字符串
     * @return 对应枚举，未登记返回 {@link #INTERNAL_ERROR}（绝不返回 null，避免 NPE 掩盖真实问题）
     */
    public static ErrorCode fromCode(String code) {
        if (code != null) {
            for (ErrorCode e : values()) {
                if (e.code.equals(code)) {
                    return e;
                }
            }
        }
        return INTERNAL_ERROR;
    }

    /** 按枚举常量名查，供配置与测试使用；找不到返回 {@link #INTERNAL_ERROR}。 */
    public static ErrorCode fromName(String name) {
        if (name != null) {
            for (ErrorCode e : values()) {
                if (e.name().equals(name)) {
                    return e;
                }
            }
        }
        return INTERNAL_ERROR;
    }

    @Override
    public String toString() {
        return code + " " + name();
    }
}
