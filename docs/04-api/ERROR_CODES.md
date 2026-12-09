# DIEWEI 错误码表

> 本文件由 `tools/api/gen_openapi.py` 从 `tools/api/api_errors.py` 生成，**请勿手工编辑**。
> 修改错误码请改源文件后重新生成：`python3 tools/api/gen_openapi.py`。

## 0. 约定

1. **业务码与 HTTP 状态码同时设置**。客户端应优先读 `code`，`HTTP status` 只用于代理/网关层的快速判断。
2. 响应体固定为 `ApiResponse`：`{code, message, data, requestId, timestamp}`。
3. `message` 是**面向用户的中文文案**，客户端可直接展示；不得包含堆栈、SQL、内部路径。
4. `requestId` 贯穿日志、`model_usage.request_id`、`audit_log.request_id`，报障时提供它即可定位。
5. 新增错误码必须同时更新本文件与 `ErrorCode` 枚举（`docs/02-architecture/MODULE_DESIGN.md` §2.3），并在对应接口的 `errors` 中登记——`gen_openapi.py --check` 会做双向校验。
6. **越权一律 `1004`**（不是 1003）。`1003` 只用于「已认证但缺少该操作所需的能力/权限码」。

## 1. 区段划分

| 区段 | 含义 | 数量 |
| --- | --- | --- |
| `1xxx` | 通用 | 13 |
| `11xx` | 认证与账号 | 13 |
| `12xx` | Agent | 7 |
| `13xx` | 会话与消息 | 12 |
| `14xx` | 记忆 | 7 |
| `15xx` | 知识库 | 10 |
| `16xx` | 模型与 API Key | 12 |
| `17xx` | 额度与订阅 | 10 |
| `18xx` | 媒体与语音 | 9 |
| `19xx` | 异步任务与数据删除 | 7 |
| `20xx` | 管理后台 | 14 |

合计 **114** 个错误码（不含成功码 `0`）。

## 2. 全量错误码

### 1xxx 通用

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1001` | `INVALID_PARAM` | 400 | 参数不合法 | 否 | 字段校验失败。响应 data.fieldErrors 给出 字段名 → 原因；客户端应就地提示，不重试。 |
| `1002` | `UNAUTHENTICATED` | 401 | 未登录或登录已失效 | 否 | 缺少/过期/签名不符的 access token，或 refresh token 无效。客户端应跳登录页；登录接口的密码错误也用它（不区分邮箱是否存在）。 |
| `1003` | `FORBIDDEN` | 403 | 无权访问 | 否 | 已登录但缺少所需权限码或作用域（如端用户 token 访问 /admin/**）。越权访问他人资源统一返回 1004，不用本码。 |
| `1004` | `NOT_FOUND` | 404 | 资源不存在 | 否 | 资源不存在，或存在但不属于当前租户/用户。**故意不区分**，避免泄露资源存在性（SQ-04）。 |
| `1005` | `RATE_LIMITED` | 429 | 请求过于频繁，请稍后再试 | 是 | 令牌桶耗尽。响应头 Retry-After 给出秒数；登录连续失败锁定也用本码。 |
| `1006` | `CONFLICT` | 409 | 资源状态冲突 | 否 | 唯一约束冲突或状态不允许当前操作（如邮箱已注册、重复提交）。 |
| `1007` | `INTERNAL_ERROR` | 500 | 服务器内部错误 | 是 | 未预期异常。响应含 requestId，日志可据此检索；**不返回堆栈**。 |
| `1008` | `SERVICE_UNAVAILABLE` | 503 | 服务暂时不可用 | 是 | 依赖不可用（数据库/Redis/对象存储）或熔断打开。 |
| `1009` | `PAYLOAD_TOO_LARGE` | 413 | 请求体过大 | 否 | 超过接口声明的大小上限（文件走预签名，不进本接口）。 |
| `1010` | `UNSUPPORTED_MEDIA_TYPE` | 415 | 不支持的内容类型 | 否 | Content-Type 不在接口允许列表，或文件扩展名/MIME 不在白名单。 |
| `1011` | `IDEMPOTENCY_IN_PROGRESS` | 409 | 相同请求正在处理中 | 是 | 同一 Idempotency-Key 的首次请求尚未完成。客户端应等待后重试或轮询结果。 |
| `1012` | `IDEMPOTENCY_MISMATCH` | 409 | 幂等键已用于不同请求 | 否 | 同一 Idempotency-Key 携带了不同请求体。客户端应换新 key；这是客户端缺陷。 |
| `1013` | `IDEMPOTENCY_KEY_REQUIRED` | 400 | 缺少 Idempotency-Key | 否 | 写接口要求该头（见各接口「幂等要求」），缺失即拒。 |

### 11xx 认证与账号

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1101` | `EMAIL_ALREADY_REGISTERED` | 409 | 邮箱已注册 | 否 | 注册时邮箱（规范化后）已存在。**与 1006 并存**：注册接口优先返回本码以便客户端定位到邮箱字段。 |
| `1102` | `PASSWORD_TOO_WEAK` | 400 | 密码强度不足 | 否 | 少于 10 位、或不同时含字母与数字。响应 data.hint 给出具体未满足项。 |
| `1103` | `ACCOUNT_LOCKED` | 423 | 账号已锁定 | 否 | 连续 5 次密码错误，锁定 15 分钟。响应 data.lockedUntil 给出解锁时间（UTC）。 |
| `1104` | `ACCOUNT_DISABLED` | 403 | 账号已被禁用 | 否 | status=DISABLED（后台封禁）。需联系客服，客户端不提供自助解封。 |
| `1105` | `EMAIL_NOT_VERIFIED` | 403 | 邮箱未验证 | 否 | 登录前置校验未通过。客户端引导至验证页并允许重发验证码。 |
| `1106` | `REFRESH_TOKEN_INVALID` | 401 | 登录状态已失效 | 否 | refresh token 不存在、已过期或哈希不匹配。客户端清本地凭证并跳登录。 |
| `1107` | `REFRESH_TOKEN_REUSED` | 401 | 检测到凭证重放，请重新登录 | 否 | 已 ROTATED 的 refresh token 被再次使用 → 吊销该 device 全部会话（安全响应）。客户端必须清凭证。 |
| `1108` | `VERIFY_CODE_INVALID` | 400 | 验证码不正确 | 否 | 验证码与目标不匹配。 |
| `1109` | `VERIFY_CODE_EXPIRED` | 400 | 验证码已过期 | 否 | 验证码超过有效期（默认 10 分钟）或已使用。 |
| `1110` | `RESET_TOKEN_INVALID` | 400 | 重置链接已失效 | 否 | 找回密码 token 无效、过期或已使用。 |
| `1111` | `SESSION_NOT_FOUND` | 404 | 会话不存在 | 否 | 登出指定会话/设备时目标不存在或已吊销。 |
| `1112` | `DEVICE_NOT_FOUND` | 404 | 设备不存在 | 否 | 设备注册/解绑时目标不存在或不属于当前用户。 |
| `1113` | `ACCOUNT_PENDING_DELETION` | 403 | 账号注销处理中 | 否 | status=PENDING_DELETION 期间禁止登录与写操作；仅允许查询注销状态与撤销注销。 |

### 12xx Agent

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1201` | `AGENT_QUOTA_EXCEEDED` | 403 | Agent 数量已达上限 | 否 | 套餐 agent_limit（V1=1）已用满。响应 data 附 current/limit 与升级引导；客户端可提示归档或升级。 |
| `1202` | `AGENT_NOT_FOUND` | 404 | Agent 不存在 | 否 | 含越权访问。 |
| `1203` | `AGENT_ARCHIVED` | 409 | Agent 已归档 | 否 | 归档状态下禁止对话、改人格、换模型；需先 restore。 |
| `1204` | `PERSONA_VERSION_CONFLICT` | 409 | 人格版本冲突 | 否 | 并发编辑：请求携带的 versionNo 与当前不一致。客户端应刷新后重试。 |
| `1205` | `AGENT_NAME_INVALID` | 400 | Agent 名称不合法 | 否 | 空、超长（>32）或含控制字符。 |
| `1206` | `PERSONA_EMPTY` | 400 | 人格内容不能为空 | 否 | 保存人格时 identity_text 与 greeting_text 均为空。 |
| `1207` | `GROWTH_NOT_AVAILABLE` | 404 | 成长档案尚未生成 | 否 | Agent 首次对话后才生成成长档案；客户端展示空态。 |

### 13xx 会话与消息

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1301` | `CONVERSATION_NOT_FOUND` | 404 | 会话不存在 | 否 | 含越权访问。 |
| `1302` | `MESSAGE_NOT_FOUND` | 404 | 消息不存在 | 否 | 含越权访问。 |
| `1303` | `MESSAGE_NOT_CANCELLABLE` | 409 | 当前消息状态不可取消 | 否 | 仅 PENDING/STREAMING 可取消；终态（COMPLETED/FAILED/CANCELLED）返回本码。 |
| `1304` | `STREAM_TICKET_INVALID` | 403 | 流式票据无效 | 否 | ticket 不存在、已使用或不属于当前租户+用户。客户端需重新发送消息获取新 ticket。 |
| `1305` | `STREAM_TICKET_EXPIRED` | 410 | 流式票据已过期 | 否 | ticket TTL（300s）到期。 |
| `1306` | `STREAM_ALREADY_ACTIVE` | 409 | 该消息已有活跃流 | 否 | 同一 messageId 已有 SSE 连接。客户端应先断开或改用 resume。 |
| `1307` | `MESSAGE_TOO_LONG` | 400 | 消息内容超长 | 否 | content 超过 message.max_length（默认 8000 字符）。 |
| `1308` | `CONTENT_BLOCKED` | 400 | 内容不合规 | 否 | 命中敏感词/内容安全规则。响应不返回命中的具体词（避免对抗性试探）。 |
| `1309` | `CONVERSATION_ARCHIVED` | 409 | 会话已归档 | 否 | 归档会话禁止发消息；需先取消归档。 |
| `1310` | `STREAM_CONCURRENCY_LIMIT` | 429 | 并发流式连接过多 | 是 | 单用户 SSE 并发超限（默认 3）或实例信号量耗尽（默认 150）。Retry-After 给出建议间隔。 |
| `1311` | `SEQ_CONFLICT` | 409 | 消息序号冲突 | 是 | seq 分配并发冲突（应极少发生，内部重试一次后仍失败才外抛）。 |
| `1312` | `MESSAGE_NOT_DELETABLE` | 409 | 当前消息状态不可删除 | 否 | STREAMING 中禁止删除。 |

### 14xx 记忆

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1401` | `MEMORY_NOT_FOUND` | 404 | 记忆不存在 | 否 | 含越权访问。 |
| `1402` | `MEMORY_CONFLICT_NOT_FOUND` | 404 | 冲突记录不存在 | 否 | 含越权访问。 |
| `1403` | `MEMORY_ALREADY_RESOLVED` | 409 | 冲突已裁决 | 否 | resolution 已不是 PENDING。客户端应刷新列表。 |
| `1404` | `MEMORY_LOCKED` | 409 | 记忆已锁定 | 否 | is_locked=true 时自动更新一律转为待确认建议（C14），不允许直接改写值。 |
| `1405` | `MEMORY_CONFIRMATION_EXPIRED` | 410 | 确认请求已过期 | 否 | memory_confirmation 超过 expires_at 自动置 EXPIRED。 |
| `1406` | `MEMORY_SLOT_DUPLICATE` | 409 | 同槽位记忆已存在 | 否 | 手动新增时 (agent_id, memory_type, memory_key) 已存在有效记忆；应改用 PATCH。 |
| `1407` | `MEMORY_DELETION_IN_PROGRESS` | 409 | 删除任务进行中 | 否 | 同一目标已有 PENDING/RUNNING 的删除任务。 |

### 15xx 知识库

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1501` | `SPACE_NOT_FOUND` | 404 | 知识空间不存在 | 否 | 含越权访问。 |
| `1502` | `DOCUMENT_NOT_FOUND` | 404 | 文档不存在 | 否 | 含越权访问。 |
| `1503` | `DOCUMENT_TYPE_UNSUPPORTED` | 415 | 不支持的文档类型 | 否 | 扩展名/MIME 不在白名单（pdf/docx/txt/md）。 |
| `1504` | `DOCUMENT_TOO_LARGE` | 413 | 文档超过大小上限 | 否 | 单文件上限见 system_config.knowledge.max_file_bytes（默认 20 MiB）。 |
| `1505` | `SPACE_DOC_LIMIT_EXCEEDED` | 403 | 文档数量已达上限 | 否 | 套餐 knowledge_doc_limit 已满。 |
| `1506` | `SPACE_STORAGE_LIMIT_EXCEEDED` | 403 | 知识库存储已满 | 否 | 空间 total_bytes 超过配额。 |
| `1507` | `DOCUMENT_NOT_UPLOADED` | 409 | 对象尚未上传 | 否 | complete 时对象存储 HEAD 不到对象，或大小与声明不一致。 |
| `1508` | `DOCUMENT_PARSE_FAILED` | 422 | 文档解析失败 | 否 | 解析任务失败（加密 PDF、损坏文件等）。data.parseError 给脱敏摘要；可删后重传。 |
| `1509` | `EMBEDDING_FAILED` | 502 | 向量化失败 | 是 | embedding 上游错误或超时。文档保持 INDEXING，可触发 reindex。 |
| `1510` | `DOCUMENT_STATE_INVALID` | 409 | 文档当前状态不支持该操作 | 否 | 如对 READY 文档重复 complete。data.currentStatus 给出实际状态。 |

### 16xx 模型与 API Key

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1601` | `APIKEY_INVALID` | 400 | API Key 无效 | 否 | 上游返回 401/403。user_api_key.status 置 INVALID，引用它的 agent_model_config 标记不可用。 |
| `1602` | `APIKEY_QUOTA` | 402 | API Key 余额不足或超限 | 否 | 上游返回 402/429（欠费）。**不改 status**；提示用户充值或换 key。 |
| `1603` | `MODEL_UPSTREAM_TIMEOUT` | 504 | 模型服务响应超时 | 是 | 上游网络错误/超时。**不改 key status**（区别于 1601）；客户端可重试。BYOK 测试场景此前记为 APIKEY_UNREACHABLE，语义相同，统一用本码。 |
| `1604` | `MODEL_NOT_AVAILABLE` | 409 | 模型不可用 | 否 | 模型已下线/被禁用，或当前租户无权使用。响应 data 附缺失能力明细。 |
| `1605` | `MODEL_LACKS_VISION` | 409 | 当前模型不支持图片 | 否 | 会话含图片但所选模型 supports_image=false。客户端提示切换模型（附可用视觉模型列表）。 |
| `1606` | `MODEL_UPSTREAM_ERROR` | 502 | 模型服务返回错误 | 是 | 上游 4xx/5xx（非鉴权、非限流）。已按指数退避重试 max_retries 次仍失败。 |
| `1607` | `MODEL_RATE_LIMITED` | 429 | 模型服务限流 | 是 | 上游 429。网关已退避重试；最终失败外抛本码。 |
| `1608` | `APIKEY_DUPLICATE` | 409 | 该 Key 已添加 | 否 | 同 provider 下 key 指纹重复。 |
| `1609` | `APIKEY_NOT_FOUND` | 404 | API Key 不存在 | 否 | 含越权访问。 |
| `1610` | `PROVIDER_NOT_FOUND` | 404 | 模型供应商不存在 | 否 | provider code 不存在或已禁用。 |
| `1611` | `MODEL_CIRCUIT_OPEN` | 503 | 模型服务熔断中 | 是 | Resilience4j 熔断打开。Retry-After 给出冷却剩余秒数。 |
| `1612` | `BYOK_NOT_ENABLED` | 403 | 当前套餐不支持自带 Key | 否 | entitlement.byok_enabled=false。响应 data 附升级引导。 |

### 17xx 额度与订阅

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1701` | `QUOTA_ACCOUNT_NOT_FOUND` | 404 | 额度账户不存在 | 否 | 未初始化或类型不支持。 |
| `1702` | `QUOTA_EXHAUSTED` | 402 | 额度已用尽 | 否 | available_amount < 预估消耗。**只阻断平台模型**；Agent/记忆/会话/知识库仍可用（C12）。响应 data 含 canUseBYOK/resetAt/plans。 |
| `1703` | `QUOTA_RESERVE_FAILED` | 409 | 额度预扣失败 | 是 | 乐观锁版本冲突（并发扣减）。整事务回滚，消息不落库；客户端可重试。 |
| `1704` | `PLAN_NOT_FOUND` | 404 | 套餐不存在 | 否 | plan code 不存在或已下架。 |
| `1705` | `SUBSCRIPTION_NOT_FOUND` | 404 | 订阅不存在 | 否 | 用户无有效订阅记录。 |
| `1706` | `SUBSCRIPTION_STATE_INVALID` | 409 | 订阅状态不支持该操作 | 否 | 如已 CANCELLED 再取消。 |
| `1707` | `ENTITLEMENT_DENIED` | 403 | 当前套餐未包含该能力 | 否 | entitlement 校验失败（tts_enabled/export_enabled 等）。data.entitlementKey 指出具体项。 |
| `1708` | `QUOTA_AMOUNT_INVALID` | 400 | 额度数量不合法 | 否 | amount 为 0 或超出单次调整上限。 |
| `1709` | `PAYMENT_CHANNEL_UNAVAILABLE` | 503 | 支付通道不可用 | 是 | 所选渠道未配置商户参数（diewei.payment.* 缺失）或上游下单失败。**明确失败，不伪造已支付**；响应 data 含已配置的可用渠道列表；可重试或改选其它渠道。 |
| `1710` | `PAYMENT_ORDER_NOT_FOUND` | 404 | 支付订单不存在 | 否 | orderNo 不存在或不属于当前用户（含越权）。 |

### 18xx 媒体与语音

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1801` | `MEDIA_NOT_FOUND` | 404 | 媒体资源不存在 | 否 | 含越权访问。 |
| `1802` | `MEDIA_TYPE_UNSUPPORTED` | 415 | 不支持的媒体类型 | 否 | 媒体类型/格式不在白名单（IMAGE: jpg/png/webp；AUDIO: m4a/wav/mp3）。 |
| `1803` | `MEDIA_TOO_LARGE` | 413 | 媒体文件过大 | 否 | 图片 >10 MiB、音频 >25 MiB 或时长 >120s。 |
| `1804` | `MEDIA_NOT_UPLOADED` | 409 | 媒体尚未上传完成 | 否 | complete 时对象不存在或大小不符。 |
| `1805` | `MEDIA_EXPIRED` | 410 | 媒体已过期 | 否 | 超过 expires_at 且已被清理任务删除；需重新上传。 |
| `1806` | `ASR_NOT_CONFIGURED` | 503 | 语音转写服务未配置 | 否 | TBD-02 未落地。**明确失败，不伪造文本**；任务置 FAILED，error=SERVICE_NOT_CONFIGURED。 |
| `1807` | `TTS_NOT_CONFIGURED` | 503 | 语音合成服务未配置 | 否 | 同上，任务置 FAILED；文本仍可见（AC-MM-04）。 |
| `1808` | `TRANSCRIBE_JOB_NOT_FOUND` | 404 | 转写任务不存在 | 否 | jobId 不存在或不属于当前用户。 |
| `1809` | `MEDIA_REFERENCED` | 409 | 媒体仍被引用 | 否 | ref_count > 0 时禁止硬删，应先解除引用。 |

### 19xx 异步任务与数据删除

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `1901` | `JOB_NOT_FOUND` | 404 | 任务不存在 | 否 | async_job 不存在。 |
| `1902` | `JOB_STATE_INVALID` | 409 | 任务状态不支持该操作 | 否 | 仅 FAILED/DEAD 可重试；PENDING/RUNNING 拒绝。data.currentStatus 给出实际状态。 |
| `1903` | `JOB_RETRY_EXHAUSTED` | 409 | 任务重试次数已用尽 | 否 | attempts >= max_attempts，需人工介入。 |
| `1904` | `DELETION_REQUEST_NOT_FOUND` | 404 | 注销申请不存在 | 否 | 当前用户无进行中的注销申请。 |
| `1905` | `DELETION_ALREADY_EXECUTED` | 409 | 注销已执行，无法撤销 | 否 | status 已进入 RUNNING/SUCCEEDED。数据已不可恢复。 |
| `1906` | `DELETION_COOLING_OFF` | 409 | 冷静期内不可重复申请 | 否 | 已有 COOLING 申请，需先撤销。 |
| `1907` | `PASSWORD_MISMATCH` | 400 | 密码不正确 | 否 | 敏感操作（注销、改密）的二次校验失败。 |

### 20xx 管理后台

| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |
| --- | --- | --- | --- | --- | --- |
| `2001` | `ADMIN_AUTH_REQUIRED` | 401 | 请先登录管理后台 | 否 | 缺少 ADMIN audience 的 token。**端用户 token 访问 /admin/** 也返回本码**（域隔离，不提示 token 有效但域错）。 |
| `2002` | `ADMIN_PERMISSION_DENIED` | 403 | 缺少操作权限 | 否 | RBAC 权限码不匹配。data.requiredPermission 指出所需权限码，便于前端引导。 |
| `2003` | `ADMIN_ACCOUNT_LOCKED` | 423 | 管理员账号已锁定 | 否 | 连续失败锁定，或账号被停用。 |
| `2004` | `ADMIN_TOTP_REQUIRED` | 401 | 需要动态验证码 | 否 | 已启用 TOTP 但本次请求未携带；客户端切到验证码输入。 |
| `2005` | `ADMIN_TOTP_INVALID` | 401 | 动态验证码不正确 | 否 | TOTP 校验失败（含时间窗偏移过大）。 |
| `2006` | `ADMIN_CANNOT_MODIFY_SELF` | 409 | 不能对当前登录账号执行该操作 | 否 | 禁止自我停用/自我降权，避免把自己锁在门外。 |
| `2007` | `ADMIN_LAST_SUPER_ADMIN` | 409 | 至少保留一个超级管理员 | 否 | 删除/降权最后一个 SUPER_ADMIN 被拒。 |
| `2008` | `CONFIG_NOT_EDITABLE` | 409 | 该配置项不允许通过接口修改 | 否 | editable=false（如内部开关）。 |
| `2009` | `CONFIG_VALUE_INVALID` | 400 | 配置值不合法 | 否 | 类型与 value_type 不符，或超出允许范围。data.expectedType 给出期望类型。 |
| `2010` | `USER_NOT_FOUND` | 404 | 用户不存在 | 否 | 后台按 id/邮箱查询无结果。 |
| `2011` | `USER_STATE_INVALID` | 409 | 用户状态不支持该操作 | 否 | 如对 PENDING_DELETION 用户执行封禁。 |
| `2012` | `REASON_REQUIRED` | 400 | 必须填写操作原因 | 否 | 后台敏感操作（调整额度、封禁、改配置、删数据）reason 必填且 ≥5 字符。 |
| `2013` | `CONTENT_ACCESS_FORBIDDEN` | 403 | 后台不得读取用户内容 | 否 | 红线（C7/D-011）：任何后台接口都不得返回聊天/记忆/文档正文。此码表示请求触达了被禁止的字段。 |
| `2014` | `ADMIN_ONBOARDING_UNAVAILABLE` | 503 | 管理员开通通道不可用 | 否 | 新建管理员时 sendInvite=true 但邮件通道未接入（diewei.mail.* 未配置），无法下发初始密码。改用 sendInvite=false 建号后再调用『重置初始口令』接口下发。 |

## 3. 成功码

| 业务码 | 常量名 | HTTP | 说明 |
| --- | --- | --- | --- |
| `0` | `OK` | 按接口 | 唯一成功码；HTTP 状态按具体接口，可为 200/201/202/204。 |

## 4. 框架级与特殊错误码

以下三类**不在任何接口的 `errors` 中逐条登记**，但客户端必须能处理。

### 4.1 框架级（任何接口都可能返回）

由全局异常处理器、过滤器链与网关统一产出，不属于某个业务接口。

| 业务码 | 常量名 | HTTP | 文案 | 说明 |
| --- | --- | --- | --- | --- |
| `1007` | `INTERNAL_ERROR` | 500 | 服务器内部错误 | 未预期异常。响应含 requestId，日志可据此检索；**不返回堆栈**。 |
| `1008` | `SERVICE_UNAVAILABLE` | 503 | 服务暂时不可用 | 依赖不可用（数据库/Redis/对象存储）或熔断打开。 |
| `1009` | `PAYLOAD_TOO_LARGE` | 413 | 请求体过大 | 超过接口声明的大小上限（文件走预签名，不进本接口）。 |
| `1010` | `UNSUPPORTED_MEDIA_TYPE` | 415 | 不支持的内容类型 | Content-Type 不在接口允许列表，或文件扩展名/MIME 不在白名单。 |
| `1013` | `IDEMPOTENCY_KEY_REQUIRED` | 400 | 缺少 Idempotency-Key | 写接口要求该头（见各接口「幂等要求」），缺失即拒。 |

### 4.2 异步任务结果码（不出现在 HTTP 响应里）

写入 `async_job.result` 或 `error_message`，由任务/文档查询接口作为 `data` 字段返回。

| 业务码 | 常量名 | 文案 | 说明 |
| --- | --- | --- | --- |
| `1508` | `DOCUMENT_PARSE_FAILED` | 文档解析失败 | 解析任务失败（加密 PDF、损坏文件等）。data.parseError 给脱敏摘要；可删后重传。 |

### 4.3 防御性错误码

正常流程不会触发，仅作越权/违规访问的兜底。若客户端收到，说明服务端存在代码违规，应报障。

| 业务码 | 常量名 | HTTP | 文案 | 说明 |
| --- | --- | --- | --- | --- |
| `2013` | `CONTENT_ACCESS_FORBIDDEN` | 403 | 后台不得读取用户内容 | 红线（C7/D-011）：任何后台接口都不得返回聊天/记忆/文档正文。此码表示请求触达了被禁止的字段。 |

## 5. 按接口索引

| # | 接口 | Method | Path | 可能返回的错误码 |
| --- | --- | --- | --- | --- |
| 1 | 注册账号 | POST | `/api/v1/auth/register` | `1101`, `1102`, `1001`, `1005`, `1006` |
| 1 | 验证邮箱 | POST | `/api/v1/auth/verify-email` | `1108`, `1109`, `1001`, `1005`, `1004` |
| 1 | 重发验证邮件 | POST | `/api/v1/auth/resend-verification` | `1005`, `1004`, `1001` |
| 1 | 登录 | POST | `/api/v1/auth/login` | `1002`, `1005`, `1103`, `1104`, `1105`, `1113`, `1001` |
| 1 | 刷新访问令牌 | POST | `/api/v1/auth/refresh` | `1106`, `1107`, `1002`, `1001`, `1005` |
| 1 | 登出 | POST | `/api/v1/auth/logout` | `1002`, `1001` |
| 1 | 找回密码——发送重置邮件 | POST | `/api/v1/auth/forgot-password` | `1005`, `1001` |
| 1 | 找回密码——重置 | POST | `/api/v1/auth/reset-password` | `1110`, `1102`, `1001`, `1005` |
| 1 | 修改密码 | PUT | `/api/v1/auth/password` | `1907`, `1102`, `1002`, `1001`, `1005` |
| 1 | 查询登录会话列表 | GET | `/api/v1/auth/sessions` | `1002` |
| 1 | 吊销指定会话 | DELETE | `/api/v1/auth/sessions/{id}` | `1111`, `1002`, `1004`, `1003` |
| 1 | 吊销全部会话 | DELETE | `/api/v1/auth/sessions` | `1002` |
| 2 | 获取当前用户聚合信息 | GET | `/api/v1/me` | `1002`, `1113` |
| 2 | 更新资料 | PATCH | `/api/v1/me/profile` | `1001`, `1002`, `1801` |
| 2 | 获取设置 | GET | `/api/v1/me/settings` | `1002` |
| 2 | 更新设置 | PATCH | `/api/v1/me/settings` | `1001`, `1002`, `1604` |
| 2 | 我的模型列表 | GET | `/api/v1/me/models` | `1002` |
| 2 | 新建自定义模型 | POST | `/api/v1/me/models` | `1001`, `1002`, `1604`, `1612` |
| 2 | 删除自定义模型 | DELETE | `/api/v1/me/models/{id}` | `1604`, `1001`, `1002` |
| 3 | 注册或更新设备 | POST | `/api/v1/devices` | `1001`, `1002`, `1112` |
| 3 | 设备列表 | GET | `/api/v1/devices` | `1002` |
| 3 | 解绑设备 | DELETE | `/api/v1/devices/{id}` | `1112`, `1004`, `1003`, `1002` |
| 4 | Agent 列表 | GET | `/api/v1/agents` | `1002` |
| 4 | 创建 Agent | POST | `/api/v1/agents` | `1201`, `1205`, `1206`, `1001`, `1002`, `1604` |
| 4 | Agent 详情 | GET | `/api/v1/agents/{id}` | `1202`, `1004`, `1003`, `1002` |
| 4 | 更新 Agent | PATCH | `/api/v1/agents/{id}` | `1202`, `1205`, `1001`, `1003`, `1002` |
| 4 | 删除 Agent | DELETE | `/api/v1/agents/{id}` | `1202`, `1003`, `1002`, `1006` |
| 4 | 归档 Agent | POST | `/api/v1/agents/{id}/archive` | `1202`, `1203`, `1003`, `1002` |
| 4 | 恢复已归档 Agent | POST | `/api/v1/agents/{id}/restore` | `1202`, `1201`, `1003`, `1002` |
| 4 | 获取 Agent 运行参数 | GET | `/api/v1/agents/{id}/settings` | `1202`, `1003`, `1002` |
| 4 | 更新 Agent 运行参数 | PATCH | `/api/v1/agents/{id}/settings` | `1202`, `1203`, `1001`, `1003`, `1002` |
| 5 | 获取当前人格 | GET | `/api/v1/agents/{id}/persona` | `1202`, `1003`, `1002` |
| 5 | 保存人格（生成新版本） | PUT | `/api/v1/agents/{id}/persona` | `1202`, `1204`, `1206`, `1001`, `1003`, `1002` |
| 5 | 人格历史版本 | GET | `/api/v1/agents/{id}/persona/versions` | `1202`, `1003`, `1002` |
| 5 | 回滚到指定版本 | POST | `/api/v1/agents/{id}/persona/versions/{versionNo}/rollback` | `1202`, `1004`, `1003`, `1002` |
| 5 | 引导式生成人格（SSE 流式） | POST | `/api/v1/personas/generate` | `1603`, `1604`, `1606`, `1607`, `1611`, `1702`, `1310` |
| 6 | 获取成长档案 | GET | `/api/v1/agents/{id}/growth` | `1202`, `1207`, `1003`, `1002` |
| 7 | 会话列表 | GET | `/api/v1/conversations` | `1002`, `1202` |
| 7 | 新建会话 | POST | `/api/v1/conversations` | `1202`, `1203`, `1001`, `1003`, `1002` |
| 7 | 会话详情 | GET | `/api/v1/conversations/{id}` | `1301`, `1004`, `1003`, `1002` |
| 7 | 更新会话（重命名） | PATCH | `/api/v1/conversations/{id}` | `1301`, `1309`, `1001`, `1003`, `1002` |
| 7 | 归档会话 | POST | `/api/v1/conversations/{id}/archive` | `1301`, `1003`, `1002` |
| 7 | 取消归档 | POST | `/api/v1/conversations/{id}/unarchive` | `1301`, `1003`, `1002` |
| 7 | 删除会话 | DELETE | `/api/v1/conversations/{id}` | `1301`, `1003`, `1002`, `1901` |
| 8 | 消息列表 | GET | `/api/v1/conversations/{id}/messages` | `1301`, `1003`, `1002` |
| 8 | 发送消息 | POST | `/api/v1/conversations/{id}/messages` | `1301`, `1307`, `1308`, `1309`, `1311`, `1702`, `1703`, `1604`, `1605`, `1801`, `1805`, `1501`, `1001`, `1002`, `1003`, `1011`, `1012`, `1013` |
| 8 | 消息详情 | GET | `/api/v1/messages/{id}` | `1302`, `1004`, `1003`, `1002` |
| 8 | 取消生成 | POST | `/api/v1/messages/{id}/cancel` | `1302`, `1303`, `1003`, `1002` |
| 8 | 重新生成助手回复 | POST | `/api/v1/messages/{id}/regenerate` | `1302`, `1702`, `1604`, `1001`, `1003`, `1002`, `1011` |
| 8 | 删除单条消息 | DELETE | `/api/v1/messages/{id}` | `1302`, `1312`, `1003`, `1002` |
| 9 | 建立 SSE 流 | GET | `/api/v1/conversations/{id}/messages/stream` | `1301`, `1304`, `1305`, `1306`, `1310`, `1002`, `1003` |
| 10 | 记忆列表 | GET | `/api/v1/agents/{id}/memories` | `1202`, `1003`, `1002` |
| 10 | 手动新增记忆 | POST | `/api/v1/agents/{id}/memories` | `1202`, `1406`, `1001`, `1003`, `1002` |
| 10 | 记忆详情 | GET | `/api/v1/memories/{id}` | `1401`, `1004`, `1003`, `1002` |
| 10 | 编辑记忆 | PATCH | `/api/v1/memories/{id}` | `1401`, `1404`, `1001`, `1006`, `1003`, `1002` |
| 10 | 删除单条记忆 | DELETE | `/api/v1/memories/{id}` | `1401`, `1407`, `1003`, `1002` |
| 10 | 语义检索记忆 | POST | `/api/v1/agents/{id}/memories/search` | `1202`, `1509`, `1001`, `1003`, `1002` |
| 10 | 锁定/解锁记忆 | POST | `/api/v1/agents/{id}/memories/lock` | `1401`, `1001`, `1003`, `1002` |
| 11 | 待确认记忆列表 | GET | `/api/v1/agents/{id}/memories/pending` | `1202`, `1003`, `1002` |
| 11 | 确认记忆 | POST | `/api/v1/memories/{id}/confirm` | `1401`, `1405`, `1001`, `1003`, `1002` |
| 11 | 拒绝记忆 | POST | `/api/v1/memories/{id}/reject` | `1401`, `1003`, `1002` |
| 11 | 冲突列表 | GET | `/api/v1/agents/{id}/memories/conflicts` | `1202`, `1003`, `1002` |
| 11 | 裁决冲突 | POST | `/api/v1/memories/conflicts/{id}/resolve` | `1402`, `1403`, `1401`, `1001`, `1003`, `1002` |
| 12 | 发起记忆删除任务 | POST | `/api/v1/memory-deletion-tasks` | `1202`, `1407`, `1001`, `1003`, `1002` |
| 12 | 查询删除任务 | GET | `/api/v1/memory-deletion-tasks/{id}` | `1004`, `1003`, `1002` |
| 12 | 删除任务列表 | GET | `/api/v1/memory-deletion-tasks` | `1002` |
| 13 | 知识空间列表 | GET | `/api/v1/knowledge/spaces` | `1002` |
| 13 | 新建知识空间 | POST | `/api/v1/knowledge/spaces` | `1202`, `1001`, `1003`, `1002` |
| 13 | 空间详情 | GET | `/api/v1/knowledge/spaces/{id}` | `1501`, `1004`, `1003`, `1002` |
| 13 | 删除空间 | DELETE | `/api/v1/knowledge/spaces/{id}` | `1501`, `1003`, `1002`, `1901` |
| 13 | 文档列表 | GET | `/api/v1/knowledge/spaces/{id}/documents` | `1501`, `1003`, `1002` |
| 13 | 申请文档上传预签名 | POST | `/api/v1/knowledge/documents/presign` | `1501`, `1503`, `1504`, `1505`, `1506`, `1001`, `1003`, `1002` |
| 13 | 上传完成确认 | POST | `/api/v1/knowledge/documents/{id}/complete` | `1502`, `1507`, `1510`, `1001`, `1003`, `1002` |
| 13 | 文档详情 | GET | `/api/v1/knowledge/documents/{id}` | `1502`, `1004`, `1003`, `1002` |
| 13 | 删除文档 | DELETE | `/api/v1/knowledge/documents/{id}` | `1502`, `1003`, `1002` |
| 13 | 重建索引 | POST | `/api/v1/knowledge/documents/{id}/reindex` | `1502`, `1510`, `1003`, `1002` |
| 13 | 知识库检索 | POST | `/api/v1/knowledge/search` | `1501`, `1509`, `1001`, `1003`, `1002` |
| 14 | 申请媒体上传预签名 | POST | `/api/v1/media/presign` | `1802`, `1803`, `1001`, `1003`, `1002` |
| 14 | 媒体上传完成确认 | POST | `/api/v1/media/{id}/complete` | `1801`, `1804`, `1001`, `1003`, `1002` |
| 14 | 媒体详情 | GET | `/api/v1/media/{id}` | `1801`, `1805`, `1004`, `1003`, `1002` |
| 14 | 删除媒体 | DELETE | `/api/v1/media/{id}` | `1801`, `1809`, `1003`, `1002` |
| 15 | 图片分析（同步） | POST | `/api/v1/media/{id}/analyze` | `1801`, `1805`, `1604`, `1605`, `1603`, `1606`, `1702`, `1003`, `1002` |
| 15 | 查询图片分析历史 | GET | `/api/v1/media/{id}/analysis` | `1801`, `1003`, `1002` |
| 16 | 提交音频转写任务 | POST | `/api/v1/media/{id}/transcribe` | `1801`, `1805`, `1806`, `1802`, `1001`, `1003`, `1002` |
| 16 | 查询转写状态与结果 | GET | `/api/v1/media/{id}/transcription` | `1801`, `1808`, `1003`, `1002` |
| 17 | 为助手消息生成语音 | POST | `/api/v1/messages/{id}/speech` | `1302`, `1807`, `1707`, `1001`, `1003`, `1002` |
| 17 | 查询语音生成结果 | GET | `/api/v1/messages/{id}/speech` | `1302`, `1807`, `1003`, `1002` |
| 18 | 可用模型列表 | GET | `/api/v1/models` | `1002` |
| 18 | Agent 模型绑定列表 | GET | `/api/v1/agents/{id}/model-configs` | `1202`, `1003`, `1002` |
| 18 | 更新指定用途的模型绑定 | PATCH | `/api/v1/agents/{id}/model-configs/{purpose}` | `1202`, `1604`, `1601`, `1001`, `1003`, `1002` |
| 19 | API Key 列表 | GET | `/api/v1/api-keys` | `1002` |
| 19 | 添加 API Key | POST | `/api/v1/api-keys` | `1612`, `1608`, `1610`, `1001`, `1003`, `1002` |
| 19 | 删除 API Key | DELETE | `/api/v1/api-keys/{id}` | `1609`, `1003`, `1002` |
| 19 | 测试 API Key 连通性 | POST | `/api/v1/api-keys/{id}/test` | `1609`, `1601`, `1602`, `1603`, `1611`, `1003`, `1002` |
| 20 | 切换 Agent 对话模型 | PATCH | `/api/v1/agents/{id}/model` | `1202`, `1203`, `1604`, `1605`, `1601`, `1609`, `1001`, `1003`, `1002` |
| 21 | 我的额度 | GET | `/api/v1/quota` | `1002`, `1701` |
| 21 | 额度流水 | GET | `/api/v1/quota/transactions` | `1002`, `1701` |
| 21 | 后台额度账户列表 | GET | `/api/v1/admin/quota/accounts` | `2001`, `2002` |
| 21 | 后台额度流水 | GET | `/api/v1/admin/quota/transactions` | `2001`, `2002` |
| 21 | 额度与计费规则 | GET | `/api/v1/admin/quota/rules` | `2001`, `2002` |
| 21 | 更新计费/赠送规则 | PUT | `/api/v1/admin/quota/rules` | `2001`, `2002`, `2012`, `1001` |
| 21 | 额度异常记录 | GET | `/api/v1/admin/quota/anomalies` | `2001`, `2002` |
| 22 | 我的用量汇总 | GET | `/api/v1/usage/summary` | `1002`, `1001` |
| 22 | 我的用量（按模型） | GET | `/api/v1/usage/by-model` | `1002`, `1001` |
| 22 | 后台用量统计（按模型/按日） | GET | `/api/v1/admin/model-usage` | `2001`, `2002`, `1001` |
| 23 | 套餐列表 | GET | `/api/v1/plans` | `1005` |
| 23 | 我的订阅 | GET | `/api/v1/subscription` | `1002`, `1705` |
| 23 | 变更订阅 | POST | `/api/v1/subscription/change` | `1704`, `1706`, `1001`, `1002`, `1011`, `1012` |
| 23 | 取消自动续费 | POST | `/api/v1/subscription/cancel` | `1705`, `1706`, `1002` |
| 23 | 创建支付订单 | POST | `/api/v1/subscription/orders` | `1704`, `1709`, `1001`, `1002`, `1011`, `1012` |
| 23 | 我的支付订单 | GET | `/api/v1/subscription/orders` | `1001`, `1002` |
| 23 | 支付订单详情 | GET | `/api/v1/subscription/orders/{orderNo}` | `1710`, `1001`, `1002` |
| 23 | 微信支付回调 | POST | `/api/v1/payments/notify/wechat` | `1005` |
| 23 | 支付宝回调 | POST | `/api/v1/payments/notify/alipay` | `1005` |
| 23 | 后台支付订单列表 | GET | `/api/v1/admin/payments/orders` | `2001`, `2002` |
| 23 | 后台支付订单详情 | GET | `/api/v1/admin/payments/orders/{orderNo}` | `1710`, `2001`, `2002` |
| 23 | 后台套餐列表 | GET | `/api/v1/admin/subscription-plans` | `2001`, `2002` |
| 23 | 新建套餐 | POST | `/api/v1/admin/subscription-plans` | `2001`, `2002`, `1006`, `1001`, `2012` |
| 23 | 更新套餐 | PATCH | `/api/v1/admin/subscription-plans/{id}` | `2001`, `2002`, `1004`, `1001`, `2012` |
| 23 | 后台订阅用户列表 | GET | `/api/v1/admin/subscriptions` | `2001`, `2002` |
| 23 | 即将到期订阅 | GET | `/api/v1/admin/subscriptions/expiring` | `2001`, `2002` |
| 24 | 管理员登录 | POST | `/api/v1/admin/auth/login` | `2001`, `2003`, `2004`, `2005`, `1005`, `1001` |
| 24 | 管理员刷新令牌 | POST | `/api/v1/admin/auth/refresh` | `1106`, `1107`, `2001`, `1005` |
| 24 | 管理员登出 | POST | `/api/v1/admin/auth/logout` | `2001` |
| 24 | 当前管理员信息 | GET | `/api/v1/admin/me` | `2001`, `2002` |
| 24 | 修改管理员密码 | PUT | `/api/v1/admin/me/password` | `1907`, `1102`, `2004`, `2005`, `2001`, `1005` |
| 24 | 管理员账号列表 | GET | `/api/v1/admin/admins` | `2001`, `2002` |
| 24 | 新建管理员账号 | POST | `/api/v1/admin/admins` | `2001`, `2002`, `1006`, `1001`, `2012`, `2014` |
| 24 | 更新管理员账号 | PATCH | `/api/v1/admin/admins/{id}` | `2001`, `2002`, `2006`, `2007`, `1004`, `2012` |
| 24 | 重置管理员初始口令 | POST | `/api/v1/admin/admins/{id}/reset-password` | `2001`, `2002`, `1004`, `2012` |
| 24 | 角色列表 | GET | `/api/v1/admin/roles` | `2001`, `2002` |
| 24 | 权限码字典 | GET | `/api/v1/admin/permissions` | `2001`, `2002` |
| 25 | 用户列表 | GET | `/api/v1/admin/users` | `2001`, `2002`, `1001` |
| 25 | 用户详情 | GET | `/api/v1/admin/users/{id}` | `2010`, `2001`, `2002`, `1004` |
| 25 | 封禁/解封用户 | PATCH | `/api/v1/admin/users/{id}/status` | `2010`, `2011`, `2012`, `2001`, `2002`, `1004` |
| 25 | 用户设备列表 | GET | `/api/v1/admin/users/{id}/devices` | `2010`, `2001`, `2002`, `1004` |
| 25 | 强制解绑设备 | DELETE | `/api/v1/admin/users/{id}/devices/{did}` | `2010`, `1112`, `2001`, `2002`, `1004` |
| 25 | 用户额度详情 | GET | `/api/v1/admin/users/{id}/quota` | `2010`, `2001`, `2002`, `1004` |
| 25 | 调整用户额度 | POST | `/api/v1/admin/users/{id}/quota/adjust` | `2010`, `2012`, `1708`, `1701`, `2001`, `2002`, `1011`, `1012` |
| 25 | 用户用量统计 | GET | `/api/v1/admin/users/{id}/usage` | `2010`, `2001`, `2002`, `1001` |
| 26 | 供应商列表 | GET | `/api/v1/admin/model-providers` | `2001`, `2002` |
| 26 | 新建供应商 | POST | `/api/v1/admin/model-providers` | `2001`, `2002`, `1006`, `1001`, `2012` |
| 26 | 更新供应商 | PATCH | `/api/v1/admin/model-providers/{id}` | `2001`, `2002`, `1610`, `1001`, `2012` |
| 26 | 模型列表 | GET | `/api/v1/admin/models` | `2001`, `2002` |
| 26 | 模型详情 | GET | `/api/v1/admin/models/{id}` | `2001`, `2002`, `1004` |
| 26 | 新建模型 | POST | `/api/v1/admin/models` | `2001`, `2002`, `1610`, `1006`, `1001`, `2012` |
| 26 | 更新模型 | PATCH | `/api/v1/admin/models/{id}` | `2001`, `2002`, `1004`, `1001`, `2012` |
| 26 | 模型连通性测试 | POST | `/api/v1/admin/models/{id}/test` | `2001`, `2002`, `1004`, `1601`, `1602`, `1603`, `1607`, `1611`, `1005` |
| 26 | 调用失败记录 | GET | `/api/v1/admin/model-failures` | `2001`, `2002` |
| 27 | 数据总览 | GET | `/api/v1/admin/dashboard/overview` | `2001`, `2002` |
| 27 | 系统运行状态 | GET | `/api/v1/admin/dashboard/health` | `2001`, `2002` |
| 27 | 系统配置列表 | GET | `/api/v1/admin/system-config` | `2001`, `2002` |
| 27 | 批量更新配置 | PUT | `/api/v1/admin/system-config` | `2001`, `2002`, `2008`, `2009`, `2012`, `1001` |
| 27 | 配置变更历史 | GET | `/api/v1/admin/system-config/history` | `2001`, `2002` |
| 27 | 安全策略 | GET | `/api/v1/admin/security-policy` | `2001`, `2002` |
| 27 | 更新安全策略 | PUT | `/api/v1/admin/security-policy` | `2001`, `2002`, `2009`, `2012`, `1001` |
| 28 | 任务列表 | GET | `/api/v1/admin/jobs` | `2001`, `2002` |
| 28 | 任务详情 | GET | `/api/v1/admin/jobs/{id}` | `1901`, `2001`, `2002`, `1004` |
| 28 | 重试任务 | POST | `/api/v1/admin/jobs/{id}/retry` | `1901`, `1902`, `1903`, `2001`, `2002`, `2012` |
| 28 | 文档处理任务 | GET | `/api/v1/admin/knowledge/jobs` | `2001`, `2002` |
| 28 | 知识库存储统计 | GET | `/api/v1/admin/knowledge/storage` | `2001`, `2002` |
| 28 | 媒体清理任务 | GET | `/api/v1/admin/cleanup-tasks` | `2001`, `2002` |
| 29 | 审计日志列表 | GET | `/api/v1/admin/audit-logs` | `2001`, `2002` |
| 29 | 审计详情 | GET | `/api/v1/admin/audit-logs/{id}` | `1004`, `2001`, `2002` |
| 30 | 提交账号注销申请 | POST | `/api/v1/account/deletion-request` | `1907`, `1906`, `1102`, `1001`, `1002` |
| 30 | 查询注销申请状态 | GET | `/api/v1/account/deletion-request` | `1904`, `1004`, `1002` |
| 30 | 撤销注销申请 | POST | `/api/v1/account/deletion-request/cancel` | `1904`, `1905`, `1002` |
| 30 | 发起数据导出 | POST | `/api/v1/account/export-request` | `1002`, `1001` |
| 30 | 查询数据导出状态 | GET | `/api/v1/account/export-request` | `1002` |
| 30 | 注销申请列表 | GET | `/api/v1/admin/deletion-requests` | `2001`, `2002` |
| 30 | 立即执行注销 | POST | `/api/v1/admin/deletion-requests/{id}/execute` | `1904`, `1905`, `2012`, `2001`, `2002`, `2006` |

