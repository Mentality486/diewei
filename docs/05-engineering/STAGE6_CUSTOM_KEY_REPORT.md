# STAGE6 补批验收报告：个人自定义 OpenAI 兼容服务（个人 Key）

- 日期：2026-12-09
- 决策：D-168；风险：R-SEC-14 / R-OPS-04
- 用户指令（m26428）：「先实现支持个人配置key使用」；选定范围「自定义 OpenAI 兼容服务 + 全用途可用」、落点「App 端『我的 → API Key』页增强」。

## 1. 目标

让用户填入自己的 OpenAI 兼容服务（`baseUrl` + `key` + 模型名），使对话、摘要、记忆抽取、向量化、语音等**全部用途**都能走个人 Key，而不是只复用平台预置供应商的地址。

## 2. 数据模型（迁移 V15）

| 表 | 变更 |
| --- | --- |
| `user_api_key` | 新增 `base_url VARCHAR(500)`、`protocol VARCHAR(32)`；`provider_id` 改为可空；唯一索引 `ux_user_api_key_base_url (tenant_id,user_id,base_url) WHERE deleted_at IS NULL AND base_url IS NOT NULL` |
| `model_provider` | 种子一行 `code='custom-byok'`（`protocol='OPENAI_COMPATIBLE'`，`base_url` 留空，由用户 Key 覆盖） |
| `model_definition` | 新增 `owner_user_id BIGINT`（NULL=平台模型）；索引 `ix_model_definition_owner`、唯一 `ux_model_definition_owner_code (owner_user_id, code) WHERE owner_user_id IS NOT NULL` |

迁移末尾 `DO $$` 自检列与索引。演示库已执行成功（flyway 15），`model_provider` 5 行含 `custom-byok`。

## 3. 后端改动

- `ApiKeyService`：`create(..., rawBaseUrl)` 支持自定义服务地址；`static normalizeBaseUrl()`（blank→null、仅 http/https、去尾 `/`）；`ApiKeyView` 增 `baseUrl`/`protocol`；`test()` 用该 Key 的 `baseUrl`/`protocol` 探活；常量 `CUSTOM_PROVIDER_CODE="custom-byok"`、`MAX_BASE_URL_LENGTH=500`。
- `ModelRouteResolver`：requestedCode 走 `findEnabledByCodeForUser(code, type, userId)`（owner 隔离）；`record ByokCredential(apiKey, baseUrl, protocol)`；解析时 baseUrl/protocol 优先取 Key 上的自定义值，否则回落供应商默认。
- 新增 `application/agent/UserModelService`（list/create/delete；校验：code 正则、类型白名单、必须已有自定义 Key、重复 code 拒、被 `agent_model_config` 绑定时拒删）+ `api/model/dto/UserModelCreateRequest` + `api/model/UserModelController`（`GET/POST /api/v1/me/models`、`DELETE /api/v1/me/models/{id}`）。
- `ApiKeyCreateRequest` 增 `baseUrl`，`provider` 改非必填；`ApiKeyController` 透传。

## 4. 契约

- `tools/api/api_schemas.py`：`ApiKeyDto`+`baseUrl`/`protocol`、`ApiKeyCreateRequest`+`baseUrl`；新增 `UserModelDto`/`UserModelList`/`UserModelCreateRequest`。
- `tools/api/api_endpoints.py`：`POST /api-keys` 描述更新；新增 3 个 `/me/models` 端点（rate 复用 `user.read`/`user.write`）。
- 生成结果：**171 接口 / 114 错误码 / 233 schema / 19 限流策略**，三个 `--check` 通过；`gen_java_errorcode` 115 个码。
- `RateLimitPoliciesTest.routeCountMatchesEndpointCount` 168→171。

## 5. 单测与构建

- 新建 `ApiKeyBaseUrlTest`（5 用例：null、空串、去尾 `/`、拒 ftp、拒缺 host）。
- `mvn -o -B test` → **EXIT=0**：application 197、boot 8（ArchitectureTest 8/8），0 失败。
- `mvn -o -B -q -DskipTests clean package` → jar **96513247 字节**。

## 6. 端到端（`database/scripts/gate_custom_key_e2e.sh` → `PASS=26 FAIL=0`）

本地 OpenAI 兼容 mock（`database/scripts/custom_key_mock.py`：`/v1/models`、`/v1/chat/completions`（含 stream）、`/v1/embeddings` 1536 维，逐请求写 `/tmp/custom_key_mock.log`）。覆盖：

1. 带 `baseUrl` 建 Key → 201，`providerCode=custom-byok`、`baseUrl` 回显、**不回显明文**、`keyLast4` 正确；
2. `POST /api-keys/{id}/test` → VERIFIED 且列出 mock 的两个模型；
3. 建 CHAT 自建模型 → 201、`custom=true`、价格 0；重复 code → 400；
4. 建 EMBEDDING 自建模型 → 201；
5. 把 agent 45 的 CHAT/EMBEDDING 两用途绑到 BYOK + 自建模型；
6. 知识库检索 → 200，且 mock 收到 `/v1/embeddings`；
7. 发消息 SSE → 200，mock 收到 `/v1/chat/completions`，日志含用户 Key `sk-mock-abcdef123456`；
8. 删除被绑定模型 → 400；删除未绑定模型 → 200。

## 7. App 端（`diewei-app/`，经用户授权）

- `lib/domain/models/api_key.dart`：`ApiKey` 加 `baseUrl`/`protocol`/`isCustom`；新增 `UserModelEntry`/`UserModelList`。
- `lib/data/repositories/me_repository.dart`：`createApiKey` 加 `baseUrl`；新增 `myModels()`/`createMyModel()`/`deleteMyModel()`。
- `lib/features/account/account_tab.dart`：「我的 → API Key」建 Key 表单加「自定义服务地址」；Key 卡片显示 baseUrl；新增「我的模型」卡片（列表/新建/删除）。
- `flutter analyze` → **No issues found**。

## 8. 十条禁令自检

| # | 禁令 | 结论 |
| --- | --- | --- |
| 1 | 不建空壳 | 无空文件/空类；每处实现均有真实调用 |
| 2 | 不用假数据 | 端到端用真实 HTTP mock 服务（测试代码外，非生产桩） |
| 3 | 不 Mock 冒充真调用 | mock 仅用于验收脚本，生产走真实 `HttpTransport` |
| 4 | 构建通过 | jar 96513247 构建成功 |
| 5 | 测试通过 | `mvn test` 全绿 + e2e 26/0 |
| 6 | 不硬编码密钥 | 用户 Key 加密存 `user_api_key`，日志与接口均不返回明文 |
| 7 | 不跳过权限 | `/me/models` 只能操作本人 `owner_user_id`；Key 按 tenant+user 隔离 |
| 8 | 不吞异常 | baseUrl 非法直接 400；上游不通返回明确 verifyError |
| 9 | 不改产品边界 | 新增能力，用户显式授权；价格 0/不走平台计费已登记 R-OPS-04 |
| 10 | 待验证必标注 | 真实第三方服务未联调，登记 K12 |

## 9. 出口条件

- [x] 迁移 V15 在空库/演示库可执行
- [x] 契约三份 `--check` 通过
- [x] 单测全绿、打包成功
- [x] 端到端 26/0（对话与向量化均证明走个人 Key）
- [x] App analyze 无 issue
- [ ] 真实第三方服务联调（K12，待用户提供凭据）
- [ ] `base_url` 域名/IP 白名单（R-SEC-14，生产放开前）

## 10. 下一步

1. 用真实服务（OpenAI / 兼容网关 / 自建 vLLM）联调，验证流式与 embedding 维度；
2. 生产环境加出口白名单/代理（R-SEC-14）；
3. 用量报表区分 BYOK 与平台代付（R-OPS-04 / K11）。
