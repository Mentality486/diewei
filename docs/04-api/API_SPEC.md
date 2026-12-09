# DIEWEI API 接口规范

> 本文件由 `tools/api/gen_openapi.py` 从 `tools/api/` 下的源数据生成，**请勿手工编辑**。
> 机器可读版本见同目录 `OPENAPI.yaml`；错误码见 `ERROR_CODES.md`；请求/响应示例见 `API_EXAMPLES.md`。

## 0. 通用约定

| 项 | 约定 |
| --- | --- |
| 基础路径 | `/api/v1` |
| 端用户域 | `/api/v1/**`（JWT `aud=USER`，密钥 `JWT_USER_SECRET`） |
| 管理后台域 | `/api/v1/admin/**`（JWT `aud=ADMIN`，密钥 `JWT_ADMIN_SECRET`，RBAC 到按钮级） |
| 响应包装 | `{code, message, data, requestId, timestamp}`；SSE 除外 |
| 时间格式 | UTC ISO-8601，如 `2026-12-03T05:21:00Z` |
| ID 类型 | int64（JS 客户端请用 string 承载，避免精度丢失） |
| 认证头 | `Authorization: Bearer <accessToken>` |
| 追踪头 | 请求可带 `X-Request-Id`；响应必回显 |
| 幂等头 | `Idempotency-Key: <uuid>`（标注为必填的写接口必须携带） |
| 分页（用户端） | 游标：`nextCursor` + `hasMore`，**不返回 total** |
| 分页（后台） | 服务端：`page` / `size` / `total` |
| 租户隔离 | `tenant_id`/`user_id` 由服务端从 token 解析，**不接受请求体传入** |
| 越权语义 | 统一 `1004 NOT_FOUND`，不泄露资源存在性 |

### 0.1 限流策略

| 策略键 | 阈值 | 说明 |
| --- | --- | --- |
| `auth.register` | 10 次/小时/IP | 注册接口，防批量注册 |
| `auth.verify` | 20 次/小时/IP | 验证码校验，防爆破（6 位数字） |
| `auth.login` | 10 次/分钟/IP；同账号连续失败 5 次锁定 15 分钟 | FR-AUTH-12 |
| `auth.refresh` | 60 次/分钟/用户 | 正常客户端每 15 分钟一次 |
| `auth.forgot` | 5 次/小时/IP | 找回密码，防邮件轰炸 |
| `auth.password` | 5 次/小时/用户 | 改密需旧密码校验 |
| `user.read` | 600 次/分钟/用户 | 通用读接口 |
| `user.write` | 120 次/分钟/用户 | 通用写接口 |
| `chat.send` | 60 次/分钟/用户 | 发消息 |
| `chat.stream` | 3 并发/用户；实例信号量 150 | 超出返回 1310；实例上限见 R-DLV-02 |
| `media.upload` | 30 次/小时/用户 | 预签名申请 |
| `knowledge.upload` | 30 次/小时/用户 | 预签名申请 |
| `memory.search` | 60 次/分钟/用户 | 语义检索 |
| `usage.read` | 60 次/分钟/用户 | 用量统计 |
| `admin.read` | 300 次/分钟/管理员 | 后台读接口 |
| `admin.write` | 60 次/分钟/管理员 | 后台写接口 |
| `admin.login` | 5 次/分钟/IP；连续失败 5 次锁定 15 分钟 | 后台登录 |
| `admin.quota_adjust` | 30 次/小时/管理员 | 额度调整，防误操作刷量 |
| `admin.model_test` | 20 次/小时/管理员 | 模型连通性测试会真实调用上游 |

超限统一返回 `1005 RATE_LIMITED`（HTTP 429），并带 `Retry-After`。

### 0.2 幂等机制

写接口的幂等分两层（**双保险**）：

1. **Redis SETNX**（快速失败，窗口期内命中直接返回首次结果）
2. **数据库唯一索引**（最终防线，Redis 挂掉也不会重复写入）

| 场景 | 幂等键 | 窗口 |
| --- | --- | --- |
| 发送消息 / 重新生成 | `Idempotency-Key`（客户端 UUID） | 24 小时 |
| 后台调整额度 | `Idempotency-Key` | 1 小时 |
| 变更订阅 | `Idempotency-Key` | 1 小时 |
| 注册 | 邮箱唯一索引 | 永久 |
| 刷新令牌 | `token_family_id` + `refresh_token_hash`（一次性消费） | 永久 |
| 上传完成 | `document_id` + `etag` | 永久 |
| 任务提交 | `async_job.dedup_key` | 永久 |

### 0.3 SSE 规范

`GET /api/v1/conversations/{id}/messages/stream?ticket=...`，`Accept: text/event-stream`。

| 事件 | data 结构 | 说明 |
| --- | --- | --- |
| `meta` | `{messageId, conversationId, seq, model}` | 首帧，告知助手消息已创建 |
| `delta` | `{text}` | 增量文本，可多次 |
| `usage` | `{inputTokens, outputTokens, estimated}` | 结算前发送 |
| `done` | `{finishReason, messageId}` | `finishReason` ∈ `stop`/`length`/`cancelled`/`error` |
| `error` | `{code, message}` | 生成失败；连接随后关闭 |
| （注释） | `:keepalive` | 每 15 秒一次，防中间层断连 |

- `id:` 为事件序号，客户端可用 `Last-Event-ID` 或 `resumeMessageId` 续传（Redis 保留 1 小时）。
- **连接最长 10 分钟**，超时由客户端重建并带 `resumeMessageId`。
- SSE 阶段**不持有数据库事务**；chunk 双写 Redis 与 SSE，保证断线可回放。
- 单用户并发上限 3，实例信号量 150；超出返回 `1310`。

---

## 1. 接口总览

| 类别 | 名称 | 接口数 |
| --- | --- | --- |
| 1 | 用户认证 | 12 |
| 2 | 用户资料 | 7 |
| 3 | 用户设备 | 3 |
| 4 | Agent 管理 | 9 |
| 5 | Agent 人格 | 5 |
| 6 | Agent 成长 | 1 |
| 7 | 对话 | 7 |
| 8 | 消息 | 6 |
| 9 | 流式响应 | 1 |
| 10 | 记忆管理 | 7 |
| 11 | 记忆确认 | 5 |
| 12 | 记忆删除 | 3 |
| 13 | 知识库 | 11 |
| 14 | 文件上传 | 4 |
| 15 | 图片分析 | 2 |
| 16 | 音频转写 | 2 |
| 17 | 语音生成 | 2 |
| 18 | 模型管理 | 3 |
| 19 | API Key 管理 | 4 |
| 20 | 模型切换 | 1 |
| 21 | 额度 | 7 |
| 22 | 资源使用 | 3 |
| 23 | 订阅 | 16 |
| 24 | 管理员认证 | 11 |
| 25 | 用户管理 | 8 |
| 26 | 模型管理后台 | 9 |
| 27 | 系统配置 | 7 |
| 28 | 异步任务 | 6 |
| 29 | 审计日志 | 2 |
| 30 | 数据删除 | 7 |
| | **合计** | **171** |

---

## 2. 用户认证

### POST `/api/v1/auth/register`

| 项 | 内容 |
| --- | --- |
| 功能 | 注册账号 |
| 说明 | 同一事务内创建 `tenant`（`type='PERSONAL'`，`code` 由服务端生成）+ `app_user`（`tenant_id` 指向该租户，`status='ACTIVE'`，`registered_channel` 记录来源）+ `user_profile` / `user_setting` 默认行 + 发放初始额度（`quota_account` + `quota_transaction` 一条 GRANT）。**不签发 token**，必须验证邮箱后才能登录。邮箱按 `email_normalized`（小写去空格）判重。V1 一人一租户，归属直接由 `app_user.tenant_id` 表达，**不建 tenant_member 表**。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `RegisterRequest` |
| Response | `RegisterResponse` |
| 成功状态码 | 201 |
| 错误码 | `1101`, `1102`, `1001`, `1005`, `1006` |
| 幂等要求 | 邮箱唯一索引（永久） |
| 分页 | 无（不分页） |
| 限流 | 10 次/小时/IP |

### POST `/api/v1/auth/verify-email`

| 项 | 内容 |
| --- | --- |
| 功能 | 验证邮箱 |
| 说明 | 校验 6 位数字验证码，成功后置 `app_user.status='ACTIVE'` 并允许登录。验证码一次性、10 分钟过期、同一验证码最多试 5 次（超限作废需重发）。重复验证已激活的邮箱视为成功（幂等）。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `VerifyEmailRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1108`, `1109`, `1001`, `1005`, `1004` |
| 幂等要求 | 重复提交同一验证码：已验证的邮箱直接返回成功 |
| 分页 | 无（不分页） |
| 限流 | 20 次/小时/IP |

### POST `/api/v1/auth/resend-verification`

| 项 | 内容 |
| --- | --- |
| 功能 | 重发验证邮件 |
| 说明 | 同一邮箱 60 秒内只能重发一次；每日上限 5 次。**无论邮箱是否存在、是否已验证都返回成功**（防账号枚举），仅在确实需要重发时才真正投递。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ResendVerificationRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1005`, `1004`, `1001` |
| 幂等要求 | 同一邮箱 60 秒内重复提交只投递一封（Redis 节流）；响应恒为成功 |
| 分页 | 无（不分页） |
| 限流 | 5 次/小时/IP |

### POST `/api/v1/auth/login`

| 项 | 内容 |
| --- | --- |
| 功能 | 登录 |
| 说明 | 校验邮箱密码 → 签发 access JWT（aud=USER，900s）+ refresh token（30 天，服务端只存 SHA-256）。失败不区分「邮箱不存在」与「密码错误」。连续 5 次失败锁定 15 分钟。账号处于 PENDING_DELETION 时拒绝登录（1113）。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `LoginRequest` |
| Response | `LoginResponse` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1005`, `1103`, `1104`, `1105`, `1113`, `1001` |
| 幂等要求 | 非幂等：每次成功登录新建一条 user_session（同一 deviceId 复用设备记录，但会话独立） |
| 分页 | 无（不分页） |
| 限流 | 10 次/分钟/IP；同账号连续失败 5 次锁定 15 分钟 |

### POST `/api/v1/auth/refresh`

| 项 | 内容 |
| --- | --- |
| 功能 | 刷新访问令牌 |
| 说明 | refresh token 轮换（ROTATED）：旧 token 立即失效，签发新的一对。**重放已轮换的 token → 吊销该 device 全部会话并返回 1107**。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `RefreshRequest` |
| Response | `TokenPair` |
| 成功状态码 | 200 |
| 错误码 | `1106`, `1107`, `1002`, `1001`, `1005` |
| 幂等要求 | token_family_id + refresh_token_hash（一次性消费） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### POST `/api/v1/auth/logout`

| 项 | 内容 |
| --- | --- |
| 功能 | 登出 |
| 说明 | 吊销当前 refresh token；allDevices=true 时吊销该用户全部会话。access token 无法即时作废（最长 15 分钟内仍有效，见 §风险）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `LogoutRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1001` |
| 幂等要求 | 重复登出幂等（已吊销的会话直接返回成功） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/auth/forgot-password`

| 项 | 内容 |
| --- | --- |
| 功能 | 找回密码——发送重置邮件 |
| 说明 | **无论邮箱是否存在都返回成功**（防账号枚举）。邮件内含一次性 reset token，30 分钟有效。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ForgotPasswordRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1005`, `1001` |
| 幂等要求 | 同一邮箱 60 秒内只投递一封（Redis 节流）；响应恒为成功 |
| 分页 | 无（不分页） |
| 限流 | 5 次/小时/IP |

### POST `/api/v1/auth/reset-password`

| 项 | 内容 |
| --- | --- |
| 功能 | 找回密码——重置 |
| 说明 | 用邮件 token 设置新密码，成功后吊销该用户全部会话（强制重新登录）。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ResetPasswordRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1110`, `1102`, `1001`, `1005` |
| 幂等要求 | reset token 一次性消费：重复提交返回 1110 |
| 分页 | 无（不分页） |
| 限流 | 5 次/小时/IP |

### PUT `/api/v1/auth/password`

| 项 | 内容 |
| --- | --- |
| 功能 | 修改密码 |
| 说明 | 校验旧密码 → 设新密码 → 吊销除当前会话外的全部会话。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ChangePasswordRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1907`, `1102`, `1002`, `1001`, `1005` |
| 幂等要求 | 重复提交同一请求会因旧密码已失效返回 1907（客户端应视为已成功） |
| 分页 | 无（不分页） |
| 限流 | 5 次/小时/用户 |

### GET `/api/v1/auth/sessions`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询登录会话列表 |
| 说明 | 返回该用户全部未吊销会话（user_session），current 标记本次请求所用会话。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SessionList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### DELETE `/api/v1/auth/sessions/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 吊销指定会话 |
| 说明 | 吊销一条登录会话（踢下线）。不能吊销当前会话（用登出）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1111`, `1002`, `1004`, `1003` |
| 幂等要求 | 幂等：会话已吊销时返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/auth/sessions`

| 项 | 内容 |
| --- | --- |
| 功能 | 吊销全部会话 |
| 说明 | 强制所有设备下线（改密后自动触发，也可手动）。当前会话一并失效。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 幂等：全部吊销后重复调用返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 3. 用户资料

### GET `/api/v1/me`

| 项 | 内容 |
| --- | --- |
| 功能 | 获取当前用户聚合信息 |
| 说明 | 一次返回账号、资料、设置、额度摘要与订阅，供 App 启动时拉取（避免首屏多次请求）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MeResponse` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1113` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/me/profile`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新资料 |
| 说明 | 只传要改的字段（null 表示清空，不传表示不改）。preferredName 会在 Prompt 中优先于 nickname 使用。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `UserProfileUpdateRequest` |
| Response | `UserProfileDto` |
| 成功状态码 | 200 |
| 错误码 | `1001`, `1002`, `1801` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/me/settings`

| 项 | 内容 |
| --- | --- |
| 功能 | 获取设置 |
| 说明 | 返回 user_setting 全部字段。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `UserSettingDto` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/me/settings`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新设置 |
| 说明 | 只传要改的字段。memoryConfirmThreshold 影响记忆自动保存策略（FR-MEM-03）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `UserSettingUpdateRequest` |
| Response | `UserSettingDto` |
| 成功状态码 | 200 |
| 错误码 | `1001`, `1002`, `1604` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/me/models`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的模型列表 |
| 说明 | 平台可用模型 + 用户自建的自定义模型。custom=true 表示用户自建（可删除）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `UserModelList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/me/models`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建自定义模型 |
| 说明 | 需要已配置自定义服务 Key（baseUrl + Key）。创建后可在 Agent 设置中按用途绑定，对话/摘要/记忆抽取/向量化都会用你自己的 Key 调用（D-168）。价格记 0，不走平台计费。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `UserModelCreateRequest` |
| Response | `UserModelDto` |
| 成功状态码 | 201 |
| 错误码 | `1001`, `1002`, `1604`, `1612` |
| 幂等要求 | 非幂等（重复调用会重复生效，客户端须自行防抖） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/me/models/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除自定义模型 |
| 说明 | 仅能删除自己的自定义模型；被 Agent 用途绑定时拒绝并提示先改绑。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1604`, `1001`, `1002` |
| 幂等要求 | 非幂等（重复调用会重复生效，客户端须自行防抖） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 4. 用户设备

### POST `/api/v1/devices`

| 项 | 内容 |
| --- | --- |
| 功能 | 注册或更新设备 |
| 说明 | 按 deviceId upsert。同一用户同一 deviceId 只保留一条记录；重复注册只更新元数据与 last_active_at。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `DeviceRegisterRequest` |
| Response | `DeviceDto` |
| 成功状态码 | 201 |
| 错误码 | `1001`, `1002`, `1112` |
| 幂等要求 | (tenant_id, user_id, device_id) 唯一索引 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/devices`

| 项 | 内容 |
| --- | --- |
| 功能 | 设备列表 |
| 说明 | 返回未吊销设备，按 last_active_at 倒序。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DeviceList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### DELETE `/api/v1/devices/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 解绑设备 |
| 说明 | 吊销该设备的全部会话并把设备置 revoked（push token 一并清除）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1112`, `1004`, `1003`, `1002` |
| 幂等要求 | 幂等：设备已解绑时返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 5. Agent 管理

### GET `/api/v1/agents`

| 项 | 内容 |
| --- | --- |
| 功能 | Agent 列表 |
| 说明 | 个人租户（tenant.type=PERSONAL）下 V1 最多 1 个 ACTIVE Agent；组织租户可多个，故仍用列表结构。status 不传则返回全部非 DELETED 的。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `status`（按状态过滤，可选） |
| Request | 无请求体 |
| Response | `AgentList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/agents`

| 项 | 内容 |
| --- | --- |
| 功能 | 创建 Agent |
| 说明 | 套餐 agent_limit（V1=1）已满时返回 1201。**创建时人格已由客户端生成好并一并提交**（草稿不落服务端，见 D-035 与阶段 3 决定），本接口在一个事务内写 agent / agent_persona / agent_persona_version(v1, source=GUIDED) / agent_growth_profile / agent_setting(默认值)。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AgentCreateRequest` |
| Response | `AgentDto` |
| 成功状态码 | 201 |
| 错误码 | `1201`, `1205`, `1206`, `1001`, `1002`, `1604` |
| 幂等要求 | 同一租户 ACTIVE Agent 唯一部分索引（双保险，防并发重复创建） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/agents/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | Agent 详情 |
| 说明 | 含当前人格摘要、当前模型、成长摘要。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AgentDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/agents/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新 Agent |
| 说明 | 改名/换头像/改简介。人格内容走 PUT /persona。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AgentUpdateRequest` |
| Response | `AgentDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1205`, `1001`, `1003`, `1002` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/agents/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除 Agent |
| 说明 | 软删（status=DELETED, deleted_at=now()）。级联：会话与消息按软删处理，记忆与知识库进入删除任务。**不可恢复**；归档请用 archive。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002`, `1006` |
| 幂等要求 | 幂等：已归档/已删除再删返回成功（软删，不物理删除） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/agents/{id}/archive`

| 项 | 内容 |
| --- | --- |
| 功能 | 归档 Agent |
| 说明 | 归档后禁止对话/改人格/换模型，但数据保留可恢复（FR-AGENT-05）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AgentDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1203`, `1003`, `1002` |
| 幂等要求 | 已归档再归档返回成功（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/agents/{id}/restore`

| 项 | 内容 |
| --- | --- |
| 功能 | 恢复已归档 Agent |
| 说明 | ARCHIVED → ACTIVE。若此时已有其他 ACTIVE Agent 且超出套餐上限则返回 1201。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AgentDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1201`, `1003`, `1002` |
| 幂等要求 | 幂等：已恢复再恢复返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/agents/{id}/settings`

| 项 | 内容 |
| --- | --- |
| 功能 | 获取 Agent 运行参数 |
| 说明 | 返回 agent_setting 的 7 个可调项：temperature / maxOutputTokens / historyMessageLimit / memoryEnabled / knowledgeEnabled / autoTtsEnabled / extraPrompt。创建 Agent 时已写入默认行，故这里不会返回 404。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AgentSettingDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/agents/{id}/settings`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新 Agent 运行参数 |
| 说明 | **局部更新**：只提交要改的字段，未提交的保持不变。每个字段独立校验取值域，越界返回 1001 并在 error.details 里指出是哪个字段。**temperature 的优先级低于 agent_model_config.temperature**：若某次模型绑定显式指定了温度，则以绑定值为准（见 PATCH /agents/{id}/model）。extraPrompt 显式传 null 表示清空，不传表示不变。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AgentSettingUpdateRequest` |
| Response | `AgentSettingDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1203`, `1001`, `1003`, `1002` |
| 幂等要求 | 局部更新语义（unset 字段不变），同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 6. Agent 人格

### GET `/api/v1/agents/{id}/persona`

| 项 | 内容 |
| --- | --- |
| 功能 | 获取当前人格 |
| 说明 | 返回 agent_persona 当前版本。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `PersonaDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PUT `/api/v1/agents/{id}/persona`

| 项 | 内容 |
| --- | --- |
| 功能 | 保存人格（生成新版本） |
| 说明 | 不覆盖历史：写一条 agent_persona_version(snapshot=旧值) 再更新 agent_persona，version_no+1。携带 versionNo 且与当前不一致时返回 1204（乐观锁）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `PersonaUpdateRequest` |
| Response | `PersonaDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1204`, `1206`, `1001`, `1003`, `1002` |
| 幂等要求 | versionNo 乐观锁 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/agents/{id}/persona/versions`

| 项 | 内容 |
| --- | --- |
| 功能 | 人格历史版本 |
| 说明 | 倒序游标分页。snapshot 为完整快照。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `PersonaVersionList` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/agents/{id}/persona/versions/{versionNo}/rollback`

| 项 | 内容 |
| --- | --- |
| 功能 | 回滚到指定版本 |
| 说明 | 把该版本快照写回 agent_persona，**并生成一个新版本**（version_no+1，change_type=ROLLBACK），历史不被截断。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID）；`versionNo`（目标版本号） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `PersonaDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1004`, `1003`, `1002` |
| 幂等要求 | 同一目标版本的重复回滚会产生多个新版本，不幂等（客户端应确认后调用） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/personas/generate`

| 项 | 内容 |
| --- | --- |
| 功能 | 引导式生成人格（SSE 流式） |
| 说明 | **无 Agent 依赖**：草稿只在客户端本地（阶段 3 决定不落库），本接口纯计算——接收问卷答案，流式返回结构化人格 JSON 片段。生成用独立 Prompt 模板，不经过 ContextBuilder（避免把记忆注入人格）。事件序列：meta → delta* → done（或 error）。**不扣用户模型额度**，计入平台成本。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `PersonaGenerateRequest` |
| Response | SSE 事件流 |
| 成功状态码 | 200 |
| 错误码 | `1603`, `1604`, `1606`, `1607`, `1611`, `1702`, `1310` |
| 幂等要求 | 非幂等（LLM 输出有随机性）；客户端重试即重新生成 |
| 分页 | 无（不分页） |
| 限流 | 3 并发/用户；实例信号量 150 |

## 7. Agent 成长

### GET `/api/v1/agents/{id}/growth`

| 项 | 内容 |
| --- | --- |
| 功能 | 获取成长档案 |
| 说明 | 返回互动轮次、记忆数、知识文档数、熟悉话题与自然语言成长摘要。**刻意不含等级/经验值/亲密度**（C6 品牌红线）。首次对话前返回 1207。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `GrowthDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1207`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

## 8. 对话

### GET `/api/v1/conversations`

| 项 | 内容 |
| --- | --- |
| 功能 | 会话列表 |
| 说明 | 游标分页，按 last_message_at DESC, id DESC 排序。**不返回总数**（避免 COUNT(*)）。默认只返回 status=ACTIVE；archived=true 时返回已归档。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `agentId`（按 Agent 过滤，可选）；`archived`（是否查看已归档，可选）；`cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `ConversationList` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1202` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/conversations`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建会话 |
| 说明 | 同一 Agent 可有多个会话。不传 title 时用「新对话」，首条消息后异步生成标题。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ConversationCreateRequest` |
| Response | `ConversationDto` |
| 成功状态码 | 201 |
| 错误码 | `1202`, `1203`, `1001`, `1003`, `1002` |
| 幂等要求 | 非幂等：每次调用新建一个会话，客户端须自行防重复点击 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/conversations/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 会话详情 |
| 说明 | 含 messageCount / lastSeq / 最后一条消息摘要。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ConversationDto` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/conversations/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新会话（重命名） |
| 说明 | 仅允许改 title；status 只接受 ACTIVE（用于取消归档）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `ConversationUpdateRequest` |
| Response | `ConversationDto` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1309`, `1001`, `1003`, `1002` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/conversations/{id}/archive`

| 项 | 内容 |
| --- | --- |
| 功能 | 归档会话 |
| 说明 | 归档后禁止发消息（1309），历史仍可读。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ConversationDto` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1003`, `1002` |
| 幂等要求 | 已归档再归档返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/conversations/{id}/unarchive`

| 项 | 内容 |
| --- | --- |
| 功能 | 取消归档 |
| 说明 | ARCHIVED → ACTIVE。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ConversationDto` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1003`, `1002` |
| 幂等要求 | 幂等：未归档时返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/conversations/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除会话 |
| 说明 | mode=soft（默认）：软删会话与消息，记忆**保留**（memory_source 快照保留，C5）。mode=hard：软删 + 投递异步清理任务（对象存储、向量），记忆仍保留。两种模式都**不删记忆**；要删记忆请用 DELETE /memories/{id}。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `mode`（删除模式，可选） |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1003`, `1002`, `1901` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 9. 消息

### GET `/api/v1/conversations/{id}/messages`

| 项 | 内容 |
| --- | --- |
| 功能 | 消息列表 |
| 说明 | 游标分页。order=desc（默认，用于首屏最近 N 条）或 asc（用于向上翻历史）。游标为 seq 值，稳定且不受新消息影响。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `order`（排序方向，可选）；`beforeSeq`（返回 seq < beforeSeq 的消息（desc 翻页），可选）；`afterSeq`（返回 seq > afterSeq 的消息（asc 增量同步），可选）；`cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `MessageList` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/conversations/{id}/messages`

| 项 | 内容 |
| --- | --- |
| 功能 | 发送消息 |
| 说明 | **核心链路**。单事务 T1：分配 seq（SELECT next_seq ... FOR UPDATE）→ 写 message(USER, COMPLETED) → 写 message_part → 更新 conversation → 平台模型则预扣额度并写 quota_transaction(RESERVE)。事务提交后再写 Redis stream:ticket（TTL 300s）并返回 streamTicket。**额度不足则整个 T1 回滚，消息不落库**（避免产生无法回答的孤儿消息）。返回 200 后客户端用 streamTicket 建立 SSE（见第 9 类）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `SendMessageRequest` |
| Response | `SendMessageResponse` |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1307`, `1308`, `1309`, `1311`, `1702`, `1703`, `1604`, `1605`, `1801`, `1805`, `1501`, `1001`, `1002`, `1003`, `1011`, `1012`, `1013` |
| 幂等要求 | **Idempotency-Key 必填**：Redis SETNX（24h）+ message.idempotency_key 唯一索引双保险。命中时返回首次的 messageId 与原 streamTicket |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### GET `/api/v1/messages/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 消息详情 |
| 说明 | 含全部分段（parts）与用量。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MessageDto` |
| 成功状态码 | 200 |
| 错误码 | `1302`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/messages/{id}/cancel`

| 项 | 内容 |
| --- | --- |
| 功能 | 取消生成 |
| 说明 | 仅 PENDING/STREAMING 可取消（1303）。已生成内容**保留**并标记 CANCELLED，客户端展示「已停止」；额度按实际已产生 token 结算。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MessageDto` |
| 成功状态码 | 200 |
| 错误码 | `1302`, `1303`, `1003`, `1002` |
| 幂等要求 | 已取消再取消返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/messages/{id}/regenerate`

| 项 | 内容 |
| --- | --- |
| 功能 | 重新生成助手回复 |
| 说明 | 对指定的**用户消息**重新生成回复，生成新的助手消息（不覆盖旧回复）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `RegenerateRequest` |
| Response | `SendMessageResponse` |
| 成功状态码 | 200 |
| 错误码 | `1302`, `1702`, `1604`, `1001`, `1003`, `1002`, `1011` |
| 幂等要求 | Idempotency-Key 必填（同发送消息） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### DELETE `/api/v1/messages/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除单条消息 |
| 说明 | 软删消息与分段。**不影响记忆**（记忆的来源快照独立保存）。STREAMING 中禁止删除（1312）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1302`, `1312`, `1003`, `1002` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 10. 流式响应

### GET `/api/v1/conversations/{id}/messages/stream`

| 项 | 内容 |
| --- | --- |
| 功能 | 建立 SSE 流 |
| 说明 | **一次性票据鉴权**：ticket 来自发送消息的响应，存在 Redis `stream:ticket:{ticket}`（TTL 300s），校验 tenant+user 归属后立即 DEL（一次性）。  事件类型（`event:` 字段）： - `meta`：`{messageId, conversationId, seq, model}` - `delta`：`{text}` 增量文本 - `usage`：`{inputTokens, outputTokens, estimated}` - `done`：`{finishReason, messageId}`，finishReason ∈ stop/length/cancelled/error - `error`：`{code, message}`（业务码见 ERROR_CODES.md） - 心跳：每 15 秒发注释行 `:keepalive`  `id:` 为事件序号，支持 `Last-Event-ID` 头或 `resumeMessageId` 查询参数续传（Redis `stream:{messageId}` 保留 1 小时）。 **连接最长 10 分钟**（SQ-06），超时后客户端带 resumeMessageId 重建。 **SSE 阶段不持有数据库事务**（I-2）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `ticket`（一次性流式票据（必填））；`resumeMessageId`（续传目标消息 ID，可选）；`lastEventId`（上次收到的事件序号（等价于 Last-Event-ID 头），可选） |
| Request | 无请求体 |
| Response | SSE 事件流 |
| 成功状态码 | 200 |
| 错误码 | `1301`, `1304`, `1305`, `1306`, `1310`, `1002`, `1003` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 3 并发/用户；实例信号量 150 |

## 11. 记忆管理

### GET `/api/v1/agents/{id}/memories`

| 项 | 内容 |
| --- | --- |
| 功能 | 记忆列表 |
| 说明 | 按类型/状态过滤，游标分页。is_sensitive=true 的记忆 memoryContent 返回占位符，需单独请求详情。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `memoryType`（按类型过滤，可选）；`factStatus`（按事实状态过滤，可选）；`layerType`（按层次过滤，可选）；`cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `MemoryList` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/agents/{id}/memories`

| 项 | 内容 |
| --- | --- |
| 功能 | 手动新增记忆 |
| 说明 | source_type=MANUAL，confirmation_status=CONFIRMED，confidence=1.0。同 (agent_id, memory_type, memory_key) 已存在有效记忆时返回 1406，应改用 PATCH。写入后异步生成向量（失败不影响记忆本体，见 VECTOR_DESIGN）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `MemoryCreateRequest` |
| Response | `MemoryDto` |
| 成功状态码 | 201 |
| 错误码 | `1202`, `1406`, `1001`, `1003`, `1002` |
| 幂等要求 | (agent_id, memory_type, memory_key) 部分唯一索引 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/memories/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 记忆详情 |
| 说明 | 含来源片段（memory_source）与版本数。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MemoryDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/memories/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 编辑记忆 |
| 说明 | 用户编辑：confidence 置 1.0，confirmation_status=CONFIRMED，并写一条 memory_version（change_type=USER_EDIT）。携带 versionNo 做乐观锁。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `MemoryUpdateRequest` |
| Response | `MemoryDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1404`, `1001`, `1006`, `1003`, `1002` |
| 幂等要求 | versionNo 乐观锁 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/memories/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除单条记忆 |
| 说明 | 软删记忆 + 来源 + 向量，写 memory_deletion_task(SINGLE_MEMORY) 并投递异步任务。**原聊天记录不删**（粒度差异见 §13.1）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DeletionTaskDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1407`, `1003`, `1002` |
| 幂等要求 | 同一目标已有进行中的删除任务时返回该任务（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/agents/{id}/memories/search`

| 项 | 内容 |
| --- | --- |
| 功能 | 语义检索记忆 |
| 说明 | pgvector 相似检索（halfvec 1536，HNSW 索引），按租户 + Agent 过滤，只检索 fact_status=ACTIVE 且 confirmation_status≠PENDING_CONFIRM 的记忆。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | `MemorySearchRequest` |
| Response | `CursorPageOfMemorySearchHit` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1509`, `1001`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读检索，不写入 retrieval_log 之外的状态） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 60 次/分钟/用户 |

### POST `/api/v1/agents/{id}/memories/lock`

| 项 | 内容 |
| --- | --- |
| 功能 | 锁定/解锁记忆 |
| 说明 | 锁定后自动更新一律转为待确认建议（C14 / FR-MEM-10）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `MemoryLockRequest` |
| Response | `MemoryDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1001`, `1003`, `1002` |
| 幂等要求 | 按目标状态设置（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 12. 记忆确认

### GET `/api/v1/agents/{id}/memories/pending`

| 项 | 内容 |
| --- | --- |
| 功能 | 待确认记忆列表 |
| 说明 | 返回 confirmation_status=PENDING_CONFIRM 的记忆，含「因为你说过这句话」的来源片段。**未确认的记忆不进入上下文**（FR-MEM-04）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `PendingMemoryList` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/memories/{id}/confirm`

| 项 | 内容 |
| --- | --- |
| 功能 | 确认记忆 |
| 说明 | PENDING_CONFIRM → CONFIRMED / ACTIVE。可携带 editedContent 先修正再确认。成功后异步重建向量。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `MemoryConfirmRequest` |
| Response | `MemoryDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1405`, `1001`, `1003`, `1002` |
| 幂等要求 | 已确认再确认返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/memories/{id}/reject`

| 项 | 内容 |
| --- | --- |
| 功能 | 拒绝记忆 |
| 说明 | PENDING_CONFIRM → REJECTED，fact_status=DELETED，并删向量。被拒内容不再出现在任何上下文。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MemoryDto` |
| 成功状态码 | 200 |
| 错误码 | `1401`, `1003`, `1002` |
| 幂等要求 | 已拒绝再拒绝返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/agents/{id}/memories/conflicts`

| 项 | 内容 |
| --- | --- |
| 功能 | 冲突列表 |
| 说明 | 默认只返回 resolution=PENDING 的冲突，两侧内容与来源一并给出。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `includeResolved`（是否包含已裁决的，可选） |
| Request | 无请求体 |
| Response | `ConflictList` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/memories/conflicts/{id}/resolve`

| 项 | 内容 |
| --- | --- |
| 功能 | 裁决冲突 |
| 说明 | 单事务：胜出方 CONFIRMED/ACTIVE/confidence=1.0；败方 SUPERSEDED；冲突置 USER_DECIDED；双方各写一条 memory_version。**用户裁决优先于任何自动置信度**（FR-MEM-05）。败方**保留**（SUPERSEDED）而非删除，保证可追溯。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `ResolveConflictRequest` |
| Response | `ConflictDto` |
| 成功状态码 | 200 |
| 错误码 | `1402`, `1403`, `1401`, `1001`, `1003`, `1002` |
| 幂等要求 | 已裁决再裁决返回 1403（不幂等，防覆盖） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 13. 记忆删除

### POST `/api/v1/memory-deletion-tasks`

| 项 | 内容 |
| --- | --- |
| 功能 | 发起记忆删除任务 |
| 说明 | 支持按消息区间（MESSAGE_RANGE）批量删除由该区间消息提取的记忆。异步执行，返回任务 ID 供轮询。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `DeletionTaskCreateRequest` |
| Response | `DeletionTaskDto` |
| 成功状态码 | 202 |
| 错误码 | `1202`, `1407`, `1001`, `1003`, `1002` |
| 幂等要求 | 同一目标已有进行中任务时返回该任务（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/memory-deletion-tasks/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询删除任务 |
| 说明 | 返回进度计数（deletedMemoryCount / deletedMessageCount / deletedVectorCount）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DeletionTaskDto` |
| 成功状态码 | 200 |
| 错误码 | `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/memory-deletion-tasks`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除任务列表 |
| 说明 | 游标分页，倒序。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `CursorPageOfDeletionTaskDto` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

## 14. 知识库

### GET `/api/v1/knowledge/spaces`

| 项 | 内容 |
| --- | --- |
| 功能 | 知识空间列表 |
| 说明 | 按 Agent 过滤。含文档数、切片数、占用字节。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `agentId`（按 Agent 过滤，可选） |
| Request | 无请求体 |
| Response | `SpaceList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/knowledge/spaces`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建知识空间 |
| 说明 | 个人租户 V1 每 Agent 1 个空间。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `SpaceCreateRequest` |
| Response | `SpaceDto` |
| 成功状态码 | 201 |
| 错误码 | `1202`, `1001`, `1003`, `1002` |
| 幂等要求 | 非幂等：每次调用新建一个空间（同名允许，以 id 区分） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/knowledge/spaces/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 空间详情 |
| 说明 | 含配额占用情况。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SpaceDto` |
| 成功状态码 | 200 |
| 错误码 | `1501`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### DELETE `/api/v1/knowledge/spaces/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除空间 |
| 说明 | 级联删除文档、切片、向量与对象存储文件；不可恢复。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1501`, `1003`, `1002`, `1901` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/knowledge/spaces/{id}/documents`

| 项 | 内容 |
| --- | --- |
| 功能 | 文档列表 |
| 说明 | 游标分页。status 可过滤（如只看 PARSE_FAILED）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `status`（按状态过滤，可选）；`cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `DocumentList` |
| 成功状态码 | 200 |
| 错误码 | `1501`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/knowledge/documents/presign`

| 项 | 内容 |
| --- | --- |
| 功能 | 申请文档上传预签名 |
| 说明 | **文件不经过 API 中转**（避免占用应用内存与带宽）。服务端先校验配额（文档数、总字节）与格式白名单，再生成 5 分钟有效的预签名 PUT（限 content-length）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `PresignRequest` |
| Response | `PresignResponse` |
| 成功状态码 | 200 |
| 错误码 | `1501`, `1503`, `1504`, `1505`, `1506`, `1001`, `1003`, `1002` |
| 幂等要求 | (space_id, content_hash) 重复申请会复用未完成的 documentId |
| 分页 | 无（不分页） |
| 限流 | 30 次/小时/用户 |

### POST `/api/v1/knowledge/documents/{id}/complete`

| 项 | 内容 |
| --- | --- |
| 功能 | 上传完成确认 |
| 说明 | HEAD 校验对象存在与大小一致 → status=PENDING_PARSE → 投递 DOC_PARSE 异步任务。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `CompleteUploadRequest` |
| Response | `DocumentDto` |
| 成功状态码 | 202 |
| 错误码 | `1502`, `1507`, `1510`, `1001`, `1003`, `1002` |
| 幂等要求 | 对已 complete 的文档重复调用返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/knowledge/documents/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 文档详情 |
| 说明 | 含解析进度、切片数、token 数、失败原因（脱敏）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DocumentDto` |
| 成功状态码 | 200 |
| 错误码 | `1502`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### DELETE `/api/v1/knowledge/documents/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除文档 |
| 说明 | 级联删切片、向量与对象；空间统计随之更新。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1502`, `1003`, `1002` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/knowledge/documents/{id}/reindex`

| 项 | 内容 |
| --- | --- |
| 功能 | 重建索引 |
| 说明 | PARSE_FAILED / INDEX_FAILED 时可重试；READY 状态也可强制重建（如换 embedding 模型）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DocumentDto` |
| 成功状态码 | 202 |
| 错误码 | `1502`, `1510`, `1003`, `1002` |
| 幂等要求 | 已有进行中的重建任务时返回该任务 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/knowledge/search`

| 项 | 内容 |
| --- | --- |
| 功能 | 知识库检索 |
| 说明 | 混合检索：向量（pgvector HNSW）+ 关键词（tsvector）排序融合。**必须带 tenant_id + space_id**，否则跨租户泄露（AC-SEC-01）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | `KnowledgeSearchRequest` |
| Response | `CursorPageOfKnowledgeSearchHit` |
| 成功状态码 | 200 |
| 错误码 | `1501`, `1509`, `1001`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读检索） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 60 次/分钟/用户 |

## 15. 文件上传

### POST `/api/v1/media/presign`

| 项 | 内容 |
| --- | --- |
| 功能 | 申请媒体上传预签名 |
| 说明 | 按 type 校验 MIME 白名单与大小上限（图片 10 MiB / 音频 25 MiB / 音频时长 120s）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `MediaPresignRequest` |
| Response | `MediaPresignResponse` |
| 成功状态码 | 200 |
| 错误码 | `1802`, `1803`, `1001`, `1003`, `1002` |
| 幂等要求 | 同一用户同一 mime+size+分钟窗口内可复用（非强幂等） |
| 分页 | 无（不分页） |
| 限流 | 30 次/小时/用户 |

### POST `/api/v1/media/{id}/complete`

| 项 | 内容 |
| --- | --- |
| 功能 | 媒体上传完成确认 |
| 说明 | 服务端回源 HEAD 校验大小与校验和、读取图片尺寸、剥离 EXIF GPS（隐私）→ status=READY，expires_at=+30d。请求体带客户端计算的大小与 sha256，用于对账。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `MediaCompleteRequest` |
| Response | `MediaDto` |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1804`, `1001`, `1003`, `1002` |
| 幂等要求 | 对已 READY 的媒体重复调用返回当前状态 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/media/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 媒体详情 |
| 说明 | 返回短期签名 URL（不返回对象存储的长期路径）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `MediaDto` |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1805`, `1004`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### DELETE `/api/v1/media/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除媒体 |
| 说明 | ref_count > 0 时拒绝（1809）；否则置 DELETED 并投递清理任务。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1809`, `1003`, `1002` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 16. 图片分析

### POST `/api/v1/media/{id}/analyze`

| 项 | 内容 |
| --- | --- |
| 功能 | 图片分析（同步） |
| 说明 | 调用视觉模型分析图片，结果落 media_analysis。图片以**签名 URL** 传给上游，不塞 base64（减少 token 与内存）。同步返回，耗时受模型影响，网关超时 120s。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AnalyzeRequest` |
| Response | `AnalysisDto` |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1805`, `1604`, `1605`, `1603`, `1606`, `1702`, `1003`, `1002` |
| 幂等要求 | 非幂等（每次调用都真实消耗上游 token）；Idempotency-Key 可选，30s 内去重 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### GET `/api/v1/media/{id}/analysis`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询图片分析历史 |
| 说明 | 按时间倒序返回该媒体的全部分析记录。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `CursorPageOfAnalysisDto` |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

## 17. 音频转写

### POST `/api/v1/media/{id}/transcribe`

| 项 | 内容 |
| --- | --- |
| 功能 | 提交音频转写任务 |
| 说明 | 异步：写 audio_processing_job(QUEUED) + async_job(ASR) + XADD stream:media:asr。**ASR 未配置时任务置 FAILED（1806），明确失败，不伪造文本**。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `TranscribeRequest` |
| Response | `TranscribeResponse` |
| 成功状态码 | 202 |
| 错误码 | `1801`, `1805`, `1806`, `1802`, `1001`, `1003`, `1002` |
| 幂等要求 | 同一媒体已有进行中的转写任务时返回该任务（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/media/{id}/transcription`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询转写状态与结果 |
| 说明 | 状态 QUEUED/RUNNING/SUCCESS/FAILED，成功后同时返回 transcript 全文与分段。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `TranscriptDto` |
| 成功状态码 | 200 |
| 错误码 | `1801`, `1808`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

## 18. 语音生成

### POST `/api/v1/messages/{id}/speech`

| 项 | 内容 |
| --- | --- |
| 功能 | 为助手消息生成语音 |
| 说明 | 写 speech_generation(QUEUED) + XADD stream:media:tts。音色由 agent_persona 决定。**TTS 未配置时返回 1807，文本仍可见**（AC-MM-04）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `SpeechRequest` |
| Response | `SpeechDto` |
| 成功状态码 | 202 |
| 错误码 | `1302`, `1807`, `1707`, `1001`, `1003`, `1002` |
| 幂等要求 | 同一消息已有 READY 语音时直接返回（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/messages/{id}/speech`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询语音生成结果 |
| 说明 | READY → 返回签名 URL；PROCESSING → 202 + retryAfter；FAILED → 200 + reason（文本仍可读）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SpeechDto` |
| 成功状态码 | 200 |
| 错误码 | `1302`, `1807`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

## 19. 模型管理

### GET `/api/v1/models`

| 项 | 内容 |
| --- | --- |
| 功能 | 可用模型列表 |
| 说明 | 返回 status=ACTIVE 且用户有权使用的模型（平台模型 + 已配置 BYOK 的供应商模型）。含能力矩阵与价格，供客户端展示与切换。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `modelType`（按类型过滤，可选） |
| Request | 无请求体 |
| Response | `ModelList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/agents/{id}/model-configs`

| 项 | 内容 |
| --- | --- |
| 功能 | Agent 模型绑定列表 |
| 说明 | 返回 CHAT/EMBEDDING/SUMMARY/MEMORY_EXTRACT/ASR/TTS 各用途的绑定与凭证模式。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ModelConfigList` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1003`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### PATCH `/api/v1/agents/{id}/model-configs/{purpose}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新指定用途的模型绑定 |
| 说明 | CHAT 用途请用 PATCH /agents/{id}/model（会做能力校验）。本接口用于辅助用途（EMBEDDING / SUMMARY / MEMORY_EXTRACT / ASR / TTS）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID）；`purpose`（用途） |
| Query 参数 | 无 |
| Request | `ModelSwitchRequest` |
| Response | `ModelConfigDto` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1604`, `1601`, `1001`, `1003`, `1002` |
| 幂等要求 | 幂等：按 (agentId, purpose) upsert，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 20. API Key 管理

### GET `/api/v1/api-keys`

| 项 | 内容 |
| --- | --- |
| 功能 | API Key 列表 |
| 说明 | **永不返回明文**，只返回 masked（如 sk-***abcd）与状态。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ApiKeyList` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/api-keys`

| 项 | 内容 |
| --- | --- |
| 功能 | 添加 API Key |
| 说明 | 格式预校验 → AES-GCM 加密（主密钥来自环境变量 AES_MASTER_KEY，不落库）→ 存 cipher_text + key_last4，status=UNVERIFIED。**明文只在内存中出现一次**；审计只记 key_hint。套餐不含 BYOK 时返回 1612。**baseUrl 非空**时按「自定义 OpenAI 兼容服务」保存（供应商 custom-byok），provider 可省略；此后用户自建模型的调用都走这个地址与这把钥匙（D-168）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ApiKeyCreateRequest` |
| Response | `ApiKeyDto` |
| 成功状态码 | 201 |
| 错误码 | `1612`, `1608`, `1610`, `1001`, `1003`, `1002` |
| 幂等要求 | 同 provider 下 key 指纹唯一（1608） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### DELETE `/api/v1/api-keys/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 删除 API Key |
| 说明 | 软删 + 把所有引用该 key 的 agent_model_config 置为不可用 + 提示用户切换模型（FR-MODEL-07）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1609`, `1003`, `1002` |
| 幂等要求 | 幂等：已删除再删返回成功 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/api-keys/{id}/test`

| 项 | 内容 |
| --- | --- |
| 功能 | 测试 API Key 连通性 |
| 说明 | 解密 → 发最小请求（1 token，非流式，10s 超时）。成功 → VERIFIED；401/403 → INVALID（1601）；402/429 → 1602；**网络/超时 → 1603 且不改 status**（可重试）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ApiKeyTestResult` |
| 成功状态码 | 200 |
| 错误码 | `1609`, `1601`, `1602`, `1603`, `1611`, `1003`, `1002` |
| 幂等要求 | 无副作用地重复测试（只改 status 与 verified_at） |
| 分页 | 无（不分页） |
| 限流 | 20 次/小时/管理员 |

## 21. 模型切换

### PATCH `/api/v1/agents/{id}/model`

| 项 | 内容 |
| --- | --- |
| 功能 | 切换 Agent 对话模型 |
| 说明 | 校验模型可用性与能力（会话含图片但模型无视觉 → 1605；模型不可用 → 1604），BYOK 模式需校验 user_api_key 归属与状态。**下一条消息生效**，不重算历史（历史内容不变，变的只有后续请求的预算与注入策略）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `ModelSwitchRequest` |
| Response | `ModelSwitchResponse` |
| 成功状态码 | 200 |
| 错误码 | `1202`, `1203`, `1604`, `1605`, `1601`, `1609`, `1001`, `1003`, `1002` |
| 幂等要求 | 设置目标状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

## 22. 额度

### GET `/api/v1/quota`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的额度 |
| 说明 | 返回 TOKEN / STORAGE 两类账户。availableAmount = totalGranted - usedAmount - reservedAmount。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `QuotaSummaryDto` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1701` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/quota/transactions`

| 项 | 内容 |
| --- | --- |
| 功能 | 额度流水 |
| 说明 | 游标分页倒序。**不返回管理员备注原文**（仅给 remark 的脱敏版）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `quotaType`（按类型过滤，可选）；`cursor`（上一页返回的 nextCursor；首页不传，可选）；`limit`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `QuotaTransactionList` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1701` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；返回 `items` / `nextCursor` / `hasMore`，**不返回总数** |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/admin/quota/accounts`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台额度账户列表 |
| 说明 | 按用户/套餐/余额区间筛选。含 reserved 与 used 便于对账。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:read` |
| Path 参数 | 无 |
| Query 参数 | `userId`（按用户过滤，可选）；`quotaType`（按类型过滤，可选）；`lowBalance`（只看余额低于阈值的，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfAdminQuotaAccountDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/quota/transactions`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台额度流水 |
| 说明 | 可按用户、时间区间、流水类型筛选；用于对账。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:read` |
| Path 参数 | 无 |
| Query 参数 | `userId`（按用户过滤，可选）；`txType`（按流水类型过滤，可选）；`from`（开始日期（含），可选）；`to`（结束日期（含），可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfQuotaTransactionDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/quota/rules`

| 项 | 内容 |
| --- | --- |
| 功能 | 额度与计费规则 |
| 说明 | 返回 billing_rule 与 credit_rule 全量配置。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `QuotaRuleList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### PUT `/api/v1/admin/quota/rules`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新计费/赠送规则 |
| 说明 | 按 code upsert。变更写 audit_log 并记录 reason。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `QuotaRuleUpsertRequest` |
| Response | `QuotaRuleList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `2012`, `1001` |
| 幂等要求 | 按 code upsert（幂等） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/quota/anomalies`

| 项 | 内容 |
| --- | --- |
| 功能 | 额度异常记录 |
| 说明 | 列出负余额、超发、结算差异超过阈值的账户与流水，供财务核查。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfQuotaAnomalyDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 23. 资源使用

### GET `/api/v1/usage/summary`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的用量汇总 |
| 说明 | 按日聚合 model_usage（token、成本、调用次数、失败率）。**不返回消息内容**，只给计量。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `from`（开始日期（含），默认 30 天前，可选）；`to`（结束日期（含），默认今天，可选） |
| Request | 无请求体 |
| Response | `UsageSummaryDto` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1001` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### GET `/api/v1/usage/by-model`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的用量（按模型） |
| 说明 | 按模型聚合，倒序。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `from`（开始日期，可选）；`to`（结束日期，可选） |
| Request | 无请求体 |
| Response | `UsageByModelList` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1001` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### GET `/api/v1/admin/model-usage`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台用量统计（按模型/按日） |
| 说明 | 聚合 model_usage。**仅计量与成本，无任何内容字段**。 |
| 认证 | 管理员 JWT |
| 权限 | `model:read` |
| Path 参数 | 无 |
| Query 参数 | `from`（开始日期，可选）；`to`（结束日期，可选）；`modelCode`（按模型过滤，可选）；`groupBy`（聚合维度，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfUsageAggregateDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1001` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 24. 订阅

### GET `/api/v1/plans`

| 项 | 内容 |
| --- | --- |
| 功能 | 套餐列表 |
| 说明 | 公开接口（无需登录），供落地页与 App 内套餐页使用。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `PlanList` |
| 成功状态码 | 200 |
| 错误码 | `1005` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/subscription`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的订阅 |
| 说明 | 含当前周期、自动续费状态与生效权益（entitlement）。无订阅时 data 为 null。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SubscriptionDto` |
| 成功状态码 | 200 |
| 错误码 | `1002`, `1705` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/subscription/change`

| 项 | 内容 |
| --- | --- |
| 功能 | 变更订阅 |
| 说明 | 升级即时生效并按比例折算；降级在周期末生效。**支付未接入前该接口只记录意向**（V1 由后台人工处理）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `SubscriptionChangeRequest` |
| Response | `SubscriptionDto` |
| 成功状态码 | 200 |
| 错误码 | `1704`, `1706`, `1001`, `1002`, `1011`, `1012` |
| 幂等要求 | Idempotency-Key 必填（Redis 1h）：变更订阅会真实扣费/折算，重复提交不得产生两笔 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/subscription/cancel`

| 项 | 内容 |
| --- | --- |
| 功能 | 取消自动续费 |
| 说明 | 当前周期结束前仍可用，到期后 status=EXPIRED。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SubscriptionDto` |
| 成功状态码 | 200 |
| 错误码 | `1705`, `1706`, `1002` |
| 幂等要求 | 重复取消返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/subscription/orders`

| 项 | 内容 |
| --- | --- |
| 功能 | 创建支付订单 |
| 说明 | 按套餐价生成微信/支付宝支付订单（金额由服务端计算，客户端不能传金额）。返回 payPayload（微信 code_url / 支付宝 qr_code）供前端出示二维码。渠道未配置或上游下单失败一律返回 1709，**绝不伪造已支付**。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `PaymentCreateRequest` |
| Response | `PaymentOrderDto` |
| 成功状态码 | 200 |
| 错误码 | `1704`, `1709`, `1001`, `1002`, `1011`, `1012` |
| 幂等要求 | Idempotency-Key 必填（唯一索引 (tenant_id,user_id,idempotency_key)，24h 内重复返回同一单） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/subscription/orders`

| 项 | 内容 |
| --- | --- |
| 功能 | 我的支付订单 |
| 说明 | 倒序分页。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfPaymentOrderDto` |
| 成功状态码 | 200 |
| 错误码 | `1001`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/subscription/orders/{orderNo}`

| 项 | 内容 |
| --- | --- |
| 功能 | 支付订单详情 |
| 说明 | 含订单状态与支付参数。不存在或不属于当前用户返回 1710。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | `orderNo`（商户订单号） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `PaymentOrderDto` |
| 成功状态码 | 200 |
| 错误码 | `1710`, `1001`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/payments/notify/wechat`

| 项 | 内容 |
| --- | --- |
| 功能 | 微信支付回调 |
| 说明 | 渠道服务器回调，验签 + AES-GCM 解密后激活订阅。成功返回 {"code":"SUCCESS"}；失败非 2xx 触发渠道重试。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1005` |
| 幂等要求 | 非幂等（重复调用会重复生效，客户端须自行防抖） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/payments/notify/alipay`

| 项 | 内容 |
| --- | --- |
| 功能 | 支付宝回调 |
| 说明 | 渠道服务器回调，RSA2 验签后激活订阅。成功返回文本 success；失败返回 failure。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1005` |
| 幂等要求 | 非幂等（重复调用会重复生效，客户端须自行防抖） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/admin/payments/orders`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台支付订单列表 |
| 说明 | 按渠道/状态/单号筛选，用于资金排障。只读，后台不可改订单状态。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:read` |
| Path 参数 | 无 |
| Query 参数 | `channel`（按渠道过滤，可选）；`status`（按状态过滤，可选）；`orderNo`（按订单号模糊过滤，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfAdminPaymentOrderDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/payments/orders/{orderNo}`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台支付订单详情 |
| 说明 | 不存在返回 1710。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:read` |
| Path 参数 | `orderNo`（商户订单号） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminPaymentOrderDto` |
| 成功状态码 | 200 |
| 错误码 | `1710`, `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/subscription-plans`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台套餐列表 |
| 说明 | 含上下架状态与排序。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminPlanList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/subscription-plans`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建套餐 |
| 说明 | code 全局唯一且创建后不可改。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `PlanUpsertRequest` |
| Response | `AdminPlanDto` |
| 成功状态码 | 201 |
| 错误码 | `2001`, `2002`, `1006`, `1001`, `2012` |
| 幂等要求 | code 唯一索引 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### PATCH `/api/v1/admin/subscription-plans/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新套餐 |
| 说明 | 已下架套餐不可再被新订阅；已在用的用户不受影响（保留原价与原额度）。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `PlanUpsertRequest` |
| Response | `AdminPlanDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1004`, `1001`, `2012` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/subscriptions`

| 项 | 内容 |
| --- | --- |
| 功能 | 后台订阅用户列表 |
| 说明 | 按套餐/状态/到期时间筛选。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:read` |
| Path 参数 | 无 |
| Query 参数 | `planCode`（按套餐过滤，可选）；`status`（按状态过滤，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfSubscriptionDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/subscriptions/expiring`

| 项 | 内容 |
| --- | --- |
| 功能 | 即将到期订阅 |
| 说明 | 默认未来 7 天内到期且 autoRenew=false 的订阅。 |
| 认证 | 管理员 JWT |
| 权限 | `subscription:read` |
| Path 参数 | 无 |
| Query 参数 | `days`（未来多少天内（默认 7），可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfSubscriptionDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 25. 管理员认证

### POST `/api/v1/admin/auth/login`

| 项 | 内容 |
| --- | --- |
| 功能 | 管理员登录 |
| 说明 | 校验 admin_account + TOTP（若启用）→ 签发 **aud=ADMIN 的 JWT（独立密钥 jwt.admin.secret）**。端用户 token 无法用于本域。失败 5 次锁定 15 分钟。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AdminLoginRequest` |
| Response | `AdminLoginResponse` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2003`, `2004`, `2005`, `1005`, `1001` |
| 幂等要求 | 非幂等：每次成功登录新建一条管理员会话 |
| 分页 | 无（不分页） |
| 限流 | 5 次/分钟/IP；连续失败 5 次锁定 15 分钟 |

### POST `/api/v1/admin/auth/refresh`

| 项 | 内容 |
| --- | --- |
| 功能 | 管理员刷新令牌 |
| 说明 | 轮换 refresh token；后台会话有效期 8 小时（短于端用户）。 |
| 认证 | 无 |
| 权限 | 公开接口（无需登录） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `RefreshRequest` |
| Response | `TokenPair` |
| 成功状态码 | 200 |
| 错误码 | `1106`, `1107`, `2001`, `1005` |
| 幂等要求 | refresh token 一次性消费：重放返回 1107 并吊销该管理员会话 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/用户 |

### POST `/api/v1/admin/auth/logout`

| 项 | 内容 |
| --- | --- |
| 功能 | 管理员登出 |
| 说明 | 吊销当前后台会话。 |
| 认证 | 管理员 JWT |
| 权限 | 需管理员身份（`admin` audience） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `2001` |
| 幂等要求 | 幂等：已吊销时返回成功 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/me`

| 项 | 内容 |
| --- | --- |
| 功能 | 当前管理员信息 |
| 说明 | 返回角色与**全部权限码**，前端据此做按钮级守卫（`v-permission`）。 |
| 认证 | 管理员 JWT |
| 权限 | 需管理员身份（`admin` audience） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminMeDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### PUT `/api/v1/admin/me/password`

| 项 | 内容 |
| --- | --- |
| 功能 | 修改管理员密码 |
| 说明 | 需旧密码 + TOTP（若启用）。密码策略更严：≥12 位且含大小写、数字、符号中的三类。 |
| 认证 | 管理员 JWT |
| 权限 | 需管理员身份（`admin` audience） |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AdminPasswordChangeRequest` |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `1907`, `1102`, `2004`, `2005`, `2001`, `1005` |
| 幂等要求 | 重复提交同一请求会因旧密码已失效返回 1907 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/admins`

| 项 | 内容 |
| --- | --- |
| 功能 | 管理员账号列表 |
| 说明 | 含角色、状态、最后登录。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfAdminAccountDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/admins`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建管理员账号 |
| 说明 | **必须指定角色**；初始密码通过邮件发送（不在此接口返回）。**邮件通道未接入时 sendInvite=true 报 2014**（改用 sendInvite=false 建号后再调『重置初始口令』接口）。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AdminCreateRequest` |
| Response | `AdminAccountDto` |
| 成功状态码 | 201 |
| 错误码 | `2001`, `2002`, `1006`, `1001`, `2012`, `2014` |
| 幂等要求 | 非幂等：username 唯一索引兜底，重复提交返回 1006 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### PATCH `/api/v1/admin/admins/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新管理员账号 |
| 说明 | 可改角色/启停。**禁止自我停用或自我降权**（2006）；**禁止删除最后一个 SUPER_ADMIN**（2007）。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AdminUpdateRequest` |
| Response | `AdminAccountDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `2006`, `2007`, `1004`, `2012` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### POST `/api/v1/admin/admins/{id}/reset-password`

| 项 | 内容 |
| --- | --- |
| 功能 | 重置管理员初始口令 |
| 说明 | 超级管理员为下属生成一次性初始口令并**在响应中返回**（仅此端点；新建接口仍不返回）。重置后该管理员全部会话被吊销。需 reason 进审计。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AdminPasswordResetRequest` |
| Response | `AdminPasswordResetResponse` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1004`, `2012` |
| 幂等要求 | 非幂等（重复调用会重复生效，客户端须自行防抖） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/roles`

| 项 | 内容 |
| --- | --- |
| 功能 | 角色列表 |
| 说明 | 含每个角色的权限码集合。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfRoleDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/permissions`

| 项 | 内容 |
| --- | --- |
| 功能 | 权限码字典 |
| 说明 | 返回全部 21 个权限码及其所属模块与动作，供角色编辑页渲染。 |
| 认证 | 管理员 JWT |
| 权限 | `admin:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfPermissionDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 26. 用户管理

### GET `/api/v1/admin/users`

| 项 | 内容 |
| --- | --- |
| 功能 | 用户列表 |
| 说明 | 服务端分页（后台允许 COUNT，需配合索引）。**仅返回元数据：无聊天内容、无记忆内容**（C7/D-011）。邮箱与 IP 按权限脱敏。 |
| 认证 | 管理员 JWT |
| 权限 | `user:read` |
| Path 参数 | 无 |
| Query 参数 | `keyword`（按邮箱/昵称模糊搜索，可选）；`status`（按状态过滤，可选）；`planCode`（按套餐过滤，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `AdminUserList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1001` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/users/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 用户详情 |
| 说明 | 用户 + 订阅 + 额度 + 设备数 + Agent 数 + 最近错误码统计。**无任何正文**。 |
| 认证 | 管理员 JWT |
| 权限 | `user:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminUserDto` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2001`, `2002`, `1004` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### PATCH `/api/v1/admin/users/{id}/status`

| 项 | 内容 |
| --- | --- |
| 功能 | 封禁/解封用户 |
| 说明 | **封禁必须同时吊销 token**（revokeSessions=true 时立即生效，否则最长 15 分钟仍可访问）。reason 必填并进审计。 |
| 认证 | 管理员 JWT |
| 权限 | `user:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `UserStatusUpdateRequest` |
| Response | `AdminUserDto` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2011`, `2012`, `2001`, `2002`, `1004` |
| 幂等要求 | 设置目标状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/users/{id}/devices`

| 项 | 内容 |
| --- | --- |
| 功能 | 用户设备列表 |
| 说明 | 含最近 IP（脱敏）与吊销状态。 |
| 认证 | 管理员 JWT |
| 权限 | `user:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminDeviceList` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2001`, `2002`, `1004` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### DELETE `/api/v1/admin/users/{id}/devices/{did}`

| 项 | 内容 |
| --- | --- |
| 功能 | 强制解绑设备 |
| 说明 | 吊销该设备全部会话并清 push token。 |
| 认证 | 管理员 JWT |
| 权限 | `user:write` |
| Path 参数 | `id`（资源 ID）；`did`（设备记录 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | 无 data |
| 成功状态码 | 200 |
| 错误码 | `2010`, `1112`, `2001`, `2002`, `1004` |
| 幂等要求 | 幂等：已解绑再解绑返回成功 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/users/{id}/quota`

| 项 | 内容 |
| --- | --- |
| 功能 | 用户额度详情 |
| 说明 | 返回全部额度账户与最近 20 条流水。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `QuotaSummaryDto` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2001`, `2002`, `1004` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/users/{id}/quota/adjust`

| 项 | 内容 |
| --- | --- |
| 功能 | 调整用户额度 |
| 说明 | 单事务：写 quota_transaction(ADMIN_ADJUST) → 更新 quota_account → 写 audit_log（含 before/after）。**reason 必填 ≥5 字**。amount 不可为 0（1708）。 |
| 认证 | 管理员 JWT |
| 权限 | `quota:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `QuotaAdjustRequest` |
| Response | `QuotaAdjustResponse` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2012`, `1708`, `1701`, `2001`, `2002`, `1011`, `1012` |
| 幂等要求 | **Idempotency-Key 必填**（Redis 1h），防重复点击导致重复发放 |
| 分页 | 无（不分页） |
| 限流 | 30 次/小时/管理员 |

### GET `/api/v1/admin/users/{id}/usage`

| 项 | 内容 |
| --- | --- |
| 功能 | 用户用量统计 |
| 说明 | 按日聚合该用户的 model_usage。 |
| 认证 | 管理员 JWT |
| 权限 | `user:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | `from`（开始日期，可选）；`to`（结束日期，可选） |
| Request | 无请求体 |
| Response | `UsageSummaryDto` |
| 成功状态码 | 200 |
| 错误码 | `2010`, `2001`, `2002`, `1001` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

## 27. 模型管理后台

### GET `/api/v1/admin/model-providers`

| 项 | 内容 |
| --- | --- |
| 功能 | 供应商列表 |
| 说明 | **不返回任何密钥字段**（密钥走环境变量，见 §4.2）。 |
| 认证 | 管理员 JWT |
| 权限 | `model:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ProviderList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/model-providers`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建供应商 |
| 说明 | code 唯一且创建后不可改。 |
| 认证 | 管理员 JWT |
| 权限 | `model:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ProviderUpsertRequest` |
| Response | `ProviderDto` |
| 成功状态码 | 201 |
| 错误码 | `2001`, `2002`, `1006`, `1001`, `2012` |
| 幂等要求 | code 唯一索引 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### PATCH `/api/v1/admin/model-providers/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新供应商 |
| 说明 | 可改 baseUrl/超时/重试/启停。改 baseUrl 后建议立即跑一次连通性测试。 |
| 认证 | 管理员 JWT |
| 权限 | `model:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `ProviderUpsertRequest` |
| Response | `ProviderDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1610`, `1001`, `2012` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/models`

| 项 | 内容 |
| --- | --- |
| 功能 | 模型列表 |
| 说明 | 含价格、能力矩阵、上下架状态。 |
| 认证 | 管理员 JWT |
| 权限 | `model:read` |
| Path 参数 | 无 |
| Query 参数 | `providerCode`（按供应商过滤，可选）；`modelType`（按类型过滤，可选）；`status`（按状态过滤，可选） |
| Request | 无请求体 |
| Response | `AdminModelList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/models/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 模型详情 |
| 说明 | 按 id 取单个模型（含价格、能力矩阵、上下架状态）。 |
| 认证 | 管理员 JWT |
| 权限 | `model:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AdminModelDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1004` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/models`

| 项 | 内容 |
| --- | --- |
| 功能 | 新建模型 |
| 说明 | code 唯一且创建后不可改；能力矩阵随请求全量写入 model_capability。 |
| 认证 | 管理员 JWT |
| 权限 | `model:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AdminModelUpsertRequest` |
| Response | `AdminModelDto` |
| 成功状态码 | 201 |
| 错误码 | `2001`, `2002`, `1610`, `1006`, `1001`, `2012` |
| 幂等要求 | code 唯一索引 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### PATCH `/api/v1/admin/models/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新模型 |
| 说明 | 改价格只影响后续计量，不回算历史 model_usage。 |
| 认证 | 管理员 JWT |
| 权限 | `model:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `AdminModelUpsertRequest` |
| Response | `AdminModelDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1004`, `1001`, `2012` |
| 幂等要求 | 幂等：部分字段覆盖，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### POST `/api/v1/admin/models/{id}/test`

| 项 | 内容 |
| --- | --- |
| 功能 | 模型连通性测试 |
| 说明 | 发起最小真实请求（默认 prompt='ping'）。返回耗时、HTTP 状态、归一化结果与**脱敏后的原始错误**（折叠展示，不含密钥）。 |
| 认证 | 管理员 JWT |
| 权限 | `model:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `ModelTestRequest` |
| Response | `ModelTestResult` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `1004`, `1601`, `1602`, `1603`, `1607`, `1611`, `1005` |
| 幂等要求 | 非幂等：每次都真实调用一次上游（消耗供应商额度），客户端须防抖 |
| 分页 | 无（不分页） |
| 限流 | 20 次/小时/管理员 |

### GET `/api/v1/admin/model-failures`

| 项 | 内容 |
| --- | --- |
| 功能 | 调用失败记录 |
| 说明 | 来自 model_usage 中 status=FAILED 的记录。**不含 prompt 与回复内容**。 |
| 认证 | 管理员 JWT |
| 权限 | `model:read` |
| Path 参数 | 无 |
| Query 参数 | `modelCode`（按模型过滤，可选）；`errorCode`（按错误码过滤，可选）；`from`（开始时间，可选）；`to`（结束时间，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `ModelFailureList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 28. 系统配置

### GET `/api/v1/admin/dashboard/overview`

| 项 | 内容 |
| --- | --- |
| 功能 | 数据总览 |
| 说明 | 首页指标卡：用户数、今日活跃、Agent 数、今日消息数、今日 token、错误率、失败任务数、待执行注销数。 |
| 认证 | 管理员 JWT |
| 权限 | `dashboard:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `DashboardOverviewDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/dashboard/health`

| 项 | 内容 |
| --- | --- |
| 功能 | 系统运行状态 |
| 说明 | 探测 postgres / redis / object-storage / model-gateway 四类依赖。 |
| 认证 | 管理员 JWT |
| 权限 | `system:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `HealthDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/system-config`

| 项 | 内容 |
| --- | --- |
| 功能 | 系统配置列表 |
| 说明 | 按 group 分组返回。**is_secret=true 的值永远返回 '***'**。 |
| 认证 | 管理员 JWT |
| 权限 | `config:read` |
| Path 参数 | 无 |
| Query 参数 | `groupName`（按分组过滤，可选） |
| Request | 无请求体 |
| Response | `ConfigList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### PUT `/api/v1/admin/system-config`

| 项 | 内容 |
| --- | --- |
| 功能 | 批量更新配置 |
| 说明 | 只允许改 editable=true 的项（2008）。类型必须匹配 value_type（2009）。每次变更写 system_config_history（含 reason 与 requestId）并刷新缓存。 |
| 认证 | 管理员 JWT |
| 权限 | `config:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `ConfigUpdateRequest` |
| Response | `ConfigList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `2008`, `2009`, `2012`, `1001` |
| 幂等要求 | 按 configKey 覆盖（幂等） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/system-config/history`

| 项 | 内容 |
| --- | --- |
| 功能 | 配置变更历史 |
| 说明 | 服务端分页倒序，可按 configKey 过滤。 |
| 认证 | 管理员 JWT |
| 权限 | `config:read` |
| Path 参数 | 无 |
| Query 参数 | `configKey`（按配置键过滤，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `ConfigHistoryList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/security-policy`

| 项 | 内容 |
| --- | --- |
| 功能 | 安全策略 |
| 说明 | 聚合 system_config.security.* 若干键，便于一屏编辑。 |
| 认证 | 管理员 JWT |
| 权限 | `config:read` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `SecurityPolicyDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### PUT `/api/v1/admin/security-policy`

| 项 | 内容 |
| --- | --- |
| 功能 | 更新安全策略 |
| 说明 | 改 token TTL / 锁定阈值 / IP 白名单。**改动立即生效**（配置缓存刷新）。 |
| 认证 | 管理员 JWT |
| 权限 | `config:write` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `SecurityPolicyUpdateRequest` |
| Response | `SecurityPolicyDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002`, `2009`, `2012`, `1001` |
| 幂等要求 | 幂等：全量覆盖语义，同一请求体重复提交结果一致 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

## 29. 异步任务

### GET `/api/v1/admin/jobs`

| 项 | 内容 |
| --- | --- |
| 功能 | 任务列表 |
| 说明 | 按类型/状态/用户/时间筛选。**payload 只给键名，不给值**；错误信息已脱敏。 |
| 认证 | 管理员 JWT |
| 权限 | `job:read` |
| Path 参数 | 无 |
| Query 参数 | `jobType`（按类型过滤，可选）；`status`（按状态过滤，可选）；`userId`（按用户过滤，可选）；`from`（创建时间起，可选）；`to`（创建时间止，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `JobList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/jobs/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 任务详情 |
| 说明 | 含各次执行日志（job_execution_log）。**不返回堆栈原文**，只给 stackDigest。 |
| 认证 | 管理员 JWT |
| 权限 | `job:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `JobDetailDto` |
| 成功状态码 | 200 |
| 错误码 | `1901`, `2001`, `2002`, `1004` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/jobs/{id}/retry`

| 项 | 内容 |
| --- | --- |
| 功能 | 重试任务 |
| 说明 | 仅 FAILED/DEAD 可重试（1902）；attempts 重置为 0 并重新入队。 |
| 认证 | 管理员 JWT |
| 权限 | `job:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `JobRetryRequest` |
| Response | `JobDto` |
| 成功状态码 | 200 |
| 错误码 | `1901`, `1902`, `1903`, `2001`, `2002`, `2012` |
| 幂等要求 | 重试会新增一次执行记录，不幂等（按钮需二次确认） |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

### GET `/api/v1/admin/knowledge/jobs`

| 项 | 内容 |
| --- | --- |
| 功能 | 文档处理任务 |
| 说明 | 知识库解析/向量化任务视图（async_job 中 DOC_PARSE / DOC_EMBED 的子集）。 |
| 认证 | 管理员 JWT |
| 权限 | `content:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `JobList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/knowledge/storage`

| 项 | 内容 |
| --- | --- |
| 功能 | 知识库存储统计 |
| 说明 | 按空间聚合文档数、切片数、占用字节。**不含文档正文**。 |
| 认证 | 管理员 JWT |
| 权限 | `content:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfKnowledgeStorageDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/cleanup-tasks`

| 项 | 内容 |
| --- | --- |
| 功能 | 媒体清理任务 |
| 说明 | media_cleanup_task 列表，含 before_count / after_count（SQ-07）。 |
| 认证 | 管理员 JWT |
| 权限 | `content:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `OffsetPageOfCleanupTaskDto` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

## 30. 审计日志

### GET `/api/v1/admin/audit-logs`

| 项 | 内容 |
| --- | --- |
| 功能 | 审计日志列表 |
| 说明 | 按操作者/动作/资源/时间筛选。**detail 字段按白名单裁剪后返回**，任何情况下不得含聊天、记忆、文档正文（C7/D-011）。 |
| 认证 | 管理员 JWT |
| 权限 | `audit:read` |
| Path 参数 | 无 |
| Query 参数 | `actorType`（按操作者类型过滤，可选）；`actorId`（按操作者 ID 过滤，可选）；`action`（按动作过滤，如 QUOTA_ADJUST，可选）；`resourceType`（按资源类型过滤，可选）；`from`（时间起，可选）；`to`（时间止，可选）；`page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `AuditLogList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### GET `/api/v1/admin/audit-logs/{id}`

| 项 | 内容 |
| --- | --- |
| 功能 | 审计详情 |
| 说明 | 返回完整 detail（已脱敏）与 UA。 |
| 认证 | 管理员 JWT |
| 权限 | `audit:read` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AuditLogDetailDto` |
| 成功状态码 | 200 |
| 错误码 | `1004`, `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 300 次/分钟/管理员 |

## 31. 数据删除

### POST `/api/v1/account/deletion-request`

| 项 | 内容 |
| --- | --- |
| 功能 | 提交账号注销申请 |
| 说明 | 校验密码 → 写 data_deletion_request(scope=ACCOUNT, status=COOLING, execute_at=now()+7d) → app_user.status=PENDING_DELETION → 吊销全部会话。**7 天冷静期内可撤销**。到期由每日 DeletionSweepJob 执行：业务数据物理删除，三张事实表脱敏保留 3 年（D-041）。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | `AccountDeletionRequest` |
| Response | `AccountDeletionResponse` |
| 成功状态码 | 202 |
| 错误码 | `1907`, `1906`, `1102`, `1001`, `1002` |
| 幂等要求 | 已有 COOLING 申请时返回 1906（不重复创建） |
| 分页 | 无（不分页） |
| 限流 | 5 次/小时/用户 |

### GET `/api/v1/account/deletion-request`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询注销申请状态 |
| 说明 | PENDING_DELETION 状态下仍可调用（1103 例外），用于展示冷静期剩余时间。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AccountDeletionResponse` |
| 成功状态码 | 200 |
| 错误码 | `1904`, `1004`, `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### POST `/api/v1/account/deletion-request/cancel`

| 项 | 内容 |
| --- | --- |
| 功能 | 撤销注销申请 |
| 说明 | 仅在 COOLING 阶段可撤销（1905 表示已开始执行，不可逆）。撤销后 data_deletion_request.status=CANCELLED，app_user.status=ACTIVE。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `AccountDeletionResponse` |
| 成功状态码 | 200 |
| 错误码 | `1904`, `1905`, `1002` |
| 幂等要求 | 已撤销再撤销返回当前状态（幂等） |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### POST `/api/v1/account/export-request`

| 项 | 内容 |
| --- | --- |
| 功能 | 发起数据导出 |
| 说明 | 异步生成用户数据导出包（资料/设置/Agent/记忆/会话与消息/知识文档清单/媒体清单），写入对象存储后由 GET 提供预签名下载链接。包内**不含密码哈希与 TOTP 密钥**，也不含其它用户数据；媒体与知识文档只导出元信息清单。产物保留 7 天。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ExportRequestView` |
| 成功状态码 | 202 |
| 错误码 | `1002`, `1001` |
| 幂等要求 | 已有进行中（PROCESSING）的导出任务时返回该任务，不重复创建 |
| 分页 | 无（不分页） |
| 限流 | 120 次/分钟/用户 |

### GET `/api/v1/account/export-request`

| 项 | 内容 |
| --- | --- |
| 功能 | 查询数据导出状态 |
| 说明 | 返回最近一次导出的状态；从未发起过时 data 为 null。status=READY 时带 downloadUrl（每次现签、有效期 10 分钟）；超过保留期（7 天）回 status=EXPIRED 且无下载链接。 |
| 认证 | 端用户 JWT |
| 权限 | 资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004` |
| Path 参数 | 无 |
| Query 参数 | 无 |
| Request | 无请求体 |
| Response | `ExportRequestView` |
| 成功状态码 | 200 |
| 错误码 | `1002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 无（不分页） |
| 限流 | 600 次/分钟/用户 |

### GET `/api/v1/admin/deletion-requests`

| 项 | 内容 |
| --- | --- |
| 功能 | 注销申请列表 |
| 说明 | 按状态筛选，含分步执行进度（stepStatus）。**用户邮箱脱敏**。 |
| 认证 | 管理员 JWT |
| 权限 | `deletion:read` |
| Path 参数 | 无 |
| Query 参数 | `page`（页码，从 1 起，默认 1，可选）；`size`（每页条数，默认 20，上限 100，可选） |
| Request | 无请求体 |
| Response | `DeletionRequestList` |
| 成功状态码 | 200 |
| 错误码 | `2001`, `2002` |
| 幂等要求 | 天然幂等（只读） |
| 分页 | 服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；返回 `items` / `total` / `page` / `size` |
| 限流 | 300 次/分钟/管理员 |

### POST `/api/v1/admin/deletion-requests/{id}/execute`

| 项 | 内容 |
| --- | --- |
| 功能 | 立即执行注销 |
| 说明 | 跳过冷静期强制执行（仅 SUPER_ADMIN）。执行前二次确认 + reason。执行内容见 database/scripts/anonymize_and_purge_account.sql。 |
| 认证 | 管理员 JWT |
| 权限 | `deletion:write` |
| Path 参数 | `id`（资源 ID） |
| Query 参数 | 无 |
| Request | `DeletionExecuteRequest` |
| Response | `DeletionRequestDto` |
| 成功状态码 | 202 |
| 错误码 | `1904`, `1905`, `2012`, `2001`, `2002`, `2006` |
| 幂等要求 | 已有 RUNNING/SUCCEEDED 时返回 1905 |
| 分页 | 无（不分页） |
| 限流 | 60 次/分钟/管理员 |

---

## 32. 数据模型

> 字段与 `docs/03-database/DATA_DICTIONARY.md` 对齐，但**不等于表结构**：Entity 不出 controller，这里只暴露必要字段（AGENTS §6）。

### UserStatus

用户状态（app_user.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 正常 |
| `LOCKED` | 锁定（连续登录失败） |
| `DISABLED` | 已封禁 |
| `PENDING_DELETION` | 注销冷静期中 |

### ThemeMode

主题模式（user_setting.theme_mode）

| 取值 | 含义 |
| --- | --- |
| `SYSTEM` | 跟随系统 |
| `LIGHT` | 浅色 |
| `DARK` | 深色 |

### PartType

消息分段类型（message_part.part_type）

| 取值 | 含义 |
| --- | --- |
| `TEXT` | 文本 |
| `IMAGE` | 图片 |
| `AUDIO` | 音频 |
| `FILE` | 文件 |
| `CITATION` | 引用片段 |

### ContentFormat

正文格式（message.content_format）

| 取值 | 含义 |
| --- | --- |
| `MARKDOWN` | Markdown |
| `PLAIN` | 纯文本 |

### ModelType

模型类型（model_definition.model_type）

| 取值 | 含义 |
| --- | --- |
| `CHAT` | 对话 |
| `EMBEDDING` | 向量化 |
| `ASR` | 语音识别 |
| `TTS` | 语音合成 |
| `IMAGE` | 图像理解 |

### CapabilityLevel

能力支持程度（model_capability.level）

| 取值 | 含义 |
| --- | --- |
| `FULL` | 完全支持 |
| `PARTIAL` | 部分支持 |
| `NONE` | 不支持 |

### ApiKeyStatus

用户 API Key 状态（user_api_key.status）

| 取值 | 含义 |
| --- | --- |
| `UNVERIFIED` | 未验证 |
| `VERIFIED` | 已验证 |
| `INVALID` | 已失效 |

### BillingCycle

计费周期（subscription.billing_cycle）

| 取值 | 含义 |
| --- | --- |
| `MONTHLY` | 按月 |
| `YEARLY` | 按年 |

### ProviderProtocol

供应商协议（model_provider.protocol）

| 取值 | 含义 |
| --- | --- |
| `OPENAI` | OpenAI 兼容 |
| `ANTHROPIC` | Anthropic |
| `GEMINI` | Gemini |
| `CUSTOM` | 自定义 |

### AuthType

上游鉴权方式（model_provider.auth_type）

| 取值 | 含义 |
| --- | --- |
| `BEARER` | Authorization: Bearer |
| `HEADER` | 自定义 Header |
| `QUERY` | 查询参数 |

### ProviderStatus

供应商状态（model_provider.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 启用 |
| `DISABLED` | 停用 |

### ModelStatus

模型状态（model_definition.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 上架 |
| `DISABLED` | 下架 |
| `DEPRECATED` | 已废弃 |

### SpaceStatus

知识空间状态（knowledge_space.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 可用 |
| `DISABLED` | 停用 |

### DeletionTaskStatus

记忆删除任务状态（memory_deletion_task.status）

| 取值 | 含义 |
| --- | --- |
| `PENDING` | 待执行 |
| `RUNNING` | 执行中 |
| `SUCCEEDED` | 成功 |
| `FAILED` | 失败 |
| `CANCELLED` | 已取消 |

### DeletionTaskScope

记忆删除粒度（memory_deletion_task.scope_type）

| 取值 | 含义 |
| --- | --- |
| `SINGLE_MEMORY` | 单条记忆 |
| `MESSAGE_RANGE` | 消息区间 |
| `FULL_ACCOUNT` | 整个账号 |

### AnalysisType

图片分析类型（media_analysis.analysis_type）

| 取值 | 含义 |
| --- | --- |
| `DESCRIBE` | 描述画面 |
| `OCR` | 文字识别 |
| `QA` | 按提问回答 |

### SpeechStatus

语音生成状态（speech_generation.status）

| 取值 | 含义 |
| --- | --- |
| `QUEUED` | 排队中 |
| `PROCESSING` | 合成中 |
| `READY` | 可播放 |
| `FAILED` | 失败 |

### CallStatus

单次上游调用结果（media_analysis / audio_transcript）

| 取值 | 含义 |
| --- | --- |
| `SUCCESS` | 成功 |
| `FAILED` | 失败 |

### PersonaChangeType

人格版本变更来源（agent_persona_version.change_type）

| 取值 | 含义 |
| --- | --- |
| `GUIDED` | 引导式生成 |
| `MANUAL_EDIT` | 用户编辑 |
| `REGENERATE` | 重新生成 |
| `ROLLBACK` | 回滚 |

### MessageRole

消息角色（message.role）

| 取值 | 含义 |
| --- | --- |
| `USER` | 用户 |
| `ASSISTANT` | 助手 |
| `SYSTEM` | 系统 |
| `TOOL` | 工具结果 |

### MessageStatus

消息状态（message.status）

| 取值 | 含义 |
| --- | --- |
| `PENDING` | 已落库待生成 |
| `STREAMING` | 生成中 |
| `COMPLETED` | 完成 |
| `FAILED` | 失败 |
| `CANCELLED` | 已取消 |

### AgentStatus

Agent 状态（agent.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 可用 |
| `ARCHIVED` | 已归档（禁止对话，可恢复） |
| `DELETED` | 已删除 |

### ConversationStatus

会话状态（conversation.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 活跃 |
| `ARCHIVED` | 已归档 |
| `DELETED` | 已删除 |

### MemoryType

记忆类型（agent_memory.memory_type）

| 取值 | 含义 |
| --- | --- |
| `BASIC_PROFILE` | 基本资料 |
| `PREFERENCE` | 偏好 |
| `IMPORTANT_FACT` | 重要事实 |
| `RELATIONSHIP` | 关系 |
| `GOAL` | 目标 |
| `HABIT` | 习惯 |
| `BOUNDARY` | 边界/禁忌 |
| `EVENT` | 事件 |

### FactStatus

记忆事实状态（agent_memory.fact_status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 当前有效 |
| `SUPERSEDED` | 被新值取代 |
| `EXPIRED` | 已过期 |
| `DELETED` | 已删除 |

### ConfirmationStatus

记忆确认状态（agent_memory.confirmation_status）

| 取值 | 含义 |
| --- | --- |
| `AUTO_SAVED` | 自动保存 |
| `PENDING_CONFIRM` | 待确认（不注入 Prompt） |
| `CONFIRMED` | 已确认 |
| `REJECTED` | 已拒绝 |

### MemorySourceType

记忆来源（agent_memory.source_type）

| 取值 | 含义 |
| --- | --- |
| `MESSAGE` | 对话提取 |
| `MANUAL` | 用户手填 |
| `IMPORT` | 导入 |
| `SYSTEM` | 系统生成 |

### MemoryLayer

记忆层次（agent_memory.layer_type）

| 取值 | 含义 |
| --- | --- |
| `WORKING` | 工作记忆 |
| `DAILY` | 短期 |
| `LONG_TERM` | 长期 |
| `CORE` | 核心事实 |

### ConflictType

冲突类型（memory_conflict.conflict_type）

| 取值 | 含义 |
| --- | --- |
| `VALUE_DIFF` | 值不同 |
| `NEGATION` | 否定 |
| `TEMPORAL_CHANGE` | 时态变化 |
| `DUPLICATE` | 重复 |

### ConflictResolution

冲突裁决（memory_conflict.resolution）

| 取值 | 含义 |
| --- | --- |
| `PENDING` | 待决 |
| `KEEP_EXISTING` | 保留既有 |
| `TAKE_INCOMING` | 采用新值 |
| `MERGE` | 合并 |
| `USER_DECIDED` | 用户裁决 |

### MediaType

媒体类型（media_asset.media_type）

| 取值 | 含义 |
| --- | --- |
| `IMAGE` | 图片 |
| `AUDIO` | 音频 |
| `FILE` | 通用文件 |

### MediaStatus

媒体状态（media_asset.status）

| 取值 | 含义 |
| --- | --- |
| `PENDING` | 待上传 |
| `UPLOADING` | 上传中 |
| `READY` | 可用 |
| `FAILED` | 失败 |
| `DELETED` | 已删除 |

### DocumentStatus

文档状态（knowledge_document.status）

| 取值 | 含义 |
| --- | --- |
| `UPLOADING` | 上传中 |
| `PENDING_PARSE` | 待解析 |
| `PARSING` | 解析中 |
| `INDEXING` | 向量化中 |
| `READY` | 可检索 |
| `PARSE_FAILED` | 解析失败 |
| `INDEX_FAILED` | 向量化失败 |
| `DELETED` | 已删除 |

### ModelPurpose

模型用途（agent_model_config.purpose）

| 取值 | 含义 |
| --- | --- |
| `CHAT` | 对话 |
| `EMBEDDING` | 向量化 |
| `SUMMARY` | 摘要 |
| `MEMORY_EXTRACT` | 记忆提取 |
| `ASR` | 语音转写 |
| `TTS` | 语音合成 |

### CredentialMode

凭证模式（agent_model_config.credential_mode）

| 取值 | 含义 |
| --- | --- |
| `PLATFORM` | 平台额度 |
| `BYOK` | 用户自带 Key |

### QuotaType

额度类型（quota_account.quota_type）

| 取值 | 含义 |
| --- | --- |
| `TOKEN` | 模型 Token |
| `STORAGE` | 存储 |
| `CALL` | 调用次数 |

### TransactionType

额度流水类型（quota_transaction.tx_type）

| 取值 | 含义 |
| --- | --- |
| `GRANT` | 发放 |
| `RESERVE` | 预扣 |
| `SETTLE` | 结算 |
| `RELEASE` | 释放 |
| `REFUND` | 退款 |
| `EXPIRE` | 过期 |
| `ADMIN_ADJUST` | 后台调整 |

### SubscriptionStatus

订阅状态（subscription.status）

| 取值 | 含义 |
| --- | --- |
| `ACTIVE` | 生效 |
| `PAST_DUE` | 欠费 |
| `CANCELLED` | 已取消 |
| `EXPIRED` | 已到期 |

### Platform

设备平台（user_device.platform）

| 取值 | 含义 |
| --- | --- |
| `ANDROID` | Android |
| `IOS` | iOS |
| `WEB` | Web |
| `DESKTOP` | 桌面端 |

### JobStatus

异步任务状态（async_job.status）

| 取值 | 含义 |
| --- | --- |
| `PENDING` | 排队中 |
| `RUNNING` | 执行中 |
| `SUCCESS` | 成功 |
| `FAILED` | 失败（可重试） |
| `DEAD` | 重试耗尽 |
| `CANCELLED` | 已取消 |

### DeletionStatus

数据删除申请状态（data_deletion_request.status）

| 取值 | 含义 |
| --- | --- |
| `COOLING` | 冷静期 |
| `RUNNING` | 执行中 |
| `SUCCEEDED` | 已完成 |
| `FAILED` | 失败 |
| `CANCELLED` | 已撤销 |

### DeletionScope

删除粒度（data_deletion_request.scope_type）

| 取值 | 含义 |
| --- | --- |
| `ACCOUNT` | 账号全量 |
| `CONVERSATION` | 会话 |
| `MEMORY` | 记忆 |
| `MEMORY_RANGE` | 消息区间记忆 |

### ApiResponse

统一响应包装。所有 JSON 接口（SSE 除外）都返回此结构

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 业务码，'0' 表示成功；非 0 见 ERROR_CODES.md |
| `message` | string | 是 | 面向用户的提示文案（中文） |
| `data` | any | 否 | 业务数据；失败时为 null 或校验明细 |
| `requestId` | string | 是 | 请求追踪 ID（MDC），与响应头 X-Request-Id 一致 |
| `timestamp` | int64 | 是 | 服务端时间戳（毫秒，UTC） |

### CursorPage

游标分页包装（不返回总数）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<any> | 是 | 当前页数据 |
| `nextCursor` | string | 否 | 下一页游标；null 表示已到末页 |
| `hasMore` | boolean | 是 | 是否还有更多（不计算 total，避免 COUNT(*)） |

### FieldError

字段级校验错误

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `field` | string | 是 | 字段路径，如 'email' / 'items[0].amount' |
| `message` | string | 是 | 该字段的错误原因 |

### ValidationDetail

INVALID_PARAM 的 data 结构

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `fieldErrors` | array<FieldError> | 否 | 字段错误列表 |

### RetryHint

RATE_LIMITED / 熔断的 data 结构

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `retryAfterSeconds` | int32 | 是 | 建议重试间隔（秒），与 Retry-After 头一致 |
| `scope` | string | 否 | 限流维度：IP / USER / DEVICE / ADMIN / GLOBAL |

### RegisterRequest

注册请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `email` | string `email` | 是 | 邮箱；服务端存 email_normalized（小写去空格） |
| `password` | string `password` | 是 | 密码：≥10 位且同时含字母与数字 |
| `displayName` | string | 是 | 显示名，1~32 字符 |
| `deviceName` | string | 否 | 设备名（可选，注册后不自动登录） |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 否 | 设备平台（可选） |

### RegisterResponse

注册结果。**不签发 token**，需先验证邮箱再登录

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `userId` | int64 | 是 | 新用户 ID |
| `tenantId` | int64 | 是 | 自动创建的个人租户 ID |
| `needEmailVerify` | boolean | 是 | 是否需邮箱验证（V1 恒 true） |
| `verifyExpiresIn` | int32 | 是 | 验证码有效期（秒），默认 600 |

### VerifyEmailRequest

邮箱验证请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `email` | string `email` | 是 | 邮箱 |
| `code` | string | 是 | 6 位数字验证码 |

### ResendVerificationRequest

重发验证邮件请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `email` | string `email` | 是 | 邮箱 |

### LoginRequest

登录请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `email` | string `email` | 是 | 邮箱 |
| `password` | string `password` | 是 | 密码 |
| `deviceName` | string | 否 | 设备名，用于会话列表展示 |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 否 | 设备平台 |
| `deviceId` | string | 否 | 设备指纹；同一 deviceId 重复登录会复用设备记录 |

### TokenPair

令牌对

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `accessToken` | string | 是 | JWT，aud=USER，有效期 900s |
| `refreshToken` | string | 是 | 不透明串（非 JWT），有效期 30 天；服务端只存 SHA-256 |
| `expiresIn` | int32 | 是 | accessToken 有效期（秒） |
| `tokenType` | string | 是 | 固定 'Bearer' |

### LoginResponse

登录结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `accessToken` | string | 是 | JWT，aud=USER，有效期 900s |
| `refreshToken` | string | 是 | 不透明串，有效期 30 天 |
| `expiresIn` | int32 | 是 | accessToken 有效期（秒） |
| `tokenType` | string | 是 | 固定 'Bearer' |
| `user` | object | 是 | 当前用户简要信息 |
| `agent` | object | 否 | 默认 Agent（若已创建，客户端可直接进对话） |

### UserBrief

用户简要信息

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 用户 ID |
| `tenantId` | int64 | 是 | 租户 ID |
| `email` | string | 是 | 邮箱（已按权限脱敏时为 a***@b.com） |
| `displayName` | string | 是 | 显示名 |
| `status` | string (ACTIVE\\|LOCKED\\|DISABLED\\|PENDING_DELETION) | 是 | 账号状态 |
| `emailVerified` | boolean | 是 | 邮箱是否已验证 |
| `avatarUrl` | string | 否 | 头像访问 URL（短期签名） |

### RefreshRequest

刷新令牌请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `refreshToken` | string | 是 | 上一次签发的 refresh token |
| `deviceId` | string | 是 | 设备指纹；与签发时不一致会被拒 |

### LogoutRequest

登出请求

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `refreshToken` | string | 否 | 要吊销的 refresh token |
| `allDevices` | boolean | 否 | true 则吊销该用户全部会话（SQ：安全事件后强制下线） |

### ForgotPasswordRequest

找回密码——请求验证码

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `email` | string `email` | 是 | 邮箱 |

### ResetPasswordRequest

找回密码——重置

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `token` | string | 是 | 邮件中的重置 token |
| `newPassword` | string `password` | 是 | 新密码：≥10 位且含字母与数字 |

### ChangePasswordRequest

修改密码

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `oldPassword` | string `password` | 是 | 当前密码 |
| `newPassword` | string `password` | 是 | 新密码：≥10 位且含字母与数字 |

### SessionDto

登录会话（user_session）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 会话 ID |
| `deviceId` | string | 是 | 设备指纹 |
| `deviceName` | string | 否 | 设备名 |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 否 | 平台 |
| `ipAddress` | string | 否 | 登录 IP（脱敏展示） |
| `issuedAt` | string `date-time` | 是 | 签发时间 |
| `lastActiveAt` | string `date-time` | 否 | 最后活跃时间 |
| `current` | boolean | 是 | 是否为本次请求所用会话 |

### SessionList

会话列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<SessionDto> | 是 | 会话 |

### MeResponse

当前用户完整资料（GET /me）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `user` | object | 是 | 账号 |
| `profile` | object | 是 | 资料 |
| `settings` | object | 是 | 设置 |
| `quota` | object | 否 | 额度摘要（首页展示用） |
| `subscription` | object | 否 | 当前订阅 |

### UserProfileDto

用户资料（user_profile）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `nickname` | string | 否 | 昵称 |
| `preferredName` | string | 否 | 希望被称呼的名字（注入 Prompt 时优先用它） |
| `avatarUrl` | string | 否 | 头像访问 URL（短期签名） |
| `bio` | string | 否 | 一句话简介 |
| `occupation` | string | 否 | 职业 |
| `timezone` | string | 是 | 时区，默认 Asia/Shanghai |
| `locale` | string | 是 | 语言，默认 zh-CN |

### UserProfileUpdateRequest

更新资料（只传要改的字段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `nickname` | string | 否 | 昵称，≤32 |
| `preferredName` | string | 否 | 希望被称呼的名字，≤32 |
| `avatarMediaId` | int64 | 否 | 头像媒体 ID（须先完成上传） |
| `bio` | string | 否 | 简介，≤200 |
| `occupation` | string | 否 | 职业，≤64 |
| `timezone` | string | 否 | IANA 时区名 |
| `locale` | string | 否 | 语言标签 |

### UserSettingDto

用户设置（user_setting）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `themeMode` | string (SYSTEM\\|LIGHT\\|DARK) | 是 | 主题 |
| `fontScale` | number | 是 | 字号缩放，0.85~1.50，默认 1.00 |
| `language` | string | 是 | 界面语言，默认 zh-CN |
| `notificationEnabled` | boolean | 是 | 总通知开关 |
| `streamEnabled` | boolean | 是 | 是否使用流式输出（关闭则等完整回复） |
| `autoPlayTts` | boolean | 是 | 回复后自动播放语音 |
| `memoryAutoSave` | boolean | 是 | 是否允许自动保存低风险偏好 |
| `memoryConfirmThreshold` | number | 是 | 自动保存的置信度阈值，默认 0.750 |
| `contextMessageLimit` | int32 | 是 | 注入上下文的最近消息条数，默认 20，上限 100 |
| `defaultModelId` | int64 | 否 | 默认模型 ID |

### UserSettingUpdateRequest

更新设置（只传要改的字段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `themeMode` | string (SYSTEM\\|LIGHT\\|DARK) | 否 | 主题 |
| `fontScale` | number | 否 | 字号缩放 0.85~1.50 |
| `language` | string | 否 | 界面语言 |
| `notificationEnabled` | boolean | 否 | 总通知开关 |
| `streamEnabled` | boolean | 否 | 是否流式输出 |
| `autoPlayTts` | boolean | 否 | 自动播放语音 |
| `memoryAutoSave` | boolean | 否 | 允许自动保存 |
| `memoryConfirmThreshold` | number | 否 | 0.500~1.000 |
| `contextMessageLimit` | int32 | 否 | 1~100 |
| `defaultModelId` | int64 | 否 | 默认模型 |

### DeviceRegisterRequest

注册/更新设备

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `deviceId` | string | 是 | 设备指纹（客户端生成并持久化），≤64 |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 是 | 平台 |
| `deviceModel` | string | 否 | 机型，≤64 |
| `osVersion` | string | 否 | 系统版本，≤32 |
| `appVersion` | string | 否 | App 版本，≤32 |
| `pushToken` | string | 否 | 推送 token（可选） |

### DeviceDto

设备（user_device）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 设备记录 ID |
| `deviceId` | string | 是 | 设备指纹 |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 是 | 平台 |
| `deviceModel` | string | 否 | 机型 |
| `osVersion` | string | 否 | 系统版本 |
| `appVersion` | string | 否 | App 版本 |
| `lastActiveAt` | string `date-time` | 否 | 最后活跃 |
| `current` | boolean | 是 | 是否为当前设备 |
| `revoked` | boolean | 是 | 是否已吊销 |

### DeviceList

设备列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<DeviceDto> | 是 | 设备 |

### AgentBrief

Agent 简要信息

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | Agent ID |
| `name` | string | 是 | 名字 |
| `avatarUrl` | string | 否 | 头像 URL |
| `status` | string | 是 | 状态 |

### AgentDto

Agent（agent）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | Agent ID |
| `name` | string | 是 | 名字，1~32 |
| `avatarUrl` | string | 否 | 头像 URL |
| `shortIntro` | string | 否 | 一句话介绍（由人格生成），≤200 |
| `status` | string | 是 | 状态 |
| `isDefault` | boolean | 是 | 是否默认 Agent |
| `totalMessages` | int64 | 是 | 累计消息数 |
| `lastActiveAt` | string `date-time` | 否 | 最后活跃 |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `modelCode` | string | 否 | 当前对话模型 code |
| `personaVersion` | int32 | 否 | 当前人格版本号 |

### AgentCreateRequest

创建 Agent。V1 受套餐 agent_limit=1 限制

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `name` | string | 是 | 名字，1~32 字符 |
| `identityText` | string | 否 | 身份设定（人格核心），≤2000 |
| `personalityTraits` | array<string> | 否 | 性格标签，最多 8 个 |
| `greetingText` | string | 否 | 开场白，≤500 |
| `avatarMediaId` | int64 | 否 | 头像媒体 ID |

### AgentUpdateRequest

更新 Agent（只传要改的字段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `name` | string | 否 | 名字，1~32 |
| `avatarMediaId` | int64 | 否 | 头像媒体 ID |
| `shortIntro` | string | 否 | 一句话介绍，≤200 |

### AgentList

Agent 列表（个人租户最多 1 个，仍用分页结构以兼容组织租户）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AgentDto> | 是 | Agent |
| `hasMore` | boolean | 是 | 是否还有更多 |

### AgentSettingDto

Agent 运行参数（agent_setting）。7 个可调项各自有取值域，越界返回 1001

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | Agent ID |
| `temperature` | number | 是 | 温度，0.00~2.00，默认 0.70；影响回复随机性 |
| `maxOutputTokens` | int32 | 是 | 单次回复最大 token，64~32768，默认 2048 |
| `historyMessageLimit` | int32 | 是 | 带入上下文的历史消息条数，1~200，默认 20 |
| `memoryEnabled` | boolean | 是 | 是否注入长期记忆 |
| `knowledgeEnabled` | boolean | 是 | 是否检索专属知识库 |
| `autoTtsEnabled` | boolean | 是 | 回复后是否自动语音播报（依赖 TTS 可用） |
| `extraPrompt` | string | 否 | 附加系统提示词，≤2000；为空表示不追加 |
| `updatedAt` | string `date-time` | 是 | 更新时间 |

### AgentSettingUpdateRequest

更新 Agent 运行参数（只传要改的字段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `temperature` | number | 否 | 温度，0.00~2.00 |
| `maxOutputTokens` | int32 | 否 | 单次回复最大 token，64~32768 |
| `historyMessageLimit` | int32 | 否 | 历史消息条数，1~200 |
| `memoryEnabled` | boolean | 否 | 是否注入长期记忆 |
| `knowledgeEnabled` | boolean | 否 | 是否检索专属知识库 |
| `autoTtsEnabled` | boolean | 否 | 是否自动语音播报 |
| `extraPrompt` | string | 否 | 附加系统提示词，≤2000；显式传 null 表示清空 |

### PersonaDto

Agent 人格（agent_persona 当前版本）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | Agent ID |
| `versionNo` | int32 | 是 | 版本号，从 1 开始 |
| `identityText` | string | 否 | 身份设定 |
| `personalityTraits` | array<string> | 否 | 性格标签 |
| `backgroundStory` | string | 否 | 背景故事 |
| `speakingStyle` | string | 否 | 说话风格 |
| `behaviorRules` | array<string> | 否 | 行为规则/禁忌 |
| `greetingText` | string | 否 | 开场白 |
| `isUserEdited` | boolean | 是 | 是否被用户手动编辑过 |
| `updatedAt` | string `date-time` | 是 | 更新时间 |

### PersonaUpdateRequest

保存人格（生成新版本，不覆盖历史）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `versionNo` | int32 | 否 | 客户端持有的当前版本号；不一致返回 1204 |
| `identityText` | string | 否 | 身份设定，≤2000 |
| `personalityTraits` | array<string> | 否 | 性格标签，≤8 个 |
| `backgroundStory` | string | 否 | 背景故事，≤4000 |
| `speakingStyle` | string | 否 | 说话风格，≤1000 |
| `behaviorRules` | array<string> | 否 | 行为规则，≤20 条 |
| `greetingText` | string | 否 | 开场白，≤500 |

### PersonaGenerateRequest

引导式人格生成的问卷答案。**无 Agent 依赖**，纯计算

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `answers` | array<PersonaAnswer> | 是 | 问卷答案（问题键 → 用户回答），至少 1 条 |
| `styleHint` | string | 否 | 额外风格提示（如「温柔一点」「说话简短」），≤200 |
| `modelCode` | string | 否 | 指定生成模型（不传用平台默认） |

### PersonaAnswer

单条问卷答案

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `questionKey` | string | 是 | 问题键，如 name / relation / tone |
| `answer` | string | 是 | 用户回答，≤500 |

### PersonaVersionDto

人格历史版本（agent_persona_version）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `versionNo` | int32 | 是 | 版本号 |
| `changeType` | string (GUIDED\\|MANUAL_EDIT\\|REGENERATE\\|ROLLBACK) | 是 | 变更来源 |
| `changedBy` | int64 | 否 | 操作人 ID（系统生成为空） |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `snapshot` | object | 否 | 该版本的完整快照 |

### PersonaVersionList

人格版本列表（游标分页，倒序）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<PersonaVersionDto> | 是 | 版本 |
| `nextCursor` | string | 否 | 下一页游标 |
| `hasMore` | boolean | 是 | 是否还有更多 |

### GrowthDto

Agent 成长档案（agent_growth_profile）。**无等级/经验/亲密度**（C6）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | Agent ID |
| `interactionCount` | int64 | 是 | 累计互动轮次 |
| `memoryCount` | int64 | 是 | 结构化记忆条数 |
| `knowledgeDocCount` | int64 | 是 | 知识库文档数 |
| `familiarTopics` | array<string> | 是 | 熟悉的话题标签（最多 10 个） |
| `growthSummary` | string | 否 | 成长摘要（自然语言，非评分） |
| `lastUpdatedAt` | string `date-time` | 是 | 最后更新时间 |

### ConversationDto

会话（conversation）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 会话 ID |
| `agentId` | int64 | 是 | 所属 Agent |
| `title` | string | 是 | 标题，默认「新对话」，首条消息后异步生成 |
| `messageCount` | int32 | 是 | 消息条数 |
| `lastSeq` | int32 | 是 | 当前最大消息序号 |
| `lastMessageAt` | string `date-time` | 否 | 最后消息时间（游标排序键） |
| `lastMessagePreview` | string | 否 | 最后一条消息摘要，≤80 字 |
| `status` | string | 是 | 状态 |
| `archivedAt` | string `date-time` | 否 | 归档时间 |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### ConversationCreateRequest

新建会话

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | 所属 Agent |
| `title` | string | 否 | 标题（不传则用「新对话」） |

### ConversationUpdateRequest

更新会话（重命名/取消归档）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `title` | string | 否 | 标题，1~100 |
| `status` | string (ACTIVE) | 否 | 仅允许 ACTIVE（用于取消归档） |

### ConversationList

会话列表（游标分页，按 lastMessageAt DESC, id DESC）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ConversationDto> | 是 | 会话 |
| `nextCursor` | string | 否 | 下一页游标，格式 `{lastMessageAtMs}_{id}` |
| `hasMore` | boolean | 是 | 是否还有更多 |

### MessagePartDto

消息分段（message_part）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `partIndex` | int32 | 是 | 段序号，从 0 开始 |
| `partType` | string (TEXT\\|IMAGE\\|AUDIO\\|FILE\\|CITATION) | 是 | 段类型 |
| `text` | string | 否 | 文本内容（partType=TEXT/CITATION 时有值） |
| `mediaId` | int64 | 否 | 媒体 ID（partType=IMAGE/AUDIO/FILE 时有值） |
| `mediaUrl` | string | 否 | 媒体访问 URL（短期签名） |
| `metadata` | object | 否 | 附加元数据（如引用来源、页码） |

### MessageDto

消息（message + parts）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 消息 ID |
| `conversationId` | int64 | 是 | 会话 ID |
| `seq` | int32 | 是 | 会话内序号，严格递增 |
| `role` | string (USER\\|ASSISTANT\\|SYSTEM\\|TOOL) | 是 | 角色 |
| `status` | string (PENDING\\|STREAMING\\|COMPLETED\\|FAILED\\|CANCELLED) | 是 | 状态 |
| `content` | string | 否 | 完整文本（parts 的纯文本拼接，便于客户端直接渲染） |
| `contentFormat` | string (MARKDOWN\\|PLAIN) | 否 | 格式 |
| `parts` | array<MessagePartDto> | 否 | 分段 |
| `modelCode` | string | 否 | 生成该消息的模型 code |
| `promptTokens` | int32 | 否 | 输入 token |
| `completionTokens` | int32 | 否 | 输出 token |
| `latencyMs` | int32 | 否 | 端到端耗时（毫秒） |
| `errorCode` | string | 否 | 失败时的业务码（如 1603） |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `finishedAt` | string `date-time` | 否 | 完成时间 |

### SendMessageRequest

发送消息。**幂等**：Idempotency-Key 必填

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `content` | string | 是 | 文本内容，1~8000 字符（含媒体时可为空串） |
| `clientMessageId` | string | 否 | 客户端本地消息 ID，用于本地与服务端对齐，≤64 |
| `mediaAssetIds` | array<int64> | 否 | 附带媒体 ID（图片/音频），最多 4 个 |
| `useKnowledge` | boolean | 否 | 是否启用知识库检索 |
| `spaceId` | int64 | 否 | 知识空间 ID（useKnowledge=true 时必填） |
| `stream` | boolean | 否 | 是否流式（默认取 user_setting.streamEnabled） |

### SendMessageResponse

发送消息结果。客户端随后用 streamTicket 建立 SSE

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `messageId` | int64 | 是 | 用户消息 ID |
| `seq` | int32 | 是 | 该消息在会话中的序号 |
| `assistantMessageId` | int64 | 是 | 预创建的助手消息 ID（SSE 会复用） |
| `streamTicket` | string | 是 | 一次性流式票据，TTL 300s，用后即焚 |
| `streamUrl` | string | 是 | 建议的 SSE 地址（含 ticket 查询参数） |
| `estimatedCost` | int32 | 否 | 预估消耗 token（平台模型预扣依据） |
| `quotaBalanceAfter` | int64 | 否 | 预扣后可用额度（平台模型） |

### MessageList

消息列表（游标分页，按 seq ASC 或 DESC）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<MessageDto> | 是 | 消息 |
| `nextCursor` | string | 否 | 下一页游标（seq 值） |
| `hasMore` | boolean | 是 | 是否还有更多 |

### RegenerateRequest

重新生成助手回复

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `modelCode` | string | 否 | 指定模型（不传沿用当前） |
| `idempotencyKey` | string | 否 | 客户端生成的幂等键 |

### SseMetaEvent

SSE `meta` 事件

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `messageId` | int64 | 是 | 助手消息 ID |
| `conversationId` | int64 | 是 | 会话 ID |
| `seq` | int32 | 是 | 助手消息序号 |
| `model` | string | 是 | 实际使用的模型 code |

### SseDeltaEvent

SSE `delta` 事件

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `text` | string | 是 | 本次增量文本（可能为空串，用于心跳语义） |

### SseUsageEvent

SSE `usage` 事件

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `inputTokens` | int32 | 是 | 输入 token |
| `outputTokens` | int32 | 是 | 输出 token |
| `estimated` | boolean | 是 | 是否为估算值（上游未返回 usage 时为 true） |

### SseDoneEvent

SSE `done` 事件

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `finishReason` | string (stop\\|length\\|cancelled\\|error) | 是 | 结束原因 |
| `messageId` | int64 | 是 | 助手消息 ID |

### SseErrorEvent

SSE `error` 事件

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 业务码（见 ERROR_CODES.md） |
| `message` | string | 是 | 面向用户的提示 |

### MemoryDto

记忆（agent_memory）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 记忆 ID |
| `agentId` | int64 | 是 | 所属 Agent |
| `memoryType` | string (BASIC_PROFILE\\|PREFERENCE\\|IMPORTANT_FACT\\|RELATIONSHIP\\|GOAL\\|HABIT\\|BOUNDARY\\|EVENT) | 是 | 类型 |
| `memoryKey` | string | 否 | 槽位键，如 name / diet_preference |
| `memoryContent` | string | 是 | 记忆内容 |
| `confidence` | number | 是 | 置信度 0~1 |
| `layerType` | string (WORKING\\|DAILY\\|LONG_TERM\\|CORE) | 是 | 层次 |
| `factStatus` | string (ACTIVE\\|SUPERSEDED\\|EXPIRED\\|DELETED) | 是 | 事实状态 |
| `confirmationStatus` | string (AUTO_SAVED\\|PENDING_CONFIRM\\|CONFIRMED\\|REJECTED) | 是 | 确认状态 |
| `sourceType` | string (MESSAGE\\|MANUAL\\|IMPORT\\|SYSTEM) | 是 | 来源 |
| `isLocked` | boolean | 是 | 用户锁定（锁定后自动更新只产生建议） |
| `isSensitive` | boolean | 是 | 敏感记忆（不在列表中直接展示内容） |
| `reinforceCount` | int32 | 是 | 被强化次数 |
| `lastReinforcedAt` | string `date-time` | 否 | 最后强化时间 |
| `versionNo` | int32 | 是 | 版本号 |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `updatedAt` | string `date-time` | 是 | 更新时间 |

### MemoryCreateRequest

手动新增记忆

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | 所属 Agent |
| `memoryType` | string (BASIC_PROFILE\\|PREFERENCE\\|IMPORTANT_FACT\\|RELATIONSHIP\\|GOAL\\|HABIT\\|BOUNDARY\\|EVENT) | 是 | 类型 |
| `memoryKey` | string | 否 | 槽位键（同类型下唯一），≤64 |
| `memoryContent` | string | 是 | 内容，1~1000 |
| `layerType` | string (WORKING\\|DAILY\\|LONG_TERM\\|CORE) | 否 | 层次（默认 LONG_TERM） |
| `isSensitive` | boolean | 否 | 是否敏感 |

### MemoryUpdateRequest

更新记忆（用户编辑，confidence 置 1.0）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `memoryContent` | string | 否 | 内容，1~1000 |
| `memoryKey` | string | 否 | 槽位键 |
| `layerType` | string (WORKING\\|DAILY\\|LONG_TERM\\|CORE) | 否 | 层次 |
| `isSensitive` | boolean | 否 | 是否敏感 |
| `versionNo` | int32 | 否 | 乐观锁版本号；不一致返回 1204 语义的 1006 |

### MemoryList

记忆列表（游标分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<MemoryDto> | 是 | 记忆 |
| `nextCursor` | string | 否 | 下一页游标 |
| `hasMore` | boolean | 是 | 是否还有更多 |

### MemorySearchRequest

语义检索记忆

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | 所属 Agent |
| `query` | string | 是 | 检索语句，1~500 |
| `limit` | int32 | 否 | 返回条数，1~50，默认 10 |
| `memoryTypes` | array<string> | 否 | 限定类型 |

### MemoryLockRequest

锁定/解锁记忆

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `memoryIds` | array<int64> | 是 | 目标记忆 ID（同一 Agent 下），1~50 条 |
| `locked` | boolean | 是 | true 锁定，false 解锁 |

### MemorySearchHit

检索命中

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `memory` | object | 是 | 记忆 |
| `score` | number | 是 | 相似度 0~1（1 - 余弦距离） |

### PendingMemoryDto

待确认记忆（含「因为你说过这句话」的来源片段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `memory` | object | 是 | 记忆本体 |
| `confirmationId` | int64 | 是 | 确认请求 ID |
| `questionText` | string | 是 | 要问用户的问题 |
| `sourceExcerpt` | string | 否 | 来源片段（脱敏截断，≤200 字） |
| `sourceMessageId` | int64 | 否 | 来源消息 ID |
| `expiresAt` | string `date-time` | 否 | 确认请求过期时间 |

### PendingMemoryList

待确认列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<PendingMemoryDto> | 是 | 待确认项 |

### MemoryConfirmRequest

确认记忆

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `editedContent` | string | 否 | 若用户修改后再确认，传修改后的内容，≤1000 |

### ConflictDto

记忆冲突（memory_conflict）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 冲突 ID |
| `conflictType` | string (VALUE_DIFF\\|NEGATION\\|TEMPORAL_CHANGE\\|DUPLICATE) | 是 | 类型 |
| `existing` | object | 是 | 既有记忆（可能已被软删，content 仍返回） |
| `incoming` | object | 是 | 新值 |
| `resolution` | string (PENDING\\|KEEP_EXISTING\\|TAKE_INCOMING\\|MERGE\\|USER_DECIDED) | 是 | 裁决状态 |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### ConflictSide

冲突一侧

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `memoryId` | int64 | 否 | 记忆 ID（未入库的新值为空） |
| `content` | string | 是 | 内容 |
| `confidence` | number | 否 | 置信度 |
| `sourceExcerpt` | string | 否 | 来源片段 |

### ConflictList

冲突列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ConflictDto> | 是 | 冲突 |

### ResolveConflictRequest

用户裁决冲突

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `winnerMemoryId` | int64 | 是 | 胜出方记忆 ID（采用新值且新值未入库时用 0 表示） |
| `decision` | string (KEEP_EXISTING\\|TAKE_INCOMING\\|MERGE) | 是 | 裁决方式 |
| `correctedValue` | string | 否 | 合并或修正后的最终内容，≤1000 |

### DeletionTaskCreateRequest

发起记忆删除任务（单条/消息区间）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | 所属 Agent |
| `scopeType` | string (SINGLE_MEMORY\\|MESSAGE_RANGE) | 是 | 粒度 |
| `targetId` | int64 | 否 | SINGLE_MEMORY 时为 memoryId |
| `rangeFromSeq` | int32 | 否 | MESSAGE_RANGE 起始 seq（含） |
| `rangeToSeq` | int32 | 否 | MESSAGE_RANGE 结束 seq（含） |

### DeletionTaskDto

删除任务状态（memory_deletion_task）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 任务 ID |
| `scopeType` | string (SINGLE_MEMORY\\|MESSAGE_RANGE\\|FULL_ACCOUNT) | 是 | 粒度 |
| `status` | string (PENDING\\|RUNNING\\|SUCCEEDED\\|FAILED\\|CANCELLED) | 是 | 状态 |
| `deletedMemoryCount` | int32 | 是 | 已删记忆条数 |
| `deletedMessageCount` | int32 | 是 | 已删消息条数 |
| `deletedVectorCount` | int32 | 是 | 已删向量条数 |
| `executeAt` | string `date-time` | 否 | 计划执行时间 |
| `startedAt` | string `date-time` | 否 | 开始时间 |
| `finishedAt` | string `date-time` | 否 | 结束时间 |
| `errorMessage` | string | 否 | 失败原因（已脱敏） |

### SpaceDto

知识空间（knowledge_space）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 空间 ID |
| `agentId` | int64 | 是 | 所属 Agent |
| `name` | string | 是 | 名称，1~64 |
| `description` | string | 否 | 描述 |
| `docCount` | int32 | 是 | 文档数 |
| `chunkCount` | int32 | 是 | 切片数 |
| `totalBytes` | int64 | 是 | 占用字节 |
| `status` | string (ACTIVE\\|DISABLED) | 是 | 状态 |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### SpaceCreateRequest

新建知识空间

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `agentId` | int64 | 是 | 所属 Agent |
| `name` | string | 是 | 名称，1~64 |
| `description` | string | 否 | 描述，≤500 |

### SpaceList

知识空间列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<SpaceDto> | 是 | 空间 |

### PresignRequest

申请上传预签名 URL（**文件不经过 API 中转**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `spaceId` | int64 | 是 | 知识空间 ID |
| `fileName` | string | 是 | 原始文件名，≤255 |
| `size` | int64 | 是 | 字节数（服务端据此校验上限） |
| `mime` | string | 是 | MIME 类型 |
| `sha256` | string | 否 | 文件 SHA-256（十六进制，64 位） |

### PresignResponse

预签名结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `documentId` | int64 | 是 | 文档记录 ID（状态 UPLOADING） |
| `uploadUrl` | string | 是 | 预签名 PUT URL，5 分钟有效 |
| `expiresIn` | int32 | 是 | URL 有效期（秒） |
| `method` | string | 是 | 上传方法，固定 PUT |
| `headers` | object | 否 | 上传时必须原样携带的请求头（如 Content-Type、Content-Length） |

### CompleteUploadRequest

上传完成确认

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `etag` | string | 否 | 对象存储返回的 ETag |
| `sha256` | string | 否 | 实际文件 SHA-256（若预签名时未提供） |

### DocumentDto

知识文档（knowledge_document）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 文档 ID |
| `spaceId` | int64 | 是 | 空间 ID |
| `fileName` | string | 是 | 文件名 |
| `fileExt` | string | 是 | 扩展名 |
| `mimeType` | string | 是 | MIME |
| `fileSize` | int64 | 是 | 字节数 |
| `status` | string (UPLOADING\\|PENDING_PARSE\\|PARSING\\|INDEXING\\|READY\\|PARSE_FAILED\\|INDEX_FAILED\\|DELETED) | 是 | 状态 |
| `chunkCount` | int32 | 是 | 切片数 |
| `tokenCount` | int32 | 是 | token 数 |
| `parseError` | string | 否 | 解析失败摘要（脱敏） |
| `indexedAt` | string `date-time` | 否 | 完成索引时间 |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### DocumentList

文档列表（游标分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<DocumentDto> | 是 | 文档 |
| `nextCursor` | string | 否 | 下一页游标 |
| `hasMore` | boolean | 是 | 是否还有更多 |

### KnowledgeSearchRequest

知识库检索（混合检索：向量 + 关键词）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `spaceId` | int64 | 是 | 空间 ID |
| `query` | string | 是 | 检索语句，1~500 |
| `topK` | int32 | 否 | 返回片段数，1~20，默认 5 |

### KnowledgeSearchHit

知识片段命中

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `chunkId` | int64 | 是 | 切片 ID |
| `documentId` | int64 | 是 | 文档 ID |
| `documentName` | string | 是 | 文档名 |
| `content` | string | 是 | 片段内容 |
| `pageFrom` | int32 | 否 | 起始页码（PDF） |
| `pageTo` | int32 | 否 | 结束页码 |
| `headingPath` | string | 否 | 标题路径 |
| `score` | number | 是 | 综合得分 0~1 |

### MediaPresignRequest

媒体上传预签名

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `type` | string (IMAGE\\|AUDIO\\|FILE) | 是 | 媒体类型 |
| `mime` | string | 是 | MIME 类型（白名单见 ERROR_CODES 1802） |
| `size` | int64 | 是 | 字节数 |
| `durationMs` | int32 | 否 | 音频时长（毫秒），音频必填且 ≤120000 |

### MediaPresignResponse

媒体预签名结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `assetId` | int64 | 是 | 媒体 ID（状态 UPLOADING） |
| `uploadUrl` | string | 是 | 预签名 PUT URL |
| `expiresIn` | int32 | 是 | URL 有效期（秒） |
| `method` | string | 是 | 上传方法 |
| `headers` | object | 否 | 上传时必须携带的请求头 |

### MediaDto

媒体（media_asset）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 媒体 ID |
| `mediaType` | string (IMAGE\\|AUDIO\\|FILE) | 是 | 类型 |
| `url` | string | 否 | 访问 URL（短期签名） |
| `fileName` | string | 否 | 文件名 |
| `mimeType` | string | 是 | MIME |
| `fileSize` | int64 | 是 | 字节数 |
| `width` | int32 | 否 | 宽（图片） |
| `height` | int32 | 否 | 高（图片） |
| `durationMs` | int32 | 否 | 时长（音频） |
| `status` | string (PENDING\\|UPLOADING\\|READY\\|FAILED\\|DELETED) | 是 | 状态 |
| `expiresAt` | string `date-time` | 否 | 对象过期时间（默认 +30 天） |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### AnalyzeRequest

请求图片分析

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `prompt` | string | 否 | 自定义提问（不传则用默认描述） |
| `modelCode` | string | 否 | 指定视觉模型（不传用默认 CHAT 模型） |

### AnalysisDto

图片分析结果（media_analysis）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 记录 ID |
| `mediaId` | int64 | 是 | 媒体 ID |
| `analysisType` | string (DESCRIBE\\|OCR\\|QA) | 是 | 分析类型 |
| `resultText` | string | 是 | 分析文本 |
| `modelCode` | string | 是 | 模型 code |
| `latencyMs` | int32 | 是 | 耗时（毫秒） |
| `status` | string (SUCCESS\\|FAILED) | 是 | 状态 |

### TranscribeRequest

请求音频转写

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `language` | string | 否 | 语言代码（如 zh / en），不传自动识别 |
| `modelCode` | string | 否 | 指定 ASR 模型 |

### TranscribeResponse

转写任务受理结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `jobId` | int64 | 是 | 异步任务 ID（async_job） |
| `audioJobId` | int64 | 是 | audio_processing_job ID |
| `status` | string (PENDING\\|RUNNING\\|SUCCESS\\|FAILED\\|DEAD\\|CANCELLED) | 是 | 任务状态 |

### TranscriptDto

转写结果（audio_transcript）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `mediaId` | int64 | 是 | 媒体 ID |
| `text` | string | 是 | 转写全文 |
| `language` | string | 是 | 识别语言 |
| `segments` | array<any> | 否 | 分段（含起止毫秒） |
| `durationMs` | int32 | 是 | 音频时长 |
| `confidence` | number | 否 | 置信度 |
| `status` | string (SUCCESS\\|FAILED) | 是 | 状态 |
| `errorMessage` | string | 否 | 失败原因 |

### SpeechRequest

为某条助手消息生成语音

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `voiceCode` | string | 否 | 音色 code（不传用 Agent 人格默认） |
| `modelCode` | string | 否 | 指定 TTS 模型 |

### SpeechDto

语音生成状态（speech_generation）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `messageId` | int64 | 是 | 消息 ID |
| `status` | string (QUEUED\\|PROCESSING\\|READY\\|FAILED) | 是 | 状态 |
| `audioUrl` | string | 否 | 音频签名 URL（READY 时） |
| `durationMs` | int32 | 否 | 时长 |
| `expiresAt` | string `date-time` | 否 | 音频过期时间 |
| `retryAfter` | int32 | 否 | 建议轮询间隔（秒），PROCESSING 时给出 |
| `reason` | string | 否 | 失败原因（FAILED 时；文本仍可见） |

### ModelDto

可用模型（model_definition，仅返回 is_platform 或用户可用的）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 模型 ID |
| `code` | string | 是 | 模型 code，如 gpt-4o-mini |
| `displayName` | string | 是 | 展示名 |
| `providerCode` | string | 是 | 供应商 code |
| `modelType` | string (CHAT\\|EMBEDDING\\|ASR\\|TTS\\|IMAGE) | 是 | 类型 |
| `contextWindow` | int32 | 是 | 上下文窗口（token） |
| `maxOutputTokens` | int32 | 是 | 最大输出 token |
| `capabilities` | array<ModelCapabilityDto> | 否 | 能力等级列表 |
| `inputPricePer1k` | number | 否 | 输入单价（每 1k token） |
| `outputPricePer1k` | number | 否 | 输出单价（每 1k token） |
| `currency` | string | 否 | 币种 |
| `isDefault` | boolean | 是 | 是否平台默认 |
| `credentialMode` | string (PLATFORM\\|BYOK\\|BOTH) | 否 | 当前用户可用方式 |

### ModelCapabilityDto

模型能力（model_capability）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `capability` | string | 是 | 能力项，如 vision / tool_call / json_mode / stream / audio_in |
| `level` | string (FULL\\|PARTIAL\\|NONE) | 是 | 支持程度 |
| `remark` | string | 否 | 备注 |

### ModelList

模型列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ModelDto> | 是 | 模型 |

### ModelConfigDto

Agent 的模型绑定（agent_model_config）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `purpose` | string (CHAT\\|EMBEDDING\\|SUMMARY\\|MEMORY_EXTRACT\\|ASR\\|TTS) | 是 | 用途 |
| `modelId` | int64 | 是 | 模型 ID |
| `modelCode` | string | 是 | 模型 code |
| `credentialMode` | string (PLATFORM\\|BYOK) | 是 | 凭证模式 |
| `userApiKeyId` | int64 | 否 | 使用的用户 Key（BYOK 时） |
| `temperature` | number | 否 | 温度，0~2 |
| `maxOutputTokens` | int32 | 否 | 最大输出 token |
| `fallbackModelId` | int64 | 否 | 备用模型 |

### ModelConfigList

Agent 模型绑定列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ModelConfigDto> | 是 | 绑定 |

### ModelSwitchRequest

切换 Agent 的对话模型（**下一条消息生效**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `modelCode` | string | 是 | 目标模型 code |
| `credentialMode` | string (PLATFORM\\|BYOK) | 否 | 凭证模式（BYOK 时必须同时提供 userApiKeyId） |
| `userApiKeyId` | int64 | 否 | 使用的用户 Key |
| `temperature` | number | 否 | 温度，0~2 |

### ModelSwitchResponse

切换结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `modelCode` | string | 是 | 已生效的模型 code |
| `contextWindow` | int32 | 是 | 该模型上下文窗口 |
| `capabilities` | array<ModelCapabilityDto> | 是 | 能力列表 |
| `effectiveFrom` | string | 是 | 生效时机说明，固定 'NEXT_MESSAGE' |

### ApiKeyDto

用户 API Key（**永不返回明文**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | Key ID |
| `providerCode` | string | 是 | 供应商 code |
| `keyAlias` | string | 是 | 别名，≤64 |
| `masked` | string | 是 | 掩码展示，如 sk-***abcd |
| `status` | string (UNVERIFIED\\|VERIFIED\\|INVALID) | 是 | 校验状态 |
| `lastVerifiedAt` | string `date-time` | 否 | 最后验证时间 |
| `verifyError` | string | 否 | 验证失败原因（脱敏） |
| `baseUrl` | string | 否 | 自定义服务地址（仅自定义 Key 有值） |
| `protocol` | string | 否 | 自定义服务协议（仅自定义 Key 有值） |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### ApiKeyList

API Key 列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ApiKeyDto> | 是 | Key |

### ApiKeyCreateRequest

添加 API Key

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `provider` | string | 否 | 供应商 code，如 openai / anthropic；填了 baseUrl 走自定义服务时可省略 |
| `apiKey` | string `password` | 是 | 明文 Key（服务端 AES-GCM 加密后存储，明文不落库、不进日志） |
| `label` | string | 否 | 别名，≤64 |
| `baseUrl` | string | 否 | 自定义 OpenAI 兼容服务根地址（如 https://api.example.com/v1）；非空即自定义服务 |

### ApiKeyTestResult

Key 连通性测试结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `status` | string (VERIFIED\\|INVALID\\|UNREACHABLE) | 是 | 校验结果 |
| `latencyMs` | int32 | 否 | 上游往返耗时（毫秒） |
| `models` | array<string> | 否 | 上游返回的可用模型 code |
| `message` | string | 否 | 结果说明（成功/无效/不可达） |

### UserModelDto

用户可见模型（平台模型或自定义模型）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 模型 ID |
| `code` | string | 是 | 模型标识（客户端用） |
| `displayName` | string | 是 | 显示名称 |
| `modelType` | string (CHAT\\|EMBEDDING\\|ASR\\|TTS\\|VISION) | 是 | 类型 |
| `upstreamName` | string | 否 | 上游真实模型名 |
| `custom` | boolean | 是 | 是否为用户自建模型（可删除） |
| `isDefault` | boolean | 是 | 是否该类型默认模型 |
| `status` | string (ENABLED\\|DISABLED\\|DEPRECATED) | 是 | 状态 |
| `contextWindow` | int32 | 否 | 上下文窗口 |
| `maxOutputTokens` | int32 | 否 | 最大输出 token |

### UserModelList

我的模型列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<UserModelDto> | 是 | 模型 |

### UserModelCreateRequest

新建自定义模型

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 模型标识（仅本人内唯一，如 my-gpt4o） |
| `displayName` | string | 是 | 显示名称 |
| `modelType` | string (CHAT\\|EMBEDDING\\|ASR\\|TTS\\|VISION) | 是 | 类型 |
| `upstreamName` | string | 否 | 上游真实模型名（留空用 code） |

### QuotaAccountDto

额度账户（quota_account）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 类型 |
| `totalGranted` | int64 | 是 | 累计发放 |
| `usedAmount` | int64 | 是 | 已使用 |
| `reservedAmount` | int64 | 是 | 预扣中 |
| `availableAmount` | int64 | 是 | 可用 = totalGranted - usedAmount - reservedAmount |
| `periodStart` | string `date-time` | 否 | 周期开始 |
| `periodEnd` | string `date-time` | 否 | 周期结束 |
| `storageUsedBytes` | int64 | 否 | 已用存储（quotaType=STORAGE） |
| `storageQuotaBytes` | int64 | 否 | 存储配额 |

### AdminQuotaAccountDto

后台额度账户视图（在 QuotaAccountDto 之上补 accountId/userId，供后台定位到具体账户与所属用户；用户端 QuotaAccountDto 仍不返回这两个字段）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `accountId` | int64 | 是 | 额度账户 ID |
| `userId` | int64 | 是 | 所属用户 ID |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 类型 |
| `totalGranted` | int64 | 是 | 累计发放 |
| `usedAmount` | int64 | 是 | 已使用 |
| `reservedAmount` | int64 | 是 | 预扣中 |
| `availableAmount` | int64 | 是 | 可用 = totalGranted - usedAmount - reservedAmount |
| `periodStart` | string `date-time` | 否 | 周期开始 |
| `periodEnd` | string `date-time` | 否 | 周期结束 |
| `storageUsedBytes` | int64 | 否 | 已用存储（quotaType=STORAGE） |
| `storageQuotaBytes` | int64 | 否 | 存储配额 |

### QuotaSummaryDto

额度摘要（首页/对话页顶部）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `token` | object | 否 | Token 额度 |
| `storage` | object | 否 | 存储额度 |
| `planCode` | string | 否 | 当前套餐 code |
| `resetAt` | string `date-time` | 否 | 下次重置时间 |
| `canUseBYOK` | boolean | 是 | 额度耗尽时的备选路径是否可用 |

### QuotaTransactionDto

额度流水（quota_transaction）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 流水 ID |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 类型 |
| `txType` | string (GRANT\\|RESERVE\\|SETTLE\\|RELEASE\\|REFUND\\|EXPIRE\\|ADMIN_ADJUST) | 是 | 流水类型 |
| `amount` | int64 | 是 | 变动量（正负号表示增减） |
| `balanceAfter` | int64 | 是 | 变动后余额 |
| `refType` | string | 否 | 关联对象类型（MESSAGE / SUBSCRIPTION / ADMIN） |
| `refId` | int64 | 否 | 关联对象 ID |
| `remark` | string | 否 | 备注 |
| `createdAt` | string `date-time` | 是 | 发生时间 |

### QuotaTransactionList

流水列表（游标分页，倒序）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<QuotaTransactionDto> | 是 | 流水 |
| `nextCursor` | string | 否 | 下一页游标 |
| `hasMore` | boolean | 是 | 是否还有更多 |

### UsageSummaryDto

用量汇总（按日聚合 model_usage）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `from` | string `date` | 是 | 统计开始日期 |
| `to` | string `date` | 是 | 统计结束日期 |
| `requestCount` | int64 | 是 | 调用次数 |
| `promptTokens` | int64 | 是 | 输入 token 合计 |
| `completionTokens` | int64 | 是 | 输出 token 合计 |
| `totalTokens` | int64 | 是 | 总 token |
| `estimatedCost` | number | 是 | 估算成本（币种见 currency） |
| `currency` | string | 否 | 币种 |
| `failureRate` | number | 否 | 失败率 0~1 |

### UsageByModelDto

按模型的用量

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `modelCode` | string | 是 | 模型 code |
| `modelName` | string | 是 | 模型名 |
| `requestCount` | int64 | 是 | 调用次数 |
| `totalTokens` | int64 | 是 | 总 token |
| `estimatedCost` | number | 是 | 估算成本 |

### UsageByModelList

按模型用量列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<UsageByModelDto> | 是 | 按模型 |

### PlanDto

订阅套餐（subscription_plan）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 套餐 code |
| `name` | string | 是 | 名称 |
| `tier` | string | 是 | 档位 |
| `priceMonthly` | number | 是 | 月付价格 |
| `priceYearly` | number | 否 | 年付价格 |
| `currency` | string | 是 | 币种 |
| `monthlyTokenQuota` | int64 | 是 | 每月 token 额度 |
| `storageQuotaBytes` | int64 | 是 | 存储配额 |
| `knowledgeDocLimit` | int32 | 是 | 知识文档上限 |
| `agentLimit` | int32 | 是 | Agent 上限 |
| `features` | object | 否 | 特性开关（byok_enabled / tts_enabled / export_enabled 等） |

### PlanList

套餐列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<PlanDto> | 是 | 套餐 |

### AdminPlanDto

后台套餐视图（PlanDto 之上补 id/status/sortOrder，供后台按 id 编辑并显示上下架与排序）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 套餐 ID |
| `code` | string | 是 | 套餐 code |
| `name` | string | 是 | 名称 |
| `tier` | string | 否 | 档位 |
| `priceMonthly` | number | 是 | 月付价格 |
| `priceYearly` | number | 否 | 年付价格 |
| `currency` | string | 是 | 币种 |
| `monthlyTokenQuota` | int64 | 是 | 每月 token 额度 |
| `storageQuotaBytes` | int64 | 是 | 存储配额 |
| `knowledgeDocLimit` | int32 | 是 | 知识文档上限 |
| `agentLimit` | int32 | 是 | Agent 上限 |
| `features` | object | 否 | 特性开关（byok_enabled / tts_enabled / export_enabled 等） |
| `status` | string (ACTIVE\\|DISABLED) | 是 | 状态 |
| `sortOrder` | int32 | 是 | 排序（越小越靠前） |

### AdminPlanList

后台套餐列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AdminPlanDto> | 是 | 套餐 |

### SubscriptionDto

订阅（subscription）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 订阅 ID |
| `planCode` | string | 是 | 套餐 code |
| `planName` | string | 是 | 套餐名 |
| `status` | string (ACTIVE\\|PAST_DUE\\|CANCELLED\\|EXPIRED) | 是 | 状态 |
| `billingCycle` | string (MONTHLY\\|YEARLY) | 是 | 计费周期 |
| `currentPeriodStart` | string `date-time` | 是 | 当前周期开始 |
| `currentPeriodEnd` | string `date-time` | 是 | 当前周期结束 |
| `autoRenew` | boolean | 是 | 是否自动续费 |
| `cancelledAt` | string `date-time` | 否 | 取消时间 |
| `entitlements` | object | 否 | 当前生效的权益键值 |

### SubscriptionChangeRequest

变更订阅

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `planCode` | string | 是 | 目标套餐 code |
| `billingCycle` | string (MONTHLY\\|YEARLY) | 是 | 计费周期 |
| `idempotencyKey` | string | 否 | 客户端幂等键（1 小时内重复提交返回同一结果） |

### AdminLoginRequest

管理员登录

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `username` | string | 是 | 管理员账号 |
| `password` | string `password` | 是 | 密码 |
| `totpCode` | string | 否 | 动态验证码（已启用 TOTP 时必填，6 位） |

### AdminLoginResponse

管理员登录结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `accessToken` | string | 是 | JWT，aud=ADMIN，有效期 900s（独立密钥） |
| `refreshToken` | string | 是 | refresh token，有效期 8 小时 |
| `expiresIn` | int32 | 是 | accessToken 有效期（秒） |
| `admin` | object | 是 | 管理员信息 |

### AdminMeDto

当前管理员（GET /admin/me）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 管理员 ID |
| `username` | string | 是 | 账号 |
| `displayName` | string | 是 | 显示名 |
| `roles` | array<string> | 是 | 角色 code |
| `permissions` | array<string> | 是 | 权限码（按钮级守卫用） |
| `totpEnabled` | boolean | 是 | 是否启用 TOTP |
| `lastLoginAt` | string `date-time` | 否 | 最后登录时间 |

### AdminAccountDto

管理员账号（admin_account）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 管理员 ID |
| `username` | string | 是 | 账号 |
| `displayName` | string | 是 | 显示名 |
| `email` | string | 否 | 邮箱（脱敏） |
| `roles` | array<string> | 是 | 角色 code |
| `status` | string (ACTIVE\\|DISABLED\\|LOCKED) | 是 | 状态 |
| `totpEnabled` | boolean | 是 | 是否启用 TOTP |
| `lastLoginAt` | string `date-time` | 否 | 最后登录 |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### AdminPasswordChangeRequest

修改管理员密码

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `oldPassword` | string `password` | 是 | 当前密码 |
| `newPassword` | string `password` | 是 | 新密码：≥12 位且含大小写字母、数字、符号中的三类 |
| `totpCode` | string | 否 | 动态验证码（已启用时必填） |

### AdminUserDto

后台用户视图（**仅元数据，无聊天/记忆内容**，C7/D-011）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 用户 ID |
| `tenantId` | int64 | 是 | 租户 ID |
| `email` | string | 是 | 邮箱（按权限脱敏） |
| `displayName` | string | 是 | 显示名 |
| `status` | string (ACTIVE\\|LOCKED\\|DISABLED\\|PENDING_DELETION) | 是 | 状态 |
| `planCode` | string | 是 | 套餐 code |
| `agentCount` | int32 | 是 | Agent 数 |
| `deviceCount` | int32 | 是 | 设备数 |
| `messageCount` | int64 | 否 | 累计消息数（仅计数，不含内容） |
| `tokenUsedThisMonth` | int64 | 否 | 本月 token 用量 |
| `registeredAt` | string `date-time` | 是 | 注册时间 |
| `lastLoginAt` | string `date-time` | 否 | 最后登录 |
| `recentErrorCodes` | array<ErrorCountDto> | 否 | 最近错误码统计（最多 5 项） |

### ErrorCountDto

错误码计数

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 业务码 |
| `count` | int64 | 是 | 次数 |

### AdminUserList

后台用户列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AdminUserDto> | 是 | 用户 |
| `total` | int64 | 是 | 总数（后台允许 COUNT，需配合索引） |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### UserStatusUpdateRequest

变更用户状态（封禁/解封）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `status` | string (ACTIVE\\|DISABLED) | 是 | 目标状态（V1 仅支持 ACTIVE / DISABLED） |
| `reason` | string | 是 | 操作原因，≥5 字符（必填，进审计） |
| `revokeSessions` | boolean | 否 | 是否立即吊销全部会话（封禁时建议 true，否则最长 15 分钟仍可访问） |

### QuotaAdjustRequest

后台调整额度

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 额度类型 |
| `amount` | int64 | 是 | 调整量（正数增加，负数扣减，不可为 0） |
| `reason` | string | 是 | 操作原因，≥5 字符（必填） |
| `expireAt` | string `date-time` | 否 | 本次发放的过期时间（不传则随周期） |

### QuotaAdjustResponse

调整结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `transactionId` | int64 | 是 | 生成的额度流水 ID |
| `newBalance` | int64 | 是 | 调整后可用额度 |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 额度类型 |

### AdminDeviceDto

后台设备视图

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 设备记录 ID |
| `deviceId` | string | 是 | 设备指纹 |
| `platform` | string (ANDROID\\|IOS\\|WEB\\|DESKTOP) | 是 | 平台 |
| `deviceModel` | string | 否 | 机型 |
| `appVersion` | string | 否 | App 版本 |
| `lastActiveAt` | string `date-time` | 否 | 最后活跃 |
| `ipAddress` | string | 否 | 最近 IP（按权限脱敏） |
| `revoked` | boolean | 是 | 是否已吊销 |

### AdminDeviceList

后台设备列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AdminDeviceDto> | 是 | 设备 |

### ProviderDto

模型供应商（model_provider）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | ID |
| `code` | string | 是 | code，如 openai |
| `name` | string | 是 | 名称 |
| `protocol` | string (OPENAI\\|ANTHROPIC\\|GEMINI\\|CUSTOM) | 是 | 协议 |
| `baseUrl` | string | 是 | 基址 |
| `apiPath` | string | 否 | 调用路径 |
| `authType` | string (BEARER\\|HEADER\\|QUERY) | 否 | 鉴权方式 |
| `timeoutMs` | int32 | 否 | 超时（毫秒） |
| `maxRetries` | int32 | 否 | 最大重试 |
| `supportsStream` | boolean | 否 | 是否支持流式 |
| `status` | string | 是 | 状态 |
| `sortOrder` | int32 | 否 | 排序 |

### ProviderList

供应商列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ProviderDto> | 是 | 供应商 |

### ProviderUpsertRequest

新建/更新供应商（**不接受密钥明文**，密钥走环境变量）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 否 | code（创建后不可改） |
| `name` | string | 否 | 名称 |
| `protocol` | string (OPENAI\\|ANTHROPIC\\|GEMINI\\|CUSTOM) | 否 | 协议 |
| `baseUrl` | string | 否 | 基址 |
| `apiPath` | string | 否 | 调用路径 |
| `authType` | string (BEARER\\|HEADER\\|QUERY) | 否 | 鉴权方式 |
| `timeoutMs` | int32 | 否 | 超时（毫秒），1000~300000 |
| `maxRetries` | int32 | 否 | 最大重试，0~5 |
| `supportsStream` | boolean | 否 | 是否支持流式 |
| `status` | string | 否 | 状态 |
| `sortOrder` | int32 | 否 | 排序 |

### AdminModelDto

后台模型视图（含价格与状态）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 模型 ID |
| `providerCode` | string | 是 | 供应商 code |
| `code` | string | 是 | 模型 code |
| `displayName` | string | 是 | 展示名 |
| `upstreamName` | string | 是 | 上游模型名 |
| `modelType` | string (CHAT\\|EMBEDDING\\|ASR\\|TTS\\|IMAGE) | 是 | 类型 |
| `contextWindow` | int32 | 是 | 上下文窗口 |
| `maxOutputTokens` | int32 | 是 | 最大输出 |
| `inputPricePer1k` | number | 否 | 输入单价 |
| `outputPricePer1k` | number | 否 | 输出单价 |
| `currency` | string | 否 | 币种 |
| `isPlatform` | boolean | 是 | 是否平台提供 |
| `isDefault` | boolean | 是 | 是否默认 |
| `status` | string (ACTIVE\\|DISABLED\\|DEPRECATED) | 是 | 状态 |
| `capabilities` | array<ModelCapabilityDto> | 否 | 能力 |

### AdminModelList

后台模型列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AdminModelDto> | 是 | 模型 |

### AdminModelUpsertRequest

新建/更新模型

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `providerCode` | string | 否 | 供应商 code |
| `code` | string | 否 | 模型 code（创建后不可改） |
| `displayName` | string | 否 | 展示名 |
| `upstreamName` | string | 否 | 上游模型名 |
| `modelType` | string (CHAT\\|EMBEDDING\\|ASR\\|TTS\\|IMAGE) | 否 | 类型 |
| `contextWindow` | int32 | 否 | 上下文窗口 |
| `maxOutputTokens` | int32 | 否 | 最大输出 |
| `inputPricePer1k` | number | 否 | 输入单价 |
| `outputPricePer1k` | number | 否 | 输出单价 |
| `currency` | string | 否 | 币种 |
| `isPlatform` | boolean | 否 | 是否平台提供 |
| `isDefault` | boolean | 否 | 是否默认 |
| `status` | string (ACTIVE\\|DISABLED\\|DEPRECATED) | 否 | 状态 |
| `capabilities` | array<ModelCapabilityInput> | 否 | 能力列表（全量替换） |

### ModelCapabilityInput

能力输入

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `capability` | string | 是 | 能力项 |
| `level` | string (FULL\\|PARTIAL\\|NONE) | 是 | 支持程度 |
| `remark` | string | 否 | 备注 |

### ModelTestRequest

模型连通性测试

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `prompt` | string | 否 | 测试提示词（默认 'ping'） |
| `credentialMode` | string (PLATFORM\\|BYOK) | 否 | 使用平台 Key 还是指定用户 Key |

### ModelTestResult

模型测试结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `ok` | boolean | 是 | 是否成功 |
| `httpStatus` | int32 | 否 | 上游 HTTP 状态 |
| `latencyMs` | int32 | 否 | 往返耗时（毫秒） |
| `normalizedError` | string | 否 | 归一化错误码（成功时为空） |
| `rawError` | string | 否 | 原始错误摘要（**已脱敏，不含密钥**） |
| `replyPreview` | string | 否 | 回复前 100 字 |

### ModelFailureDto

调用失败记录（model_usage.status='FAILED' 视图）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 记录 ID |
| `modelCode` | string | 是 | 模型 code |
| `userId` | int64 | 是 | 用户 ID |
| `errorCode` | string | 是 | 错误码 |
| `latencyMs` | int32 | 是 | 耗时 |
| `requestId` | string | 是 | 请求追踪 ID |
| `createdAt` | string `date-time` | 是 | 发生时间 |

### ModelFailureList

失败记录列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ModelFailureDto> | 是 | 记录 |
| `total` | int64 | 是 | 总数 |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### ConfigItemDto

配置项（system_config，is_secret 的值永不返回）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `configKey` | string | 是 | 配置键，如 data.retention_audit_days |
| `configValue` | string | 是 | 配置值（is_secret=true 时为 '***'） |
| `valueType` | string (STRING\\|NUMBER\\|BOOLEAN\\|JSON) | 是 | 类型 |
| `groupName` | string | 否 | 分组 |
| `description` | string | 否 | 说明 |
| `isSecret` | boolean | 是 | 是否密钥类（值不回显） |
| `editable` | boolean | 是 | 是否允许接口修改 |
| `updatedAt` | string `date-time` | 否 | 更新时间 |

### ConfigList

配置列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ConfigItemDto> | 是 | 配置项 |

### ConfigUpdateRequest

更新配置（支持批量）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ConfigPatchItem> | 是 | 要更新的项 |
| `reason` | string | 是 | 变更原因，≥5 字符（必填，进 system_config_history） |

### ConfigPatchItem

单个配置变更

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `configKey` | string | 是 | 配置键 |
| `configValue` | string | 是 | 新值 |

### ConfigHistoryDto

配置变更历史（system_config_history）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 记录 ID |
| `configKey` | string | 是 | 配置键 |
| `oldValue` | string | 否 | 旧值（is_secret 为 '***'） |
| `newValue` | string | 是 | 新值（is_secret 为 '***'） |
| `changedBy` | int64 | 是 | 操作人 |
| `changeReason` | string | 否 | 变更原因 |
| `requestId` | string | 否 | 请求追踪 ID |
| `createdAt` | string `date-time` | 是 | 变更时间 |

### ConfigHistoryList

配置变更历史列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<ConfigHistoryDto> | 是 | 记录 |
| `total` | int64 | 是 | 总数 |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### SecurityPolicyDto

安全策略（映射到 system_config.security.* 若干键）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `passwordMinLength` | int32 | 是 | 密码最小长度（默认 10） |
| `passwordRequireLetterDigit` | boolean | 是 | 必须含字母与数字 |
| `loginFailLockThreshold` | int32 | 是 | 登录失败锁定阈值（默认 5） |
| `loginLockMinutes` | int32 | 是 | 锁定时长（分钟，默认 15） |
| `accessTokenTtlSeconds` | int32 | 是 | access token 有效期（默认 900） |
| `refreshTokenTtlDays` | int32 | 是 | refresh token 有效期（默认 30） |
| `adminSessionTtlHours` | int32 | 是 | 后台会话有效期（小时，默认 8） |
| `adminIpWhitelist` | array<string> | 否 | 后台 IP 白名单（空表示不限制） |
| `sensitiveOpRequireConfirm` | boolean | 是 | 敏感操作二次确认 |

### DashboardOverviewDto

数据总览（A-10）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `userTotal` | int64 | 是 | 用户总数 |
| `userActiveToday` | int64 | 是 | 今日活跃用户 |
| `agentTotal` | int64 | 是 | Agent 总数 |
| `messageTotalToday` | int64 | 是 | 今日消息数 |
| `tokenUsedToday` | int64 | 是 | 今日 token 消耗 |
| `errorRateToday` | number | 是 | 今日错误率 0~1 |
| `jobFailedCount` | int32 | 是 | 失败任务数 |
| `pendingDeletionCount` | int32 | 是 | 待执行注销数 |

### HealthDto

系统运行状态（A-11）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `status` | string (UP\\|DEGRADED\\|DOWN) | 是 | 总体状态 |
| `components` | array<HealthComponentDto> | 是 | 组件状态 |
| `checkedAt` | string `date-time` | 是 | 检查时间 |

### HealthComponentDto

组件状态

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `name` | string | 是 | 组件名（postgres / redis / object-storage / model-gateway） |
| `status` | string (UP\\|DEGRADED\\|DOWN) | 是 | 状态 |
| `latencyMs` | int32 | 否 | 探测耗时 |
| `message` | string | 否 | 说明 |

### JobDto

异步任务（async_job，**不含 payload 正文**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 任务 ID |
| `jobType` | string (MEMORY_EXTRACT\\|CONV_SUMMARY\\|DOC_PARSE\\|DOC_EMBED\\|MEMORY_EMBED\\|ASR\\|TTS\\|MEDIA_CLEANUP\\|DELETION) | 是 | 任务类型 |
| `status` | string (PENDING\\|RUNNING\\|SUCCESS\\|FAILED\\|DEAD\\|CANCELLED) | 是 | 状态 |
| `attempts` | int32 | 是 | 已尝试次数 |
| `maxAttempts` | int32 | 是 | 最大尝试次数 |
| `tenantId` | int64 | 否 | 租户 ID |
| `userId` | int64 | 否 | 用户 ID |
| `scheduledAt` | string `date-time` | 否 | 计划执行时间 |
| `startedAt` | string `date-time` | 否 | 开始时间 |
| `finishedAt` | string `date-time` | 否 | 结束时间 |
| `errorMessage` | string | 否 | 错误摘要（**已脱敏，无正文**） |
| `createdAt` | string `date-time` | 是 | 创建时间 |

### JobList

任务列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<JobDto> | 是 | 任务 |
| `total` | int64 | 是 | 总数 |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### JobDetailDto

任务详情（含执行日志，仍不含 payload 正文）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `job` | object | 是 | 任务 |
| `payloadKeys` | array<string> | 否 | payload 的键名（只给键，不给值） |
| `executions` | array<JobExecutionDto> | 否 | 执行日志 |

### JobExecutionDto

任务执行日志（job_execution_log）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `attemptNo` | int32 | 是 | 第几次尝试 |
| `workerId` | string | 是 | 执行者标识 |
| `status` | string (RUNNING\\|SUCCESS\\|FAILED) | 是 | 状态 |
| `durationMs` | int32 | 否 | 耗时 |
| `errorMessage` | string | 否 | 错误摘要 |
| `stackDigest` | string | 否 | 堆栈摘要哈希（**不返回堆栈原文**） |
| `startedAt` | string `date-time` | 是 | 开始时间 |

### AuditLogDto

审计日志（audit_log，**detail 已脱敏**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 日志 ID |
| `actorType` | string (USER\\|ADMIN\\|SYSTEM) | 是 | 操作者类型 |
| `actorId` | int64 | 否 | 操作者 ID |
| `actorName` | string | 否 | 操作者名称（脱敏） |
| `action` | string | 是 | 动作，如 AGENT_CREATE / QUOTA_ADJUST / ACCOUNT_DELETED |
| `resourceType` | string | 否 | 资源类型 |
| `resourceId` | int64 | 否 | 资源 ID |
| `result` | string (SUCCESS\\|FAILURE\\|DENIED) | 是 | 结果 |
| `reason` | string | 否 | 原因（后台敏感操作必填） |
| `ipAddress` | string | 否 | 来源 IP（按权限脱敏） |
| `requestId` | string | 否 | 请求追踪 ID |
| `createdAt` | string `date-time` | 是 | 发生时间 |

### AuditLogList

审计列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AuditLogDto> | 是 | 日志 |
| `total` | int64 | 是 | 总数 |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### AuditLogDetailDto

审计详情（detail 字段已按白名单裁剪）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `log` | object | 是 | 日志 |
| `detail` | object | 否 | 结构化细节（**禁止含聊天/记忆正文**） |
| `userAgent` | string | 否 | 客户端 UA |

### AccountDeletionRequest

账号注销申请

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `password` | string `password` | 是 | 当前密码（二次确认） |
| `reason` | string | 否 | 注销原因（可选，仅用于产品改进，脱敏后统计） |

### AccountDeletionResponse

注销申请受理结果

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `requestId` | int64 | 是 | 申请 ID |
| `status` | string (COOLING\\|RUNNING\\|SUCCEEDED\\|FAILED\\|CANCELLED) | 是 | 状态 |
| `executeAt` | string `date-time` | 是 | 计划执行时间（默认 now+7d） |
| `cancellable` | boolean | 是 | 冷静期内是否可撤销 |

### ExportRequestView

数据导出申请状态（异步生成 JSON 包）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `requestId` | int64 | 是 | 导出任务 ID（async_job.id） |
| `status` | string (PROCESSING\\|READY\\|EXPIRED\\|FAILED) | 是 | 状态：生成中 / 可下载 / 已过期 / 失败 |
| `requestedAt` | string `date-time` | 是 | 发起时间 |
| `expiresAt` | string `date-time` | 否 | 产物保留到期时间（生成后 7 天） |
| `sizeBytes` | int64 | 否 | 导出包字节数 |
| `downloadUrl` | string | 否 | 预签名下载链接（仅 status=READY 且未过期时有值，有效期 10 分钟） |

### DeletionRequestDto

注销申请（后台视图）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 申请 ID |
| `userId` | int64 | 否 | 用户 ID（脱敏后为空） |
| `userEmail` | string | 否 | 用户邮箱（脱敏） |
| `scopeType` | string (ACCOUNT\\|CONVERSATION\\|MEMORY\\|MEMORY_RANGE) | 是 | 删除粒度 |
| `status` | string (COOLING\\|RUNNING\\|SUCCEEDED\\|FAILED\\|CANCELLED) | 是 | 状态 |
| `requestedAt` | string `date-time` | 是 | 申请时间 |
| `executeAt` | string `date-time` | 否 | 计划执行时间 |
| `startedAt` | string `date-time` | 否 | 开始执行 |
| `finishedAt` | string `date-time` | 否 | 完成时间 |
| `stepStatus` | object | 否 | 分步执行进度（表名 → DONE/FAILED/SKIPPED） |
| `errorMessage` | string | 否 | 失败原因 |

### DeletionRequestList

注销申请列表（服务端分页）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<DeletionRequestDto> | 是 | 申请 |
| `total` | int64 | 是 | 总数 |
| `page` | int32 | 是 | 当前页 |
| `size` | int32 | 是 | 每页大小 |

### QuotaRuleDto

额度与计费规则（billing_rule / credit_rule 的统一视图）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 规则 ID |
| `ruleType` | string (BILLING\\|CREDIT) | 是 | 规则类型：BILLING=按量计费，CREDIT=发放/赠送 |
| `code` | string | 是 | 规则 code（唯一） |
| `name` | string | 是 | 名称 |
| `unit` | string | 否 | 计费单位（如 1k_tokens / call / request） |
| `unitPrice` | number | 否 | 单价 |
| `currency` | string | 否 | 币种 |
| `triggerEvent` | string | 否 | 触发事件（CREDIT 专用，如 SUBSCRIBE / DAILY_LOGIN） |
| `amount` | int64 | 否 | 发放数量（CREDIT 专用） |
| `maxPerPeriod` | int64 | 否 | 每周期上限（CREDIT 专用） |
| `period` | string | 否 | 周期（CREDIT 专用） |
| `priority` | int32 | 否 | 优先级（数值越大越优先） |
| `effectiveFrom` | string `date-time` | 否 | 生效开始 |
| `effectiveTo` | string `date-time` | 否 | 生效结束（null 表示长期） |
| `status` | string (ACTIVE\\|DISABLED) | 是 | 状态 |
| `remark` | string | 否 | 备注 |

### QuotaRuleList

计费与赠送规则列表（BILLING + CREDIT 合并视图）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<QuotaRuleDto> | 是 | 规则 |

### QuotaRuleUpsertRequest

更新计费/赠送规则（按 code upsert，整批生效）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<QuotaRuleUpsertItem> | 是 | 规则列表（全量提交，未出现的 code 不受影响） |
| `reason` | string | 是 | 变更原因，≥5 字符（必填，进 audit_log） |

### QuotaRuleUpsertItem

单条规则变更

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `ruleType` | string (BILLING\\|CREDIT) | 是 | 规则类型 |
| `code` | string | 是 | 规则 code |
| `name` | string | 是 | 名称 |
| `unit` | string | 否 | 计费单位 |
| `unitPrice` | number | 否 | 单价 |
| `currency` | string | 否 | 币种 |
| `triggerEvent` | string | 否 | 触发事件 |
| `amount` | int64 | 否 | 发放数量 |
| `maxPerPeriod` | int64 | 否 | 每周期上限 |
| `period` | string | 否 | 周期 |
| `priority` | int32 | 否 | 优先级 |
| `effectiveFrom` | string `date-time` | 否 | 生效开始 |
| `effectiveTo` | string `date-time` | 否 | 生效结束 |
| `status` | string (ACTIVE\\|DISABLED) | 否 | 状态 |
| `remark` | string | 否 | 备注 |

### QuotaAnomalyDto

额度异常（负余额 / 超发 / 结算差异）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `accountId` | int64 | 是 | 额度账户 ID |
| `userId` | int64 | 是 | 用户 ID |
| `quotaType` | string (TOKEN\\|STORAGE\\|CALL) | 是 | 额度类型 |
| `anomalyType` | string (NEGATIVE_BALANCE\\|OVER_GRANT\\|SETTLE_MISMATCH) | 是 | 异常类型 |
| `balance` | int64 | 是 | 当前余额 |
| `expected` | int64 | 否 | 应有值（按流水推算） |
| `diff` | int64 | 否 | 差异值 |
| `detectedAt` | string `date-time` | 是 | 发现时间 |

### UsageAggregateDto

用量聚合行（按日 / 按模型 / 按用户）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `key` | string | 是 | 分组键（日期 / 模型 code / 用户 ID） |
| `day` | string `date` | 否 | 日期（groupBy=DAY 时有值） |
| `modelCode` | string | 否 | 模型 code（groupBy=MODEL 时有值） |
| `userId` | int64 | 否 | 用户 ID（groupBy=USER 时有值） |
| `requestCount` | int64 | 是 | 调用次数 |
| `promptTokens` | int64 | 是 | 输入 token |
| `completionTokens` | int64 | 是 | 输出 token |
| `totalTokens` | int64 | 是 | 总 token |
| `failureCount` | int64 | 否 | 失败次数 |
| `estimatedCost` | number | 是 | 估算成本 |
| `currency` | string | 否 | 币种 |

### RoleDto

后台角色（role）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 角色 ID |
| `code` | string | 是 | 角色 code，如 SUPER_ADMIN |
| `name` | string | 是 | 名称 |
| `description` | string | 否 | 说明 |
| `builtin` | boolean | 是 | 是否内置（内置角色不可删） |
| `permissions` | array<string> | 否 | 该角色的权限码集合 |

### PermissionDto

权限码（permission）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 是 | 权限码，如 admin:user:read |
| `name` | string | 是 | 名称 |
| `module` | string | 是 | 所属模块 |
| `action` | string (READ\\|WRITE\\|DELETE\\|EXECUTE\\|PUBLISH) | 是 | 动作 |
| `description` | string | 否 | 说明 |

### KnowledgeStorageDto

知识库存储统计（按空间聚合，**不含正文**）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `spaceId` | int64 | 是 | 空间 ID |
| `spaceName` | string | 是 | 空间名 |
| `agentId` | int64 | 是 | 所属 Agent |
| `docCount` | int32 | 是 | 文档数 |
| `chunkCount` | int32 | 是 | 切片数 |
| `totalBytes` | int64 | 是 | 占用字节 |
| `updatedAt` | string `date-time` | 否 | 最后更新 |

### CleanupTaskDto

媒体清理任务（media_cleanup_task，含前后计数 SQ-07）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | int64 | 是 | 任务 ID |
| `mediaId` | int64 | 是 | 媒体 ID |
| `reason` | string (EXPIRED\\|ORPHAN\\|USER_DELETED\\|ACCOUNT_DELETED\\|FAILED_UPLOAD) | 是 | 清理原因 |
| `status` | string (PENDING\\|RUNNING\\|SUCCESS\\|FAILED\\|DEAD\\|CANCELLED) | 是 | 状态 |
| `beforeCount` | int32 | 否 | 清理前引用计数 |
| `afterCount` | int32 | 否 | 清理后引用计数 |
| `executeAt` | string `date-time` | 否 | 计划执行时间 |
| `finishedAt` | string `date-time` | 否 | 完成时间 |
| `errorMessage` | string | 否 | 失败原因（已脱敏） |

### AdminCreateRequest

新建管理员账号（初始密码通过邮件发送，不经此接口）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `username` | string | 是 | 登录账号，4~64 位 |
| `displayName` | string | 是 | 显示名 |
| `email` | string `email` | 是 | 邮箱（接收初始密码） |
| `roleCodes` | array<string> | 是 | 角色 code 列表（至少一个） |
| `sendInvite` | boolean | 否 | 是否立即发送邀请邮件（默认 true） |

### AdminUpdateRequest

更新管理员账号

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `displayName` | string | 否 | 显示名 |
| `roleCodes` | array<string> | 否 | 角色 code 列表（全量替换） |
| `status` | string (ACTIVE\\|DISABLED) | 否 | 状态 |
| `reason` | string | 是 | 操作原因，≥5 字符（必填，进审计） |

### AdminPasswordResetRequest

重置管理员初始口令（仅超级管理员，需填原因）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `reason` | string | 是 | 操作原因，≥5 字符（必填，进审计） |

### AdminPasswordResetResponse

重置口令结果：一次性初始口令（明文，仅本端点返回，须当面/安全渠道转交）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `username` | string | 是 | 被重置管理员的登录名 |
| `initialPassword` | string | 是 | 新的一次性初始口令（24 位随机串，首次登录后应立即更换） |

### PlanUpsertRequest

新建/更新套餐（code 创建后不可改）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `code` | string | 否 | 套餐 code |
| `name` | string | 否 | 名称 |
| `tier` | string | 否 | 档位 |
| `priceMonthly` | number | 否 | 月付价格 |
| `priceYearly` | number | 否 | 年付价格 |
| `currency` | string | 否 | 币种 |
| `monthlyTokenQuota` | int64 | 否 | 每月 token 额度 |
| `storageQuotaBytes` | int64 | 否 | 存储配额 |
| `knowledgeDocLimit` | int32 | 否 | 知识文档上限 |
| `agentLimit` | int32 | 否 | Agent 上限 |
| `features` | object | 否 | 特性开关 |
| `status` | string (ACTIVE\\|DISABLED) | 否 | 状态 |
| `sortOrder` | int32 | 否 | 排序 |
| `reason` | string | 是 | 变更原因，≥5 字符（必填） |

### SecurityPolicyUpdateRequest

更新安全策略（只传要改的项）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `passwordMinLength` | int32 | 否 | 密码最小长度（8~64） |
| `passwordRequireLetterDigit` | boolean | 否 | 必须含字母与数字 |
| `loginFailLockThreshold` | int32 | 否 | 登录失败锁定阈值 |
| `loginLockMinutes` | int32 | 否 | 锁定时长（分钟） |
| `accessTokenTtlSeconds` | int32 | 否 | access token 有效期（秒） |
| `refreshTokenTtlDays` | int32 | 否 | refresh token 有效期（天） |
| `adminSessionTtlHours` | int32 | 否 | 后台会话有效期（小时） |
| `adminIpWhitelist` | array<string> | 否 | 后台 IP 白名单（空数组表示不限制） |
| `sensitiveOpRequireConfirm` | boolean | 否 | 敏感操作二次确认 |
| `reason` | string | 是 | 变更原因，≥5 字符（必填） |

### MediaCompleteRequest

媒体上传完成确认（服务端据此回源校验大小与校验和）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `size` | int64 | 是 | 实际字节数（必须与预签名声明一致） |
| `checksum` | string | 否 | 对象存储返回的 ETag 或 MD5 |
| `width` | int32 | 否 | 图片宽度（IMAGE 必填） |
| `height` | int32 | 否 | 图片高度（IMAGE 必填） |
| `durationMs` | int32 | 否 | 音频时长（AUDIO 必填） |

### DeletionExecuteRequest

后台立即执行注销（跳过冷静期）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `reason` | string | 是 | 执行原因，≥5 字符（必填，进审计） |
| `confirmSubjectHash` | string | 是 | 二次确认：需与目标的 subject_hash 一致（防误操作） |

### JobRetryRequest

重试异步任务

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `reason` | string | 是 | 重试原因，≥5 字符（必填，进审计） |
| `resetAttempts` | boolean | 否 | 是否把 attempts 重置为 0（默认 true） |

### PaymentCreateRequest

创建支付订单（金额由服务端按套餐价计算，客户端不能传金额）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `planCode` | string | 是 | 目标套餐 code |
| `billingCycle` | string (MONTHLY\\|YEARLY) | 是 | 计费周期 |
| `channel` | string (WECHAT\\|ALIPAY) | 是 | 支付渠道 |

### PaymentOrderDto

支付订单

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `orderNo` | string | 是 | 商户订单号 |
| `channel` | string (WECHAT\\|ALIPAY) | 是 | 支付渠道 |
| `status` | string (CREATED\\|PAID\\|CLOSED\\|FAILED) | 是 | 订单状态 |
| `amountCents` | int64 | 是 | 金额（分） |
| `currency` | string | 是 | 币种 |
| `planCode` | string | 是 | 目标套餐 code |
| `billingCycle` | string (MONTHLY\\|YEARLY) | 是 | 计费周期 |
| `subject` | string | 是 | 商品标题 |
| `payPayload` | string | 否 | 支付参数（微信 code_url / 支付宝 qr_code；已支付或失败时为空） |
| `expiresAt` | string `date-time` | 是 | 订单过期时间 |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `paidAt` | string `date-time` | 否 | 支付时间 |

### PaymentOrderList

我的支付订单列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<PaymentOrderDto> | 是 | 订单 |
| `total` | int64 | 是 | 总数 |

### AdminPaymentOrderDto

后台支付订单视图（补用户与渠道交易号，供排障）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `orderNo` | string | 是 | 商户订单号 |
| `userId` | int64 | 是 | 用户 ID |
| `username` | string | 否 | 用户名 |
| `channel` | string (WECHAT\\|ALIPAY) | 是 | 支付渠道 |
| `status` | string (CREATED\\|PAID\\|CLOSED\\|FAILED) | 是 | 订单状态 |
| `amountCents` | int64 | 是 | 金额（分） |
| `currency` | string | 是 | 币种 |
| `planCode` | string | 是 | 目标套餐 code |
| `billingCycle` | string (MONTHLY\\|YEARLY) | 是 | 计费周期 |
| `externalTradeNo` | string | 否 | 渠道交易号 |
| `failReason` | string | 否 | 失败原因 |
| `createdAt` | string `date-time` | 是 | 创建时间 |
| `paidAt` | string `date-time` | 否 | 支付时间 |

### AdminPaymentOrderList

后台支付订单列表

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | array<AdminPaymentOrderDto> | 是 | 订单 |
| `total` | int64 | 是 | 总数 |

