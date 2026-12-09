# DIEWEI API 调用示例

> 本文件由 `tools/api/gen_openapi.py` 生成，**请勿手工编辑**。
> 示例中的 token / ID / 时间均为占位值，不对应真实数据。

## 0. 公共约定

### 成功响应

```json
{
  "code": "0",
  "message": "成功",
  "data": {
    "messageId": 1024,
    "seq": 12,
    "assistantMessageId": 1025,
    "streamTicket": "st_9f1c2a7e4b8d",
    "streamUrl": "/api/v1/conversations/88/messages/stream?ticket=st_9f1c2a7e4b8d"
  },
  "requestId": "9f1c2a7e4b8d",
  "timestamp": 1764740000000
}
```

### 参数校验失败（`1001`）

```json
{
  "code": "1001",
  "message": "参数不合法",
  "data": {
    "fieldErrors": [
      {
        "field": "email",
        "message": "邮箱格式不正确"
      },
      {
        "field": "password",
        "message": "长度不能少于 10 位"
      }
    ]
  },
  "requestId": "9f1c2a7e4b8d",
  "timestamp": 1764740000000
}
```

### 限流（`1005`，HTTP 429）

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 60
X-Request-Id: 9f1c2a7e4b8d

{
  "code": "1005",
  "message": "请求过于频繁，请稍后再试",
  "data": {
    "retryAfterSeconds": 60,
    "scope": "USER"
  },
  "requestId": "9f1c2a7e4b8d",
  "timestamp": 1764740000000
}
```

### SSE 帧序列

```text
id: 1
event: meta
data: {"messageId":1025,"conversationId":88,"seq":13,"model":"gpt-4o-mini"}

id: 2
event: delta
data: {"text":"你"}

id: 3
event: delta
data: {"text":"好呀"}

:keepalive

id: 4
event: usage
data: {"inputTokens":812,"outputTokens":46,"estimated":false}

id: 5
event: done
data: {"finishReason":"stop","messageId":1025}
```

---

## POST `/api/v1/auth/register`

注册账号。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/register' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"email": "user@example.com", "password": "********", "displayName": "string"}'
```

请求体（`RegisterRequest`，仅列必填字段）：

```json
{
  "email": "user@example.com",
  "password": "********",
  "displayName": "string"
}
```

成功响应 `data`（`RegisterResponse`）：

```json
{
  "userId": 1,
  "tenantId": 1,
  "needEmailVerify": true,
  "verifyExpiresIn": 1
}
```

常见错误：`1101 EMAIL_ALREADY_REGISTERED`、`1102 PASSWORD_TOO_WEAK`、`1001 INVALID_PARAM`、`1005 RATE_LIMITED`、`1006 CONFLICT`。

## POST `/api/v1/auth/verify-email`

验证邮箱。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/verify-email' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"email": "user@example.com", "code": "string"}'
```

请求体（`VerifyEmailRequest`，仅列必填字段）：

```json
{
  "email": "user@example.com",
  "code": "string"
}
```

常见错误：`1108 VERIFY_CODE_INVALID`、`1109 VERIFY_CODE_EXPIRED`、`1001 INVALID_PARAM`、`1005 RATE_LIMITED`、`1004 NOT_FOUND`。

## POST `/api/v1/auth/resend-verification`

重发验证邮件。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/resend-verification' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"email": "user@example.com"}'
```

请求体（`ResendVerificationRequest`，仅列必填字段）：

```json
{
  "email": "user@example.com"
}
```

常见错误：`1005 RATE_LIMITED`、`1004 NOT_FOUND`、`1001 INVALID_PARAM`。

## POST `/api/v1/auth/login`

登录。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/login' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"email": "user@example.com", "password": "********"}'
```

请求体（`LoginRequest`，仅列必填字段）：

```json
{
  "email": "user@example.com",
  "password": "********"
}
```

成功响应 `data`（`LoginResponse`）：

```json
{
  "accessToken": "string",
  "refreshToken": "string",
  "expiresIn": 900,
  "tokenType": "string",
  "user": {}
}
```

常见错误：`1002 UNAUTHENTICATED`、`1005 RATE_LIMITED`、`1103 ACCOUNT_LOCKED`、`1104 ACCOUNT_DISABLED`、`1105 EMAIL_NOT_VERIFIED`。

## POST `/api/v1/auth/refresh`

刷新访问令牌。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/refresh' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"refreshToken": "string", "deviceId": "string"}'
```

请求体（`RefreshRequest`，仅列必填字段）：

```json
{
  "refreshToken": "string",
  "deviceId": "string"
}
```

成功响应 `data`（`TokenPair`）：

```json
{
  "accessToken": "string",
  "refreshToken": "string",
  "expiresIn": 900,
  "tokenType": "Bearer"
}
```

常见错误：`1106 REFRESH_TOKEN_INVALID`、`1107 REFRESH_TOKEN_REUSED`、`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`、`1005 RATE_LIMITED`。

## POST `/api/v1/auth/logout`

登出。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/logout' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`LogoutRequest`，仅列必填字段）：

```json
{}
```

常见错误：`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`。

## POST `/api/v1/auth/forgot-password`

找回密码——发送重置邮件。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/forgot-password' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"email": "user@example.com"}'
```

请求体（`ForgotPasswordRequest`，仅列必填字段）：

```json
{
  "email": "user@example.com"
}
```

常见错误：`1005 RATE_LIMITED`、`1001 INVALID_PARAM`。

## POST `/api/v1/auth/reset-password`

找回密码——重置。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/auth/reset-password' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"token": "string", "newPassword": "********"}'
```

请求体（`ResetPasswordRequest`，仅列必填字段）：

```json
{
  "token": "string",
  "newPassword": "********"
}
```

常见错误：`1110 RESET_TOKEN_INVALID`、`1102 PASSWORD_TOO_WEAK`、`1001 INVALID_PARAM`、`1005 RATE_LIMITED`。

## PUT `/api/v1/auth/password`

修改密码。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/auth/password' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"oldPassword": "********", "newPassword": "********"}'
```

请求体（`ChangePasswordRequest`，仅列必填字段）：

```json
{
  "oldPassword": "********",
  "newPassword": "********"
}
```

常见错误：`1907 PASSWORD_MISMATCH`、`1102 PASSWORD_TOO_WEAK`、`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`、`1005 RATE_LIMITED`。

## GET `/api/v1/auth/sessions`

查询登录会话列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/auth/sessions' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SessionList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/auth/sessions/{id}`

吊销指定会话。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/auth/sessions/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1111 SESSION_NOT_FOUND`、`1002 UNAUTHENTICATED`、`1004 NOT_FOUND`、`1003 FORBIDDEN`。

## DELETE `/api/v1/auth/sessions`

吊销全部会话。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/auth/sessions' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1002 UNAUTHENTICATED`。

## GET `/api/v1/me`

获取当前用户聚合信息。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/me' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MeResponse`）：

```json
{
  "user": {},
  "profile": {},
  "settings": {}
}
```

常见错误：`1002 UNAUTHENTICATED`、`1113 ACCOUNT_PENDING_DELETION`。

## PATCH `/api/v1/me/profile`

更新资料。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/me/profile' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`UserProfileUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`UserProfileDto`）：

```json
{
  "timezone": "Asia/Shanghai",
  "locale": "zh-CN"
}
```

常见错误：`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1801 MEDIA_NOT_FOUND`。

## GET `/api/v1/me/settings`

获取设置。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/me/settings' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`UserSettingDto`）：

```json
{
  "themeMode": "SYSTEM",
  "fontScale": 1.0,
  "language": "string",
  "notificationEnabled": true,
  "streamEnabled": true,
  "autoPlayTts": true,
  "memoryAutoSave": true,
  "memoryConfirmThreshold": 1.0,
  "contextMessageLimit": 1
}
```

常见错误：`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/me/settings`

更新设置。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/me/settings' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`UserSettingUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`UserSettingDto`）：

```json
{
  "themeMode": "SYSTEM",
  "fontScale": 1.0,
  "language": "string",
  "notificationEnabled": true,
  "streamEnabled": true,
  "autoPlayTts": true,
  "memoryAutoSave": true,
  "memoryConfirmThreshold": 1.0,
  "contextMessageLimit": 1
}
```

常见错误：`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1604 MODEL_NOT_AVAILABLE`。

## GET `/api/v1/me/models`

我的模型列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/me/models' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`UserModelList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## POST `/api/v1/me/models`

新建自定义模型。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/me/models' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"code": "string", "displayName": "string", "modelType": "CHAT"}'
```

请求体（`UserModelCreateRequest`，仅列必填字段）：

```json
{
  "code": "string",
  "displayName": "string",
  "modelType": "CHAT"
}
```

成功响应 `data`（`UserModelDto`）：

```json
{
  "id": 1,
  "code": "string",
  "displayName": "string",
  "modelType": "CHAT",
  "custom": true,
  "isDefault": true,
  "status": "ENABLED"
}
```

常见错误：`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1604 MODEL_NOT_AVAILABLE`、`1612 BYOK_NOT_ENABLED`。

## DELETE `/api/v1/me/models/{id}`

删除自定义模型。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/me/models/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1604 MODEL_NOT_AVAILABLE`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/devices`

注册或更新设备。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/devices' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"deviceId": "string", "platform": "ANDROID"}'
```

请求体（`DeviceRegisterRequest`，仅列必填字段）：

```json
{
  "deviceId": "string",
  "platform": "ANDROID"
}
```

成功响应 `data`（`DeviceDto`）：

```json
{
  "id": 1,
  "deviceId": "string",
  "platform": "ANDROID",
  "current": true,
  "revoked": true
}
```

常见错误：`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1112 DEVICE_NOT_FOUND`。

## GET `/api/v1/devices`

设备列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/devices' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DeviceList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/devices/{id}`

解绑设备。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/devices/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1112 DEVICE_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents`

Agent 列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AgentList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents`

创建 Agent。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"name": "string"}'
```

请求体（`AgentCreateRequest`，仅列必填字段）：

```json
{
  "name": "string"
}
```

成功响应 `data`（`AgentDto`）：

```json
{
  "id": 1,
  "name": "string",
  "status": "string",
  "isDefault": true,
  "totalMessages": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1201 AGENT_QUOTA_EXCEEDED`、`1205 AGENT_NAME_INVALID`、`1206 PERSONA_EMPTY`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}`

Agent 详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AgentDto`）：

```json
{
  "id": 1,
  "name": "string",
  "status": "string",
  "isDefault": true,
  "totalMessages": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/agents/{id}`

更新 Agent。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/agents/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`AgentUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`AgentDto`）：

```json
{
  "id": 1,
  "name": "string",
  "status": "string",
  "isDefault": true,
  "totalMessages": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1205 AGENT_NAME_INVALID`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/agents/{id}`

删除 Agent。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/agents/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`、`1006 CONFLICT`。

## POST `/api/v1/agents/{id}/archive`

归档 Agent。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/archive' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AgentDto`）：

```json
{
  "id": 1,
  "name": "string",
  "status": "string",
  "isDefault": true,
  "totalMessages": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1203 AGENT_ARCHIVED`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents/{id}/restore`

恢复已归档 Agent。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/restore' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AgentDto`）：

```json
{
  "id": 1,
  "name": "string",
  "status": "string",
  "isDefault": true,
  "totalMessages": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1201 AGENT_QUOTA_EXCEEDED`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/settings`

获取 Agent 运行参数。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/settings' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AgentSettingDto`）：

```json
{
  "agentId": 1,
  "temperature": 0.7,
  "maxOutputTokens": 2048,
  "historyMessageLimit": 20,
  "memoryEnabled": true,
  "knowledgeEnabled": true,
  "autoTtsEnabled": true,
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/agents/{id}/settings`

更新 Agent 运行参数。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/agents/{id}/settings' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`AgentSettingUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`AgentSettingDto`）：

```json
{
  "agentId": 1,
  "temperature": 0.7,
  "maxOutputTokens": 2048,
  "historyMessageLimit": 20,
  "memoryEnabled": true,
  "knowledgeEnabled": true,
  "autoTtsEnabled": true,
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1203 AGENT_ARCHIVED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/persona`

获取当前人格。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/persona' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PersonaDto`）：

```json
{
  "agentId": 1,
  "versionNo": 1,
  "isUserEdited": true,
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PUT `/api/v1/agents/{id}/persona`

保存人格（生成新版本）。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/agents/{id}/persona' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`PersonaUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`PersonaDto`）：

```json
{
  "agentId": 1,
  "versionNo": 1,
  "isUserEdited": true,
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1204 PERSONA_VERSION_CONFLICT`、`1206 PERSONA_EMPTY`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## GET `/api/v1/agents/{id}/persona/versions`

人格历史版本。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/persona/versions' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PersonaVersionList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents/{id}/persona/versions/{versionNo}/rollback`

回滚到指定版本。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/persona/versions/{versionNo}/rollback' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PersonaDto`）：

```json
{
  "agentId": 1,
  "versionNo": 1,
  "isUserEdited": true,
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/growth`

获取成长档案。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/growth' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`GrowthDto`）：

```json
{
  "agentId": 1,
  "interactionCount": 1,
  "memoryCount": 1,
  "knowledgeDocCount": 1,
  "familiarTopics": [],
  "lastUpdatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1207 GROWTH_NOT_AVAILABLE`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/conversations`

会话列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/conversations' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConversationList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1002 UNAUTHENTICATED`、`1202 AGENT_NOT_FOUND`。

## POST `/api/v1/conversations`

新建会话。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/conversations' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"agentId": 1}'
```

请求体（`ConversationCreateRequest`，仅列必填字段）：

```json
{
  "agentId": 1
}
```

成功响应 `data`（`ConversationDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "title": "string",
  "messageCount": 1,
  "lastSeq": 1,
  "status": "string",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1203 AGENT_ARCHIVED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/conversations/{id}`

会话详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/conversations/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConversationDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "title": "string",
  "messageCount": 1,
  "lastSeq": 1,
  "status": "string",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/conversations/{id}`

更新会话（重命名）。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/conversations/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`ConversationUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`ConversationDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "title": "string",
  "messageCount": 1,
  "lastSeq": 1,
  "status": "string",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1309 CONVERSATION_ARCHIVED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/conversations/{id}/archive`

归档会话。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/conversations/{id}/archive' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConversationDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "title": "string",
  "messageCount": 1,
  "lastSeq": 1,
  "status": "string",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/conversations/{id}/unarchive`

取消归档。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/conversations/{id}/unarchive' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConversationDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "title": "string",
  "messageCount": 1,
  "lastSeq": 1,
  "status": "string",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/conversations/{id}`

删除会话。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/conversations/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`、`1901 JOB_NOT_FOUND`。

## GET `/api/v1/conversations/{id}/messages`

消息列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/conversations/{id}/messages' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MessageList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/conversations/{id}/messages`

发送消息。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/conversations/{id}/messages' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d' \
  -H 'Content-Type: application/json' \
  -d '{"content": "string"}'
```

请求体（`SendMessageRequest`，仅列必填字段）：

```json
{
  "content": "string"
}
```

成功响应 `data`（`SendMessageResponse`）：

```json
{
  "messageId": 1,
  "seq": 1,
  "assistantMessageId": 1,
  "streamTicket": "string",
  "streamUrl": "string"
}
```

常见错误：`1301 CONVERSATION_NOT_FOUND`、`1307 MESSAGE_TOO_LONG`、`1308 CONTENT_BLOCKED`、`1309 CONVERSATION_ARCHIVED`、`1311 SEQ_CONFLICT`。

## GET `/api/v1/messages/{id}`

消息详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/messages/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MessageDto`）：

```json
{
  "id": 1,
  "conversationId": 1,
  "seq": 1,
  "role": "USER",
  "status": "PENDING",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/messages/{id}/cancel`

取消生成。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/messages/{id}/cancel' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MessageDto`）：

```json
{
  "id": 1,
  "conversationId": 1,
  "seq": 1,
  "role": "USER",
  "status": "PENDING",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1303 MESSAGE_NOT_CANCELLABLE`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/messages/{id}/regenerate`

重新生成助手回复。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/messages/{id}/regenerate' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`RegenerateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`SendMessageResponse`）：

```json
{
  "messageId": 1,
  "seq": 1,
  "assistantMessageId": 1,
  "streamTicket": "string",
  "streamUrl": "string"
}
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1702 QUOTA_EXHAUSTED`、`1604 MODEL_NOT_AVAILABLE`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## DELETE `/api/v1/messages/{id}`

删除单条消息。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/messages/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1312 MESSAGE_NOT_DELETABLE`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/memories`

记忆列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/memories' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MemoryList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents/{id}/memories`

手动新增记忆。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/memories' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"agentId": 1, "memoryType": "BASIC_PROFILE", "memoryContent": "string"}'
```

请求体（`MemoryCreateRequest`，仅列必填字段）：

```json
{
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string"
}
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1406 MEMORY_SLOT_DUPLICATE`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/memories/{id}`

记忆详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/memories/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/memories/{id}`

编辑记忆。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/memories/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`MemoryUpdateRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1404 MEMORY_LOCKED`、`1001 INVALID_PARAM`、`1006 CONFLICT`、`1003 FORBIDDEN`。

## DELETE `/api/v1/memories/{id}`

删除单条记忆。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/memories/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DeletionTaskDto`）：

```json
{
  "id": 1,
  "scopeType": "SINGLE_MEMORY",
  "status": "PENDING",
  "deletedMemoryCount": 1,
  "deletedMessageCount": 1,
  "deletedVectorCount": 1
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1407 MEMORY_DELETION_IN_PROGRESS`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents/{id}/memories/search`

语义检索记忆。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/memories/search' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"agentId": 1, "query": "string"}'
```

请求体（`MemorySearchRequest`，仅列必填字段）：

```json
{
  "agentId": 1,
  "query": "string"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1509 EMBEDDING_FAILED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/agents/{id}/memories/lock`

锁定/解锁记忆。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/agents/{id}/memories/lock' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"memoryIds": [], "locked": true}'
```

请求体（`MemoryLockRequest`，仅列必填字段）：

```json
{
  "memoryIds": [],
  "locked": true
}
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/memories/pending`

待确认记忆列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/memories/pending' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PendingMemoryList`）：

```json
{
  "items": []
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/memories/{id}/confirm`

确认记忆。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/memories/{id}/confirm' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`MemoryConfirmRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1405 MEMORY_CONFIRMATION_EXPIRED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/memories/{id}/reject`

拒绝记忆。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/memories/{id}/reject' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MemoryDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "memoryType": "BASIC_PROFILE",
  "memoryContent": "string",
  "confidence": 1.0,
  "layerType": "WORKING",
  "factStatus": "ACTIVE",
  "confirmationStatus": "AUTO_SAVED",
  "sourceType": "MESSAGE",
  "isLocked": true,
  "isSensitive": true,
  "reinforceCount": 1,
  "versionNo": 1,
  "createdAt": "2026-12-03T05:21:00Z",
  "updatedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1401 MEMORY_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/memories/conflicts`

冲突列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/memories/conflicts' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConflictList`）：

```json
{
  "items": []
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/memories/conflicts/{id}/resolve`

裁决冲突。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/memories/conflicts/{id}/resolve' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"winnerMemoryId": 1, "decision": "KEEP_EXISTING"}'
```

请求体（`ResolveConflictRequest`，仅列必填字段）：

```json
{
  "winnerMemoryId": 1,
  "decision": "KEEP_EXISTING"
}
```

成功响应 `data`（`ConflictDto`）：

```json
{
  "id": 1,
  "conflictType": "VALUE_DIFF",
  "existing": {},
  "incoming": {},
  "resolution": "PENDING",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1402 MEMORY_CONFLICT_NOT_FOUND`、`1403 MEMORY_ALREADY_RESOLVED`、`1401 MEMORY_NOT_FOUND`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## POST `/api/v1/memory-deletion-tasks`

发起记忆删除任务。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/memory-deletion-tasks' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"agentId": 1, "scopeType": "SINGLE_MEMORY"}'
```

请求体（`DeletionTaskCreateRequest`，仅列必填字段）：

```json
{
  "agentId": 1,
  "scopeType": "SINGLE_MEMORY"
}
```

成功响应 `data`（`DeletionTaskDto`）：

```json
{
  "id": 1,
  "scopeType": "SINGLE_MEMORY",
  "status": "PENDING",
  "deletedMemoryCount": 1,
  "deletedMessageCount": 1,
  "deletedVectorCount": 1
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1407 MEMORY_DELETION_IN_PROGRESS`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/memory-deletion-tasks/{id}`

查询删除任务。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/memory-deletion-tasks/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DeletionTaskDto`）：

```json
{
  "id": 1,
  "scopeType": "SINGLE_MEMORY",
  "status": "PENDING",
  "deletedMemoryCount": 1,
  "deletedMessageCount": 1,
  "deletedVectorCount": 1
}
```

常见错误：`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/memory-deletion-tasks`

删除任务列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/memory-deletion-tasks' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1002 UNAUTHENTICATED`。

## GET `/api/v1/knowledge/spaces`

知识空间列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/knowledge/spaces' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SpaceList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## POST `/api/v1/knowledge/spaces`

新建知识空间。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/knowledge/spaces' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"agentId": 1, "name": "string"}'
```

请求体（`SpaceCreateRequest`，仅列必填字段）：

```json
{
  "agentId": 1,
  "name": "string"
}
```

成功响应 `data`（`SpaceDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "name": "string",
  "docCount": 1,
  "chunkCount": 1,
  "totalBytes": 1,
  "status": "ACTIVE",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/knowledge/spaces/{id}`

空间详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/knowledge/spaces/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SpaceDto`）：

```json
{
  "id": 1,
  "agentId": 1,
  "name": "string",
  "docCount": 1,
  "chunkCount": 1,
  "totalBytes": 1,
  "status": "ACTIVE",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1501 SPACE_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/knowledge/spaces/{id}`

删除空间。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/knowledge/spaces/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1501 SPACE_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`、`1901 JOB_NOT_FOUND`。

## GET `/api/v1/knowledge/spaces/{id}/documents`

文档列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/knowledge/spaces/{id}/documents' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DocumentList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1501 SPACE_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/knowledge/documents/presign`

申请文档上传预签名。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/knowledge/documents/presign' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"spaceId": 1, "fileName": "string", "size": 1, "mime": "string"}'
```

请求体（`PresignRequest`，仅列必填字段）：

```json
{
  "spaceId": 1,
  "fileName": "string",
  "size": 1,
  "mime": "string"
}
```

成功响应 `data`（`PresignResponse`）：

```json
{
  "documentId": 1,
  "uploadUrl": "string",
  "expiresIn": 300,
  "method": "PUT"
}
```

常见错误：`1501 SPACE_NOT_FOUND`、`1503 DOCUMENT_TYPE_UNSUPPORTED`、`1504 DOCUMENT_TOO_LARGE`、`1505 SPACE_DOC_LIMIT_EXCEEDED`、`1506 SPACE_STORAGE_LIMIT_EXCEEDED`。

## POST `/api/v1/knowledge/documents/{id}/complete`

上传完成确认。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/knowledge/documents/{id}/complete' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`CompleteUploadRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`DocumentDto`）：

```json
{
  "id": 1,
  "spaceId": 1,
  "fileName": "string",
  "fileExt": "string",
  "mimeType": "string",
  "fileSize": 1,
  "status": "UPLOADING",
  "chunkCount": 1,
  "tokenCount": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1502 DOCUMENT_NOT_FOUND`、`1507 DOCUMENT_NOT_UPLOADED`、`1510 DOCUMENT_STATE_INVALID`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## GET `/api/v1/knowledge/documents/{id}`

文档详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/knowledge/documents/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DocumentDto`）：

```json
{
  "id": 1,
  "spaceId": 1,
  "fileName": "string",
  "fileExt": "string",
  "mimeType": "string",
  "fileSize": 1,
  "status": "UPLOADING",
  "chunkCount": 1,
  "tokenCount": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1502 DOCUMENT_NOT_FOUND`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/knowledge/documents/{id}`

删除文档。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/knowledge/documents/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1502 DOCUMENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/knowledge/documents/{id}/reindex`

重建索引。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/knowledge/documents/{id}/reindex' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DocumentDto`）：

```json
{
  "id": 1,
  "spaceId": 1,
  "fileName": "string",
  "fileExt": "string",
  "mimeType": "string",
  "fileSize": 1,
  "status": "UPLOADING",
  "chunkCount": 1,
  "tokenCount": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1502 DOCUMENT_NOT_FOUND`、`1510 DOCUMENT_STATE_INVALID`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/knowledge/search`

知识库检索。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/knowledge/search' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"spaceId": 1, "query": "string"}'
```

请求体（`KnowledgeSearchRequest`，仅列必填字段）：

```json
{
  "spaceId": 1,
  "query": "string"
}
```

常见错误：`1501 SPACE_NOT_FOUND`、`1509 EMBEDDING_FAILED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/media/presign`

申请媒体上传预签名。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/media/presign' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"type": "IMAGE", "mime": "string", "size": 1}'
```

请求体（`MediaPresignRequest`，仅列必填字段）：

```json
{
  "type": "IMAGE",
  "mime": "string",
  "size": 1
}
```

成功响应 `data`（`MediaPresignResponse`）：

```json
{
  "assetId": 1,
  "uploadUrl": "string",
  "expiresIn": 300,
  "method": "PUT"
}
```

常见错误：`1802 MEDIA_TYPE_UNSUPPORTED`、`1803 MEDIA_TOO_LARGE`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/media/{id}/complete`

媒体上传完成确认。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/media/{id}/complete' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"size": 1}'
```

请求体（`MediaCompleteRequest`，仅列必填字段）：

```json
{
  "size": 1
}
```

成功响应 `data`（`MediaDto`）：

```json
{
  "id": 1,
  "mediaType": "IMAGE",
  "mimeType": "string",
  "fileSize": 1,
  "status": "PENDING",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1804 MEDIA_NOT_UPLOADED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/media/{id}`

媒体详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/media/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`MediaDto`）：

```json
{
  "id": 1,
  "mediaType": "IMAGE",
  "mimeType": "string",
  "fileSize": 1,
  "status": "PENDING",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1805 MEDIA_EXPIRED`、`1004 NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## DELETE `/api/v1/media/{id}`

删除媒体。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/media/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1809 MEDIA_REFERENCED`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/media/{id}/analyze`

图片分析（同步）。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/media/{id}/analyze' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`AnalyzeRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`AnalysisDto`）：

```json
{
  "id": 1,
  "mediaId": 1,
  "analysisType": "DESCRIBE",
  "resultText": "string",
  "modelCode": "string",
  "latencyMs": 1,
  "status": "SUCCESS"
}
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1805 MEDIA_EXPIRED`、`1604 MODEL_NOT_AVAILABLE`、`1605 MODEL_LACKS_VISION`、`1603 MODEL_UPSTREAM_TIMEOUT`。

## GET `/api/v1/media/{id}/analysis`

查询图片分析历史。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/media/{id}/analysis' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/media/{id}/transcribe`

提交音频转写任务。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/media/{id}/transcribe' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`TranscribeRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`TranscribeResponse`）：

```json
{
  "jobId": 1,
  "audioJobId": 1,
  "status": "PENDING"
}
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1805 MEDIA_EXPIRED`、`1806 ASR_NOT_CONFIGURED`、`1802 MEDIA_TYPE_UNSUPPORTED`、`1001 INVALID_PARAM`。

## GET `/api/v1/media/{id}/transcription`

查询转写状态与结果。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/media/{id}/transcription' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`TranscriptDto`）：

```json
{
  "mediaId": 1,
  "text": "string",
  "language": "string",
  "durationMs": 1,
  "status": "SUCCESS"
}
```

常见错误：`1801 MEDIA_NOT_FOUND`、`1808 TRANSCRIBE_JOB_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/messages/{id}/speech`

为助手消息生成语音。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/messages/{id}/speech' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`SpeechRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`SpeechDto`）：

```json
{
  "messageId": 1,
  "status": "QUEUED"
}
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1807 TTS_NOT_CONFIGURED`、`1707 ENTITLEMENT_DENIED`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## GET `/api/v1/messages/{id}/speech`

查询语音生成结果。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/messages/{id}/speech' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SpeechDto`）：

```json
{
  "messageId": 1,
  "status": "QUEUED"
}
```

常见错误：`1302 MESSAGE_NOT_FOUND`、`1807 TTS_NOT_CONFIGURED`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/models`

可用模型列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/models' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ModelList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## GET `/api/v1/agents/{id}/model-configs`

Agent 模型绑定列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/agents/{id}/model-configs' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ModelConfigList`）：

```json
{
  "items": []
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## PATCH `/api/v1/agents/{id}/model-configs/{purpose}`

更新指定用途的模型绑定。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/agents/{id}/model-configs/{purpose}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"modelCode": "string"}'
```

请求体（`ModelSwitchRequest`，仅列必填字段）：

```json
{
  "modelCode": "string"
}
```

成功响应 `data`（`ModelConfigDto`）：

```json
{
  "purpose": "CHAT",
  "modelId": 1,
  "modelCode": "string",
  "credentialMode": "PLATFORM"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1604 MODEL_NOT_AVAILABLE`、`1601 APIKEY_INVALID`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## GET `/api/v1/api-keys`

API Key 列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/api-keys' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ApiKeyList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`。

## POST `/api/v1/api-keys`

添加 API Key。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/api-keys' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"apiKey": "********"}'
```

请求体（`ApiKeyCreateRequest`，仅列必填字段）：

```json
{
  "apiKey": "********"
}
```

成功响应 `data`（`ApiKeyDto`）：

```json
{
  "id": 1,
  "providerCode": "string",
  "keyAlias": "string",
  "masked": "string",
  "status": "UNVERIFIED",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1612 BYOK_NOT_ENABLED`、`1608 APIKEY_DUPLICATE`、`1610 PROVIDER_NOT_FOUND`、`1001 INVALID_PARAM`、`1003 FORBIDDEN`。

## DELETE `/api/v1/api-keys/{id}`

删除 API Key。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/api-keys/{id}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1609 APIKEY_NOT_FOUND`、`1003 FORBIDDEN`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/api-keys/{id}/test`

测试 API Key 连通性。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/api-keys/{id}/test' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ApiKeyTestResult`）：

```json
{
  "status": "VERIFIED"
}
```

常见错误：`1609 APIKEY_NOT_FOUND`、`1601 APIKEY_INVALID`、`1602 APIKEY_QUOTA`、`1603 MODEL_UPSTREAM_TIMEOUT`、`1611 MODEL_CIRCUIT_OPEN`。

## PATCH `/api/v1/agents/{id}/model`

切换 Agent 对话模型。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/agents/{id}/model' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"modelCode": "string"}'
```

请求体（`ModelSwitchRequest`，仅列必填字段）：

```json
{
  "modelCode": "string"
}
```

成功响应 `data`（`ModelSwitchResponse`）：

```json
{
  "modelCode": "string",
  "contextWindow": 1,
  "capabilities": [],
  "effectiveFrom": "NEXT_MESSAGE"
}
```

常见错误：`1202 AGENT_NOT_FOUND`、`1203 AGENT_ARCHIVED`、`1604 MODEL_NOT_AVAILABLE`、`1605 MODEL_LACKS_VISION`、`1601 APIKEY_INVALID`。

## GET `/api/v1/quota`

我的额度。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/quota' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`QuotaSummaryDto`）：

```json
{
  "canUseBYOK": true
}
```

常见错误：`1002 UNAUTHENTICATED`、`1701 QUOTA_ACCOUNT_NOT_FOUND`。

## GET `/api/v1/quota/transactions`

额度流水。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/quota/transactions' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`QuotaTransactionList`）：

```json
{
  "items": [],
  "hasMore": true
}
```

常见错误：`1002 UNAUTHENTICATED`、`1701 QUOTA_ACCOUNT_NOT_FOUND`。

## GET `/api/v1/admin/quota/accounts`

后台额度账户列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/quota/accounts' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/quota/transactions`

后台额度流水。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/quota/transactions' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/quota/rules`

额度与计费规则。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/quota/rules' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`QuotaRuleList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## PUT `/api/v1/admin/quota/rules`

更新计费/赠送规则。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/admin/quota/rules' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"items": [], "reason": "string"}'
```

请求体（`QuotaRuleUpsertRequest`，仅列必填字段）：

```json
{
  "items": [],
  "reason": "string"
}
```

成功响应 `data`（`QuotaRuleList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`2012 REASON_REQUIRED`、`1001 INVALID_PARAM`。

## GET `/api/v1/admin/quota/anomalies`

额度异常记录。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/quota/anomalies' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/usage/summary`

我的用量汇总。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/usage/summary' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`UsageSummaryDto`）：

```json
{
  "from": "2026-12-03",
  "to": "2026-12-03",
  "requestCount": 1,
  "promptTokens": 1,
  "completionTokens": 1,
  "totalTokens": 1,
  "estimatedCost": 1.0
}
```

常见错误：`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`。

## GET `/api/v1/usage/by-model`

我的用量（按模型）。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/usage/by-model' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`UsageByModelList`）：

```json
{
  "items": []
}
```

常见错误：`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`。

## GET `/api/v1/admin/model-usage`

后台用量统计（按模型/按日）。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/model-usage' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1001 INVALID_PARAM`。

## GET `/api/v1/plans`

套餐列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/plans' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PlanList`）：

```json
{
  "items": []
}
```

常见错误：`1005 RATE_LIMITED`。

## GET `/api/v1/subscription`

我的订阅。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/subscription' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SubscriptionDto`）：

```json
{
  "id": 1,
  "planCode": "string",
  "planName": "string",
  "status": "ACTIVE",
  "billingCycle": "MONTHLY",
  "currentPeriodStart": "2026-12-03T05:21:00Z",
  "currentPeriodEnd": "2026-12-03T05:21:00Z",
  "autoRenew": true
}
```

常见错误：`1002 UNAUTHENTICATED`、`1705 SUBSCRIPTION_NOT_FOUND`。

## POST `/api/v1/subscription/change`

变更订阅。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/subscription/change' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d' \
  -H 'Content-Type: application/json' \
  -d '{"planCode": "string", "billingCycle": "MONTHLY"}'
```

请求体（`SubscriptionChangeRequest`，仅列必填字段）：

```json
{
  "planCode": "string",
  "billingCycle": "MONTHLY"
}
```

成功响应 `data`（`SubscriptionDto`）：

```json
{
  "id": 1,
  "planCode": "string",
  "planName": "string",
  "status": "ACTIVE",
  "billingCycle": "MONTHLY",
  "currentPeriodStart": "2026-12-03T05:21:00Z",
  "currentPeriodEnd": "2026-12-03T05:21:00Z",
  "autoRenew": true
}
```

常见错误：`1704 PLAN_NOT_FOUND`、`1706 SUBSCRIPTION_STATE_INVALID`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1011 IDEMPOTENCY_IN_PROGRESS`。

## POST `/api/v1/subscription/cancel`

取消自动续费。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/subscription/cancel' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SubscriptionDto`）：

```json
{
  "id": 1,
  "planCode": "string",
  "planName": "string",
  "status": "ACTIVE",
  "billingCycle": "MONTHLY",
  "currentPeriodStart": "2026-12-03T05:21:00Z",
  "currentPeriodEnd": "2026-12-03T05:21:00Z",
  "autoRenew": true
}
```

常见错误：`1705 SUBSCRIPTION_NOT_FOUND`、`1706 SUBSCRIPTION_STATE_INVALID`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/subscription/orders`

创建支付订单。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/subscription/orders' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d' \
  -H 'Content-Type: application/json' \
  -d '{"planCode": "string", "billingCycle": "MONTHLY", "channel": "WECHAT"}'
```

请求体（`PaymentCreateRequest`，仅列必填字段）：

```json
{
  "planCode": "string",
  "billingCycle": "MONTHLY",
  "channel": "WECHAT"
}
```

成功响应 `data`（`PaymentOrderDto`）：

```json
{
  "orderNo": "string",
  "channel": "WECHAT",
  "status": "CREATED",
  "amountCents": 1,
  "currency": "string",
  "planCode": "string",
  "billingCycle": "MONTHLY",
  "subject": "string",
  "expiresAt": "2026-12-03T05:21:00Z",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1704 PLAN_NOT_FOUND`、`1709 PAYMENT_CHANNEL_UNAVAILABLE`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`、`1011 IDEMPOTENCY_IN_PROGRESS`。

## GET `/api/v1/subscription/orders`

我的支付订单。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/subscription/orders' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/subscription/orders/{orderNo}`

支付订单详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/subscription/orders/{orderNo}' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`PaymentOrderDto`）：

```json
{
  "orderNo": "string",
  "channel": "WECHAT",
  "status": "CREATED",
  "amountCents": 1,
  "currency": "string",
  "planCode": "string",
  "billingCycle": "MONTHLY",
  "subject": "string",
  "expiresAt": "2026-12-03T05:21:00Z",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1710 PAYMENT_ORDER_NOT_FOUND`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/payments/notify/wechat`

微信支付回调。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/payments/notify/wechat' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1005 RATE_LIMITED`。

## POST `/api/v1/payments/notify/alipay`

支付宝回调。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/payments/notify/alipay' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`1005 RATE_LIMITED`。

## GET `/api/v1/admin/payments/orders`

后台支付订单列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/payments/orders' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/payments/orders/{orderNo}`

后台支付订单详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/payments/orders/{orderNo}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminPaymentOrderDto`）：

```json
{
  "orderNo": "string",
  "userId": 1,
  "channel": "WECHAT",
  "status": "CREATED",
  "amountCents": 1,
  "currency": "string",
  "planCode": "string",
  "billingCycle": "MONTHLY",
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1710 PAYMENT_ORDER_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/subscription-plans`

后台套餐列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/subscription-plans' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminPlanList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/admin/subscription-plans`

新建套餐。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/subscription-plans' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`PlanUpsertRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`AdminPlanDto`）：

```json
{
  "id": 1,
  "code": "string",
  "name": "string",
  "priceMonthly": 1.0,
  "currency": "string",
  "monthlyTokenQuota": 1,
  "storageQuotaBytes": 1,
  "knowledgeDocLimit": 1,
  "agentLimit": 1,
  "status": "ACTIVE",
  "sortOrder": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1006 CONFLICT`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## PATCH `/api/v1/admin/subscription-plans/{id}`

更新套餐。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/admin/subscription-plans/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`PlanUpsertRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`AdminPlanDto`）：

```json
{
  "id": 1,
  "code": "string",
  "name": "string",
  "priceMonthly": 1.0,
  "currency": "string",
  "monthlyTokenQuota": 1,
  "storageQuotaBytes": 1,
  "knowledgeDocLimit": 1,
  "agentLimit": 1,
  "status": "ACTIVE",
  "sortOrder": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## GET `/api/v1/admin/subscriptions`

后台订阅用户列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/subscriptions' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/subscriptions/expiring`

即将到期订阅。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/subscriptions/expiring' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/admin/auth/login`

管理员登录。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/auth/login' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"username": "string", "password": "********"}'
```

请求体（`AdminLoginRequest`，仅列必填字段）：

```json
{
  "username": "string",
  "password": "********"
}
```

成功响应 `data`（`AdminLoginResponse`）：

```json
{
  "accessToken": "string",
  "refreshToken": "string",
  "expiresIn": 900,
  "admin": {}
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2003 ADMIN_ACCOUNT_LOCKED`、`2004 ADMIN_TOTP_REQUIRED`、`2005 ADMIN_TOTP_INVALID`、`1005 RATE_LIMITED`。

## POST `/api/v1/admin/auth/refresh`

管理员刷新令牌。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/auth/refresh' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"refreshToken": "string", "deviceId": "string"}'
```

请求体（`RefreshRequest`，仅列必填字段）：

```json
{
  "refreshToken": "string",
  "deviceId": "string"
}
```

成功响应 `data`（`TokenPair`）：

```json
{
  "accessToken": "string",
  "refreshToken": "string",
  "expiresIn": 900,
  "tokenType": "Bearer"
}
```

常见错误：`1106 REFRESH_TOKEN_INVALID`、`1107 REFRESH_TOKEN_REUSED`、`2001 ADMIN_AUTH_REQUIRED`、`1005 RATE_LIMITED`。

## POST `/api/v1/admin/auth/logout`

管理员登出。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/auth/logout' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`。

## GET `/api/v1/admin/me`

当前管理员信息。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/me' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminMeDto`）：

```json
{
  "id": 1,
  "username": "string",
  "displayName": "string",
  "roles": [],
  "permissions": [],
  "totpEnabled": true
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## PUT `/api/v1/admin/me/password`

修改管理员密码。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/admin/me/password' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"oldPassword": "********", "newPassword": "********"}'
```

请求体（`AdminPasswordChangeRequest`，仅列必填字段）：

```json
{
  "oldPassword": "********",
  "newPassword": "********"
}
```

常见错误：`1907 PASSWORD_MISMATCH`、`1102 PASSWORD_TOO_WEAK`、`2004 ADMIN_TOTP_REQUIRED`、`2005 ADMIN_TOTP_INVALID`、`2001 ADMIN_AUTH_REQUIRED`。

## GET `/api/v1/admin/admins`

管理员账号列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/admins' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/admin/admins`

新建管理员账号。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/admins' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"username": "string", "displayName": "string", "email": "user@example.com", "roleCodes": []}'
```

请求体（`AdminCreateRequest`，仅列必填字段）：

```json
{
  "username": "string",
  "displayName": "string",
  "email": "user@example.com",
  "roleCodes": []
}
```

成功响应 `data`（`AdminAccountDto`）：

```json
{
  "id": 1,
  "username": "string",
  "displayName": "string",
  "roles": [],
  "status": "ACTIVE",
  "totpEnabled": true,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1006 CONFLICT`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## PATCH `/api/v1/admin/admins/{id}`

更新管理员账号。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/admin/admins/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`AdminUpdateRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`AdminAccountDto`）：

```json
{
  "id": 1,
  "username": "string",
  "displayName": "string",
  "roles": [],
  "status": "ACTIVE",
  "totpEnabled": true,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`2006 ADMIN_CANNOT_MODIFY_SELF`、`2007 ADMIN_LAST_SUPER_ADMIN`、`1004 NOT_FOUND`。

## POST `/api/v1/admin/admins/{id}/reset-password`

重置管理员初始口令。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/admins/{id}/reset-password' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`AdminPasswordResetRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`AdminPasswordResetResponse`）：

```json
{
  "username": "string",
  "initialPassword": "string"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`、`2012 REASON_REQUIRED`。

## GET `/api/v1/admin/roles`

角色列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/roles' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/permissions`

权限码字典。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/permissions' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/users`

用户列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/users' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminUserList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1001 INVALID_PARAM`。

## GET `/api/v1/admin/users/{id}`

用户详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/users/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminUserDto`）：

```json
{
  "id": 1,
  "tenantId": 1,
  "email": "string",
  "displayName": "string",
  "status": "ACTIVE",
  "planCode": "string",
  "agentCount": 1,
  "deviceCount": 1,
  "registeredAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`2010 USER_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## PATCH `/api/v1/admin/users/{id}/status`

封禁/解封用户。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/admin/users/{id}/status' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"status": "ACTIVE", "reason": "string"}'
```

请求体（`UserStatusUpdateRequest`，仅列必填字段）：

```json
{
  "status": "ACTIVE",
  "reason": "string"
}
```

成功响应 `data`（`AdminUserDto`）：

```json
{
  "id": 1,
  "tenantId": 1,
  "email": "string",
  "displayName": "string",
  "status": "ACTIVE",
  "planCode": "string",
  "agentCount": 1,
  "deviceCount": 1,
  "registeredAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`2010 USER_NOT_FOUND`、`2011 USER_STATE_INVALID`、`2012 REASON_REQUIRED`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/users/{id}/devices`

用户设备列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/users/{id}/devices' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminDeviceList`）：

```json
{
  "items": []
}
```

常见错误：`2010 USER_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## DELETE `/api/v1/admin/users/{id}/devices/{did}`

强制解绑设备。

```bash
curl -X DELETE 'http://127.0.0.1:8080/api/v1/admin/users/{id}/devices/{did}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2010 USER_NOT_FOUND`、`1112 DEVICE_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## GET `/api/v1/admin/users/{id}/quota`

用户额度详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/users/{id}/quota' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`QuotaSummaryDto`）：

```json
{
  "canUseBYOK": true
}
```

常见错误：`2010 USER_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## POST `/api/v1/admin/users/{id}/quota/adjust`

调整用户额度。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/users/{id}/quota/adjust' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d' \
  -H 'Content-Type: application/json' \
  -d '{"quotaType": "TOKEN", "amount": 1, "reason": "string"}'
```

请求体（`QuotaAdjustRequest`，仅列必填字段）：

```json
{
  "quotaType": "TOKEN",
  "amount": 1,
  "reason": "string"
}
```

成功响应 `data`（`QuotaAdjustResponse`）：

```json
{
  "transactionId": 1,
  "newBalance": 1,
  "quotaType": "TOKEN"
}
```

常见错误：`2010 USER_NOT_FOUND`、`2012 REASON_REQUIRED`、`1708 QUOTA_AMOUNT_INVALID`、`1701 QUOTA_ACCOUNT_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`。

## GET `/api/v1/admin/users/{id}/usage`

用户用量统计。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/users/{id}/usage' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`UsageSummaryDto`）：

```json
{
  "from": "2026-12-03",
  "to": "2026-12-03",
  "requestCount": 1,
  "promptTokens": 1,
  "completionTokens": 1,
  "totalTokens": 1,
  "estimatedCost": 1.0
}
```

常见错误：`2010 USER_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1001 INVALID_PARAM`。

## GET `/api/v1/admin/model-providers`

供应商列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/model-providers' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ProviderList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/admin/model-providers`

新建供应商。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/model-providers' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`ProviderUpsertRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`ProviderDto`）：

```json
{
  "id": 1,
  "code": "string",
  "name": "string",
  "protocol": "OPENAI",
  "baseUrl": "string",
  "status": "string"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1006 CONFLICT`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## PATCH `/api/v1/admin/model-providers/{id}`

更新供应商。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/admin/model-providers/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`ProviderUpsertRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`ProviderDto`）：

```json
{
  "id": 1,
  "code": "string",
  "name": "string",
  "protocol": "OPENAI",
  "baseUrl": "string",
  "status": "string"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1610 PROVIDER_NOT_FOUND`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## GET `/api/v1/admin/models`

模型列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/models' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminModelList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/models/{id}`

模型详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/models/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AdminModelDto`）：

```json
{
  "id": 1,
  "providerCode": "string",
  "code": "string",
  "displayName": "string",
  "upstreamName": "string",
  "modelType": "CHAT",
  "contextWindow": 1,
  "maxOutputTokens": 1,
  "isPlatform": true,
  "isDefault": true,
  "status": "ACTIVE"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## POST `/api/v1/admin/models`

新建模型。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/models' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`AdminModelUpsertRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`AdminModelDto`）：

```json
{
  "id": 1,
  "providerCode": "string",
  "code": "string",
  "displayName": "string",
  "upstreamName": "string",
  "modelType": "CHAT",
  "contextWindow": 1,
  "maxOutputTokens": 1,
  "isPlatform": true,
  "isDefault": true,
  "status": "ACTIVE"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1610 PROVIDER_NOT_FOUND`、`1006 CONFLICT`、`1001 INVALID_PARAM`。

## PATCH `/api/v1/admin/models/{id}`

更新模型。

```bash
curl -X PATCH 'http://127.0.0.1:8080/api/v1/admin/models/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`AdminModelUpsertRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`AdminModelDto`）：

```json
{
  "id": 1,
  "providerCode": "string",
  "code": "string",
  "displayName": "string",
  "upstreamName": "string",
  "modelType": "CHAT",
  "contextWindow": 1,
  "maxOutputTokens": 1,
  "isPlatform": true,
  "isDefault": true,
  "status": "ACTIVE"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`、`1001 INVALID_PARAM`、`2012 REASON_REQUIRED`。

## POST `/api/v1/admin/models/{id}/test`

模型连通性测试。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/models/{id}/test' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{}'
```

请求体（`ModelTestRequest`，仅列必填字段）：

```json
{}
```

成功响应 `data`（`ModelTestResult`）：

```json
{
  "ok": true
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`、`1601 APIKEY_INVALID`、`1602 APIKEY_QUOTA`。

## GET `/api/v1/admin/model-failures`

调用失败记录。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/model-failures' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ModelFailureList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/dashboard/overview`

数据总览。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/dashboard/overview' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DashboardOverviewDto`）：

```json
{
  "userTotal": 1,
  "userActiveToday": 1,
  "agentTotal": 1,
  "messageTotalToday": 1,
  "tokenUsedToday": 1,
  "errorRateToday": 1.0,
  "jobFailedCount": 1,
  "pendingDeletionCount": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/dashboard/health`

系统运行状态。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/dashboard/health' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`HealthDto`）：

```json
{
  "status": "UP",
  "components": [],
  "checkedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/system-config`

系统配置列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/system-config' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConfigList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## PUT `/api/v1/admin/system-config`

批量更新配置。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/admin/system-config' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"items": [], "reason": "string"}'
```

请求体（`ConfigUpdateRequest`，仅列必填字段）：

```json
{
  "items": [],
  "reason": "string"
}
```

成功响应 `data`（`ConfigList`）：

```json
{
  "items": []
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`2008 CONFIG_NOT_EDITABLE`、`2009 CONFIG_VALUE_INVALID`、`2012 REASON_REQUIRED`。

## GET `/api/v1/admin/system-config/history`

配置变更历史。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/system-config/history' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ConfigHistoryList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/security-policy`

安全策略。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/security-policy' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`SecurityPolicyDto`）：

```json
{
  "passwordMinLength": 1,
  "passwordRequireLetterDigit": true,
  "loginFailLockThreshold": 1,
  "loginLockMinutes": 1,
  "accessTokenTtlSeconds": 1,
  "refreshTokenTtlDays": 1,
  "adminSessionTtlHours": 1,
  "sensitiveOpRequireConfirm": true
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## PUT `/api/v1/admin/security-policy`

更新安全策略。

```bash
curl -X PUT 'http://127.0.0.1:8080/api/v1/admin/security-policy' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`SecurityPolicyUpdateRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`SecurityPolicyDto`）：

```json
{
  "passwordMinLength": 1,
  "passwordRequireLetterDigit": true,
  "loginFailLockThreshold": 1,
  "loginLockMinutes": 1,
  "accessTokenTtlSeconds": 1,
  "refreshTokenTtlDays": 1,
  "adminSessionTtlHours": 1,
  "sensitiveOpRequireConfirm": true
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`2009 CONFIG_VALUE_INVALID`、`2012 REASON_REQUIRED`、`1001 INVALID_PARAM`。

## GET `/api/v1/admin/jobs`

任务列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/jobs' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`JobList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/jobs/{id}`

任务详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/jobs/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`JobDetailDto`）：

```json
{
  "job": {}
}
```

常见错误：`1901 JOB_NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`、`1004 NOT_FOUND`。

## POST `/api/v1/admin/jobs/{id}/retry`

重试任务。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/jobs/{id}/retry' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string"}'
```

请求体（`JobRetryRequest`，仅列必填字段）：

```json
{
  "reason": "string"
}
```

成功响应 `data`（`JobDto`）：

```json
{
  "id": 1,
  "jobType": "MEMORY_EXTRACT",
  "status": "PENDING",
  "attempts": 1,
  "maxAttempts": 1,
  "createdAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1901 JOB_NOT_FOUND`、`1902 JOB_STATE_INVALID`、`1903 JOB_RETRY_EXHAUSTED`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/knowledge/jobs`

文档处理任务。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/knowledge/jobs' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`JobList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/knowledge/storage`

知识库存储统计。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/knowledge/storage' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/cleanup-tasks`

媒体清理任务。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/cleanup-tasks' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/audit-logs`

审计日志列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/audit-logs' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AuditLogList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## GET `/api/v1/admin/audit-logs/{id}`

审计详情。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/audit-logs/{id}' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AuditLogDetailDto`）：

```json
{
  "log": {}
}
```

常见错误：`1004 NOT_FOUND`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/account/deletion-request`

提交账号注销申请。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/account/deletion-request' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"password": "********"}'
```

请求体（`AccountDeletionRequest`，仅列必填字段）：

```json
{
  "password": "********"
}
```

成功响应 `data`（`AccountDeletionResponse`）：

```json
{
  "requestId": 1,
  "status": "COOLING",
  "executeAt": "2026-12-03T05:21:00Z",
  "cancellable": true
}
```

常见错误：`1907 PASSWORD_MISMATCH`、`1906 DELETION_COOLING_OFF`、`1102 PASSWORD_TOO_WEAK`、`1001 INVALID_PARAM`、`1002 UNAUTHENTICATED`。

## GET `/api/v1/account/deletion-request`

查询注销申请状态。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/account/deletion-request' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AccountDeletionResponse`）：

```json
{
  "requestId": 1,
  "status": "COOLING",
  "executeAt": "2026-12-03T05:21:00Z",
  "cancellable": true
}
```

常见错误：`1904 DELETION_REQUEST_NOT_FOUND`、`1004 NOT_FOUND`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/account/deletion-request/cancel`

撤销注销申请。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/account/deletion-request/cancel' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`AccountDeletionResponse`）：

```json
{
  "requestId": 1,
  "status": "COOLING",
  "executeAt": "2026-12-03T05:21:00Z",
  "cancellable": true
}
```

常见错误：`1904 DELETION_REQUEST_NOT_FOUND`、`1905 DELETION_ALREADY_EXECUTED`、`1002 UNAUTHENTICATED`。

## POST `/api/v1/account/export-request`

发起数据导出。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/account/export-request' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ExportRequestView`）：

```json
{
  "requestId": 1,
  "status": "PROCESSING",
  "requestedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1002 UNAUTHENTICATED`、`1001 INVALID_PARAM`。

## GET `/api/v1/account/export-request`

查询数据导出状态。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/account/export-request' \
  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`ExportRequestView`）：

```json
{
  "requestId": 1,
  "status": "PROCESSING",
  "requestedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1002 UNAUTHENTICATED`。

## GET `/api/v1/admin/deletion-requests`

注销申请列表。

```bash
curl -X GET 'http://127.0.0.1:8080/api/v1/admin/deletion-requests' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d'
```

成功响应 `data`（`DeletionRequestList`）：

```json
{
  "items": [],
  "total": 1,
  "page": 1,
  "size": 1
}
```

常见错误：`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

## POST `/api/v1/admin/deletion-requests/{id}/execute`

立即执行注销。

```bash
curl -X POST 'http://127.0.0.1:8080/api/v1/admin/deletion-requests/{id}/execute' \
  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>' \
  -H 'X-Request-Id: 9f1c2a7e4b8d' \
  -H 'Content-Type: application/json' \
  -d '{"reason": "string", "confirmSubjectHash": "string"}'
```

请求体（`DeletionExecuteRequest`，仅列必填字段）：

```json
{
  "reason": "string",
  "confirmSubjectHash": "string"
}
```

成功响应 `data`（`DeletionRequestDto`）：

```json
{
  "id": 1,
  "scopeType": "ACCOUNT",
  "status": "COOLING",
  "requestedAt": "2026-12-03T05:21:00Z"
}
```

常见错误：`1904 DELETION_REQUEST_NOT_FOUND`、`1905 DELETION_ALREADY_EXECUTED`、`2012 REASON_REQUIRED`、`2001 ADMIN_AUTH_REQUIRED`、`2002 ADMIN_PERMISSION_DENIED`。

