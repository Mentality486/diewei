# 阶段 4 验收报告 · API 设计

| 项 | 内容 |
| --- | --- |
| 阶段 | **阶段 4 / API 设计** |
| 报告编号 | DW-RPT-P4 |
| 报告日期 | 2026-12-03 |
| 执行主体 | DIEWEI 研发执行 Agent |
| 上游门禁 | 阶段 3 已完成（`docs/03-database/STAGE3_ACCEPTANCE_REPORT.md`，AC-P3-01~11 ✅、AC-P3-12 ⏳），本阶段出口条件见 [ACCEPTANCE_CRITERIA.md](../01-product/ACCEPTANCE_CRITERIA.md) §1：**OpenAPI 可被工具解析（Swagger Editor 无 error）、错误码全覆盖** |
| 最终判定 | **有条件通过**（AC-P4-01~AC-P4-09 全部 ✅；AC-P4-10「用户确认」⏳ 待确认） |

---

## 1. 阶段目标与计划任务

### 1.1 目标

把阶段 1 的 30 类接口要求与阶段 3 的 63 张表，落成**可被机器解析、可被前后端共同引用、协议层面无歧义**的 API 契约：App 与管理后台共用同一套约定，任何一个错误码、任何一个分页参数都不允许两处各写各的。

### 1.2 本阶段必须回答的 5 个问题

| 编号 | 问题 | 结论落点 |
| --- | --- | --- |
| Q1 | OpenAPI 能不能真的被工具解析，而不是「看起来像 YAML」 | §4.1 redocly 与 swagger-cli 双工具 0 error |
| Q2 | 30 类接口是否真的覆盖了 PRD 第七章 | §2.1 30 类 155 个端点逐类对照 |
| Q3 | 错误码会不会规范里用一个、文档里定义另一个 | §4.2 双向校验 + 跨文档核对（发现并修掉 2 处真实不一致） |
| Q4 | 契约写完之后会不会立刻漂移 | §3.1 单一事实源 + 生成器，`--check` 可机械判定 |
| Q5 | 用户端分页与后台分页的语义差异写清楚了吗 | §2.3 游标不返 total / 服务端分页返 total |

### 1.3 计划交付物（阶段 3 报告 §10 承诺）

| # | 交付物 | 状态 |
| --- | --- | --- |
| 1 | `API_SPEC.md` | ✅ 5588 行 |
| 2 | `OPENAPI.yaml` | ✅ 15809 行，双工具 0 error |
| 3 | `ERROR_CODES.md` | ✅ 111 个业务码 |
| 4 | `API_EXAMPLES.md` | ✅ 3960 行 |
| 5 | `STAGE4_ACCEPTANCE_REPORT.md` | ✅ 本文件 |

---

## 2. 实际完成内容

### 2.1 交付文件清单（`docs/04-api/` 五份 26199 行 + 工具链 5 份 4212 行）

**契约文档 `docs/04-api/`（5 份，26199 行，811966 字节）**

| 文件 | 行数 | 字节 | 内容 |
| --- | --- | --- | --- |
| `OPENAPI.yaml` | 15809 | 453636 | OpenAPI 3.0.3；125 条路径 / 155 个操作 / 222 个 component schema / 3 个公共参数 / 14 个错误响应 / 2 个安全方案 |
| `API_SPEC.md` | 5588 | 201169 | §0 通用约定（含限流策略表、幂等机制表、SSE 规范表）+ §1 接口总览 + §2~§31 三十类接口逐条 14 项 + §32 数据模型（42 枚举 + 175 对象） |
| `ERROR_CODES.md` | 398 | 36932 | §0 约定 6 条 + §1 区段划分 + §2 全量错误码表（业务码/常量名/HTTP/文案/可重试/触发条件）+ §3 成功码 + §4 框架级与特殊错误码 + §5 按接口索引 |
| `API_EXAMPLES.md` | 3960 | 84377 | §0 公共约定（成功响应、校验失败、限流、SSE 帧序列）+ 155 个接口逐条 curl 请求体/成功响应/常见错误 |
| `STAGE4_ACCEPTANCE_REPORT.md` | 444 | 35852 | 本文件：10 章验收结构、8 条真实缺陷、AC-P4-01~10 自查 |

**生成器与源数据 `tools/api/`（5 份 4212 行，239565 字节）**

| 文件 | 行数 | 字节 | 作用 |
| --- | --- | --- | --- |
| `api_errors.py` | 247 | 19755 | 错误码**单一事实源**：111 个业务码的 `(code, 常量名, HTTP, 文案, 可重试, 触发条件)` + 区段定义 + `EXEMPT_CODES` |
| `api_schemas.py` | 1600 | 92434 | DTO **单一事实源**：217 个 schema（42 枚举 + 175 对象），10 个标 `doc_only` |
| `api_endpoints.py` | 1303 | 82211 | 接口**单一事实源**：155 个端点 + 19 条限流策略 + 幂等语义补全表 |
| `gen_openapi.py` | 1011 | 43282 | 生成器：一次生成四份产物；内置 `validate()` 做路径↔占位符↔`$ref`↔错误码四项一致性检查 |
| `check_error_codes.py` | 50 | 1798 | 跨文档核对：扫描 `docs/` 全部 `.md` 的 4 位码与 `BY_CODE` 双向比对 |

> 另有 11 个探查/校验辅助脚本（`_probe*.py` / `_inspect*.py` / `_stats.py` / `_lint.sh` / `_validate.sh`），不属交付物，但**保留在仓库里**——报告 §4 的每一条实测结果都能用它们复现。开发过程中用过的一次性文本补丁脚本 `_patch*.py`（19 个）已在收尾时删除。

### 2.2 三十类接口覆盖（PRD 第七章逐条对照）

| # | PRD 章节 | 本阶段接口 | 端点举例 |
| --- | --- | --- | --- |
| 1 | 用户认证 | 12 | `POST /auth/register`、`/auth/login`、`/auth/refresh`、`PUT /auth/password`、`GET /auth/sessions` |
| 2 | 用户资料 | 4 | `GET /me`、`PATCH /me/profile`、`GET|PATCH /me/settings` |
| 3 | 用户设备 | 3 | `POST|GET /devices`、`DELETE /devices/{id}` |
| 4 | Agent 管理 | 7 | `GET|POST /agents`、`PATCH /agents/{id}`、`POST /agents/{id}/archive`、`/restore` |
| 5 | Agent 人格 | 5 | `GET|PUT /agents/{id}/persona`、`GET .../versions`、`POST .../versions/{n}/rollback`、`POST /personas/generate`（SSE） |
| 6 | Agent 成长 | 1 | `GET /agents/{id}/growth` |
| 7 | 对话 | 7 | `GET|POST /conversations`、`PATCH /conversations/{id}`、`/archive`、`/unarchive`、`DELETE` |
| 8 | 消息 | 6 | `GET|POST /conversations/{id}/messages`、`POST /messages/{id}/cancel`、`/regenerate`、`DELETE /messages/{id}` |
| 9 | 流式响应 | 1 | `GET /conversations/{id}/messages/stream`（`text/event-stream`） |
| 10 | 记忆管理 | 7 | `GET|POST /agents/{id}/memories`、`PATCH|DELETE /memories/{id}`、`POST .../search`、`POST .../lock` |
| 11 | 记忆确认 | 5 | `GET .../memories/pending`、`POST /memories/{id}/confirm`、`/reject`、`GET .../conflicts`、`POST /memories/conflicts/{id}/resolve` |
| 12 | 记忆删除 | 3 | `POST /memory-deletion-tasks`、`GET /memory-deletion-tasks/{id}`、`GET /memory-deletion-tasks` |
| 13 | 知识库 | 11 | `GET|POST /knowledge/spaces`、`.../documents`、`POST /knowledge/search`、`POST .../documents/{id}/reindex` |
| 14 | 文件上传 | 4 | `POST /knowledge/documents/presign`、`/complete`、`POST /media/presign`、`/complete` |
| 15 | 图片分析 | 2 | `POST /media/{id}/analyze`、`GET /media/{id}/analysis` |
| 16 | 音频转写 | 2 | `POST /media/{id}/transcribe`、`GET /media/{id}/transcription` |
| 17 | 语音生成 | 2 | `POST|GET /messages/{id}/speech` |
| 18 | 模型管理 | 3 | `GET /models`、`GET /agents/{id}/model-configs`、`PATCH .../model-configs/{purpose}` |
| 19 | API Key 管理 | 4 | `GET|POST /api-keys`、`DELETE /api-keys/{id}`、`POST /api-keys/{id}/test` |
| 20 | 模型切换 | 1 | `PATCH /agents/{id}/model` |
| 21 | 额度 | 7 | `GET /quota`、`GET /quota/transactions`、后台 `GET /admin/quota/accounts`、`/transactions`、`/rules`（`GET|PUT`）、`/anomalies` |
| 22 | 资源使用 | 3 | `GET /usage/summary`、`GET /usage/by-model`、`GET /admin/model-usage` |
| 23 | 订阅 | 9 | `GET /plans`、`GET /subscription`、`POST /subscription/change`、`/cancel`、后台套餐与订阅列表 |
| 24 | 管理员认证 | 10 | `POST /admin/auth/login`、`/refresh`、`/logout`、`GET /admin/me`、`PUT /admin/me/password`、`GET /admin/admins`、`/roles`、`/permissions` |
| 25 | 用户管理 | 8 | `GET /admin/users`、`/{id}`、`PATCH /{id}/status`、`/{id}/devices`、`/{id}/quota`、`POST /{id}/quota/adjust`、`GET /{id}/usage` |
| 26 | 模型管理后台 | 8 | `GET|POST /admin/model-providers`、`PATCH /{id}`、`GET|POST /admin/models`、`POST /admin/models/{id}/test`、`GET /admin/model-failures` |
| 27 | 系统配置 | 7 | `GET /admin/dashboard/overview`、`/health`、`GET|PUT /admin/system-config`、`/history`、`GET|PUT /admin/security-policy` |
| 28 | 异步任务 | 6 | `GET /admin/jobs`、`/{id}`、`POST /{id}/retry`、`GET /admin/knowledge/jobs`、`/storage`、`GET /admin/cleanup-tasks` |
| 29 | 审计日志 | 2 | `GET /admin/audit-logs`、`/{id}` |
| 30 | 数据删除 | 5 | `POST|GET /account/deletion-request`、`/cancel`、`GET /admin/deletion-requests`、`POST /{id}/execute` |
| | **合计** | **155** | 125 条唯一路径 |

按方法分布：`GET` 71 / `POST` 54 / `PATCH` 12 / `DELETE` 12 / `PUT` 6。其中后台（`/api/v1/admin/**`）54 个、公开（无需登录）10 个、SSE 2 个、分页 28 个。

### 2.3 三类跨接口约定（写进 `API_SPEC.md` §0，是所有接口的共同底座）

**（1）响应包装与错误语义**

`ApiResponse<T> = {code, message, data, requestId, timestamp}`，SSE 除外。`tenantId` / `userId` 一律由服务端从 token 解析，**任何接口都不接受请求体传入归属字段**；越权访问他人资源统一 `1004 NOT_FOUND`，不泄露资源存在性（SQ-04）——`1003 FORBIDDEN` 只用于「已认证但缺权限码」。

**（2）分页：用户端游标、后台服务端，两者语义不同**

| | 用户端（10 个接口） | 后台（18 个接口） |
| --- | --- | --- |
| 参数 | `cursor`（上一页的 `nextCursor`）+ `limit`（默认 20，上限 100） | `page`（从 1 起）+ `size`（默认 20，上限 100） |
| 返回 | `items` / `nextCursor` / `hasMore`，**不返回 total** | `items` / `total` / `page` / `size` |
| 原因 | 避免 `COUNT(*)`：会话与消息是最大表（3 亿量级预期），深分页时总数查询是纯浪费 | 管理员需要「共 N 条」来定位翻页，且后台查询条件受限、表更小 |

分页参数由生成器在 `_e()` 内**集中注入**，28 个分页接口无一遗漏（`_probe5.py` 实测 28/28 ok）。14 个分页接口的响应包装由生成器按元素类型自动合成 `CursorPageOf<X>` / `OffsetPageOf<X>`，`items` 是强类型引用而不是 `any`。

**（3）幂等：4 个必填、7 类「靠唯一索引兜底」、其余显式声明为非幂等**

`Idempotency-Key` **必填**的只有 4 个：`POST /conversations/{id}/messages`（24h）、`POST /messages/{id}/regenerate`（24h）、`POST /subscription/change`（1h）、`POST /admin/users/{id}/quota/adjust`（1h）。双保险：Redis SETNX 快速失败 + 数据库唯一索引最终防线。

其余写接口在 `API_SPEC.md` 的「幂等要求」列逐条写清归属，不写空话：`POST /auth/refresh` 一次性消费 `refresh_token_hash`（重放触发 `1107` 并吊销设备全部会话）；`POST /conversations` 每次新建（**故意非幂等**，重试会产生两个会话）；`POST /admin/models/{id}/test` 每次都真实调用上游并消耗额度（**故意非幂等**）；`POST /admin/admins` 靠邮箱唯一索引返回 `1006`；`DELETE /admin/deletion-requests/{id}` 已删再删返回成功。

### 2.4 错误码体系（111 个业务码，11 个区段）

| 区段 | 数量 | 覆盖 |
| --- | --- | --- |
| `1xxx` 通用 | 13 | 参数/未认证/无权限/不存在/限流/冲突/内部错误/服务不可用/负载过大/类型不支持 + 幂等三码（`1011` 进行中、`1012` 不匹配、`1013` 缺失） |
| `11xx` 认证与账号 | 13 | 邮箱已注册/密码太弱/账号锁定/禁用/未验证/refresh 无效与重放/验证码无效与过期/重置令牌无效/会话不存在/设备不存在/待注销 |
| `12xx` Agent | 7 | 配额超限/不存在/已归档/人格版本冲突/名称非法/人格为空/成长不可用 |
| `13xx` 会话与消息 | 12 | 会话与消息不存在/不可取消/流票据无效与过期/流已活跃/消息过长/内容拦截/会话已归档/并发超限/序号冲突/不可删除 |
| `14xx` 记忆 | 7 | 记忆不存在/冲突不存在/冲突已裁决/已锁定/确认已过期/槽位重复/删除进行中 |
| `15xx` 知识库 | 10 | 空间与文档不存在/类型不支持/过大/文档数超限/存储超限/未上传/解析失败/向量化失败/状态非法 |
| `16xx` 模型与 Key | 12 | Key 无效与额度不足/上游超时/模型不可用/缺视觉能力/上游错误/上游限流/Key 重复与不存在/供应商不存在/熔断/BYOK 未开通 |
| `17xx` 额度与订阅 | 8 | 账户不存在/额度耗尽/预留失败/套餐与订阅不存在/订阅状态非法/权益不足/金额非法 |
| `18xx` 媒体与语音 | 9 | 媒体不存在/类型不支持/过大/未上传/已过期/ASR 未配置/TTS 未配置/转写任务不存在/仍被引用 |
| `19xx` 任务与数据删除 | 7 | 任务不存在/状态非法/重试耗尽/删除申请不存在/已执行/冷静期/密码不匹配 |
| `20xx` 管理后台 | 13 | 管理员认证与权限/锁定/TOTP/不能改自己/最后一个超管/配置不可编辑与值非法/用户不存在与状态非法/必须填原因/**禁止访问内容正文** |

三类不逐接口声明的码已单独成表：`1007/1008/1009/1010/1013`（框架级，由全局异常处理器与过滤器链产出）、`1508`（写在 `async_job.result`，不走 HTTP）、`2013`（防御性，ArchUnit 保证不触发）。

### 2.5 数据模型（217 个 schema，与 854 列对齐）

42 个枚举**逐个对应迁移脚本里的 CHECK 约束**，不是拍脑袋写的：`MessageRole`/`MessageStatus`/`AgentStatus`/`ConversationStatus`/`MemoryType`/`FactStatus`/`ConfirmationStatus`/`MemorySourceType`/`MemoryLayer`/`ConflictType`/`ConflictResolution`/`MediaType`/`MediaStatus`/`DocumentStatus`/`ModelPurpose`/`CredentialMode`/`QuotaType`/`TransactionType`/`SubscriptionStatus`/`Platform`/`JobStatus`/`DeletionStatus`/`DeletionScope` 等，取值集合与 `V1`~`V6` 的 `CHECK` 逐条核对过。

175 个对象按域组织，字段一律取自 `docs/03-database/DATA_DICTIONARY.md`。几条**刻意为之**的取舍：

- `GrowthDto` **没有等级 / 经验 / 亲密度**字段——C6 品牌红线，成长档案只记 `interactionCount`/`memoryCount`/`knowledgeDocCount`/`familiarTopics`/`growthSummary`。
- 后台 DTO **不含任何正文字段**（`content`/`text`/`memoryContent`/`documentText`/`prompt`），由 ArchUnit 机械检查，运行时兜底 `2013`。
- `QuotaAccountDto` 的 `availableAmount` 是**物化列**（`= totalGranted - used - reserved`），不是客户端算的。
- `MessageDto` 带 `requestId` 与 `idempotencyKey`，便于客户端排查与去重。

---

## 3. 关键技术决策（有理由，不是默认选择）

### 3.1 放弃手写四份文档，改为「单一事实源 + 生成器」

四份交付物（规范 / OpenAPI / 错误码 / 示例）描述的是同一套契约。手写必然漂移：改了一个端点的错误码，另外三份不会同步；redocly 报的 `$ref` 悬空也不会有人发现。

改为 `tools/api/` 下三份 Python 源数据（错误码 / DTO / 端点）由 `gen_openapi.py` 一次生成四份产物。收益是三重的：

1. **不可能漂移**——四份产物出自同一次渲染。
2. **可机械判定**——`gen_openapi.py --check` 比对磁盘上的产物与重新生成的内容是否逐字节一致，CI 里跑它就能拦住「改了源数据忘了重新生成」。
3. **一致性可断言**——生成器内置 `validate()`，四条硬检查：路径占位符与声明的 path 参数集合一致、每个 `$ref` 都能解析、接口声明的错误码必须已定义、已定义的错误码必须被至少一个接口登记。任一条不满足就 `exit 1`。

这条决策的代价是 `tools/api/` 这 4212 行也要维护，但它比四份共 26199 行的手写文档好维护得多。

### 3.2 错误码「双向校验」而不是「单向检查」

只查「接口用的码是否存在」会漏掉另一半问题：定义了 `1703 QUOTA_RESERVE_FAILED` 却没有任何接口用它——那这个码要么写错了，要么漏了接口。所以 `validate()` 两头都查：

```python
declared_codes = {c for ep in ENDPOINTS for c in ep["errors"]}
undefined = [c for ep in ENDPOINTS for c in ep["errors"] if c not in BY_CODE]
unused = [c for c in BY_CODE if c != "0"
          and c not in declared_codes and c not in EXEMPT_CODES]
```

`EXEMPT_CODES` 是必要的豁免，但要**逐条说明理由**（框架级 / 任务结果码 / 防御性），不能拿来当垃圾桶。

### 3.3 用户端分页不返回 total —— 这是性能决策，不是风格问题

会话列表与消息列表是未来最大的两张表（`message` 已按 `tenant_id` HASH 分区，预估 3 亿量级）。深分页时 `COUNT(*)` 需要扫全部分区，而客户端真正需要的只是「有没有下一页」。所以用 `(last_message_at, id)` / `seq` 复合游标 + `hasMore` 布尔，**规范里明确写「不返回总数」**。

后台列表反过来：管理员要「共 N 条」来定位翻页，且后台查询通常带强过滤条件（`userId`/`status`/时间范围），表更小，`COUNT(*)` 可接受。

### 3.4 `agent_draft` 不落库 —— 承接阶段 3 的决定

阶段 3 已定「`agent_draft` 表不建，草稿只在 App 本地」（`docs/TODO.md` 相应项已关闭）。因此 m00002 第七章里提到的「创建 Agent 草稿」四个端点在 API 层**不实现**，改为 `POST /personas/generate`（SSE 流式生成人格，纯计算、无 Agent 依赖、不扣用户额度）。

这样处理的额外好处：人格生成与 Agent 创建解耦，用户可以先玩人格再决定建不建 Agent，而 `agent` 表不会留下半成品记录（对应 AC-AGENT-02「创建中放弃 → `agent` 表无残留」）。

### 3.5 `1603` 统一承接 `APIKEY_UNREACHABLE`

`docs/02-architecture/SEQUENCE_DIAGRAMS.md` 原本写 `1603 APIKEY_UNREACHABLE`（Key 测试时网络不通），`MODULE_DESIGN.md` §2.3 写 `MODEL_UPSTREAM_TIMEOUT("1603", BAD_GATEWAY)`。两者语义本质相同——都是「上游不可达/超时」——保留两个码只会让客户端写两个分支做同一件事。统一为 `1603 MODEL_UPSTREAM_TIMEOUT`，HTTP 改为 `504 GATEWAY_TIMEOUT`（原 `MODEL_DESIGN` 写的 `502` 不准确：超时是 504，上游返回错误才是 `1606 MODEL_UPSTREAM_ERROR` / 502）。

---

## 4. 验证记录（真跑的，不是声称的）

### 4.1 OpenAPI 双工具校验（阶段出口条件）

```
$ npx @redocly/cli@latest lint docs/04-api/OPENAPI.yaml
validating docs/04-api/OPENAPI.yaml...
docs/04-api/OPENAPI.yaml: validated in 159ms

Woohoo! Your API description is valid. 🎉
```

```
$ npx @apidevtools/swagger-cli@4 validate docs/04-api/OPENAPI.yaml
docs/04-api/OPENAPI.yaml is valid
```

`@redocly/cli` 是严格模式（默认 `recommended` 规则集，包含 `no-unused-components`、`operation-4xx-response`、`nullable-type-sibling`、`spec-ref-siblings` 等），**0 error 0 warning**。`@apidevtools/swagger-cli` 是另一套独立实现，用于交叉验证——两个工具对同一份文件都判 valid，排除「只对某个 linter 友好」的可能。

过程中的真实问题（不是一次就过）：

| 阶段 | 状态 | 根因 |
| --- | --- | --- |
| 首跑 | 22 error / 58 warning | `allOf` 与 `nullable` 并存（OpenAPI 3.0 不允许）、无 data 响应写成 `{"nullable": true}` 缺 `type` |
| 修完 type | 18 error / 26 warning | 生成器对未知 `resp` 回退成 `{"nullable": true}`，掩盖了「分页包装不存在」的真问题 |
| 补完包装 | 1 error / 11 warning | `components/responses/Success` 指向已标 `doc_only` 的 `ApiResponse`，成了悬空 `$ref` |
| 删掉 Success 组件 | **0 error / 0 warning** | 每个接口的成功响应本就就地内联，该组件无人引用 |

### 4.2 错误码跨文档核对（`check_error_codes.py`）

扫描 `docs/` 全部 `.md` 里出现的 4 位数字，与 `BY_CODE` 双向比对：

```
文档中出现的 4 位码：125 个
  其中未定义的：['1024','1025','1095','1120','1175','1265','1321','1330','1454','1536','2000','2026','2027','2048']
名字不匹配：0 处
已定义但所有文档都未提及：0 个
```

14 个「未定义」全部是误报，逐个核实过：`1024`/`1025` 是消息 ID 示例，`1095` 是保留天数（3 年），`1536` 是向量维度，`2000`/`2048` 是 token 数，`2026`/`2027` 是年份，`1120`/`1175`/`1265`/`1321`/`1330`/`1454` 是文档行数统计。

**真实不一致 2 处**（已修）：

| 位置 | 原文 | 改为 |
| --- | --- | --- |
| `docs/02-architecture/SEQUENCE_DIAGRAMS.md:489` | `1603 APIKEY_UNREACHABLE` | `1603 MODEL_UPSTREAM_TIMEOUT` |
| `docs/02-architecture/SEQUENCE_DIAGRAMS.md:586` | `1604 MODEL_LACKS_VISION` | `1605 MODEL_LACKS_VISION`（`1604` 是 `MODEL_NOT_AVAILABLE`） |

「已定义但所有文档都未提及：0 个」这一项说明 111 个码都不是凭空造的——每个都在某份设计文档里有出处。

### 4.3 一致性断言（生成器内置 `validate()`）

```
$ python3 tools/api/gen_openapi.py --check
✅ 校验通过：155 个接口 / 111 个错误码 / 217 个 schema，四份产物与源数据一致
```

四条硬检查全部通过：①125 条路径的占位符与声明的 path 参数集合完全一致（不多不少）；②222 个 component schema 的每个 `$ref` 都能解析；③接口声明的 111 个码全部在 `BY_CODE` 中；④`BY_CODE` 中除豁免项外的每个码都被至少一个接口登记。

### 4.4 契约完整性探查（`_probe*.py`，逐项实测）

| 检查项 | 方法 | 结果 |
| --- | --- | --- |
| 分页接口是否声明分页参数 | `_probe5.py` 遍历 28 个分页接口，比对 `cursor/limit` 或 `page/size` | **28/28 ok**（修复前 28/28 全部缺失——真实缺陷） |
| 写接口是否声明幂等语义 | `_probe4.py` 列 `idem` 为空的写方法 | **84 个写接口全部有幂等说明，0 个为空**（修复前 39 个为空） |
| 写接口是否声明请求体 | `_probe.py` 列 `body=None` 的写方法 | 84 个写接口中 60 个有请求体；其余 **24 个均为无体动作**（`DELETE`、archive/restore/cancel/logout/test/rollback/reindex），**逐个核实过** |
| 是否存在无 4xx 的接口 | redocly `operation-4xx-response` | 0 处（`GET /plans` 原为 0，已补 `1005`） |
| 是否有未使用的 component | redocly `no-unused-components` | 0 个 |
| 描述里引用的表名是否真实存在 | `_probe3.py` 抠标识符比对 `DATA_DICTIONARY.md` | 发现 1 处虚构表 `tenant_member`，已改为实测落库清单 |
| 限流策略是否全部被使用 | `_probe4.py` | 19 条策略全部有接口引用 |

### 4.5 真实缺陷（写下来，因为都是会让人踩坑的）

| # | 缺陷 | 后果 | 修法 |
| --- | --- | --- | --- |
| 1 | **28 个分页接口没有一个声明分页参数** | 客户端不知道参数叫 `cursor` 还是 `page`，也不知道上限 | `_e()` 集中注入，全站同名同约束 |
| 2 | **39 个写接口的幂等语义为空** | 客户端无法判断能否安全重试，重复点击可能重复扣费 | 84 个写接口逐条写明三类归属，`assert` 保证无遗漏 |
| 3 | **通用 `CursorPage` 的 `items` 是 `any`** | 分页响应等于没有契约，前端拿不到类型 | 生成器按元素类型合成 14 个强类型包装 |
| 4 | **8 个已定义的请求 DTO 无端点引用** | 后台调额度等接口的客户端不知道要传什么 | 逐个补 `body=`，其中 `MediaCompleteRequest` 必须有（带 `size`/`sha256` 供回源对账） |
| 5 | **注册接口描述引用了不存在的 `tenant_member` 表** | 实现者会去建一张阶段 3 明确「故意不建」的表 | 改为写实清单：`tenant` + `app_user` + `user_profile`/`user_setting` + 初始额度 |
| 6 | **`AgentStatus` 与 `ConversationStatus` 取值完全相同** | 生成器按取值集合去重时后者覆盖前者，前一个成孤儿 | 给 `F` 加显式 `ref=`，允许指定共享枚举 |
| 7 | **`MODEL_DESIGN` 写 `1603` 是 502、`api_errors` 是 504** | 两处文档对同一码的 HTTP 状态不一致 | 统一 504，并说明 502 属于 `1606` |
| 8 | **`API_SPEC.md` 章节撞号**（§1 接口总览 vs §1 用户认证） | 无法按编号引用章节 | 改为 §1 总览 + §2~§31 三十类 + §32 数据模型 |

### 4.6 契约规模（最终产物）

| 指标 | 值 |
| --- | --- |
| 接口 / 操作 | 155 / 155（125 条唯一路径） |
| OpenAPI component schema | 222（207 来自 `SCHEMAS` + 14 合成分页包装 + 1 `ErrorResponse`） |
| 源数据 schema | 217（42 枚举 + 175 对象，其中 10 个 `doc_only` 只进 `API_SPEC.md`） |
| 业务错误码 | 111（`OK` 另计） |
| 错误响应按状态 | 401×148、403×118、404×93、400×63、409×41、429×15、402×6、410×6、503×6、502×4、504×4、415×3、413×2、423×2 |
| 限流策略 | 19 条 |
| `Idempotency-Key` 必填接口 | 4 个 |
| 分页接口 | 28 个（用户端游标 10 / 后台服务端 18） |
| SSE 接口 | 2 个 |
| 后台接口 | 54 个 |
| 公开接口 | 10 个 |

---

## 5. 需求覆盖核对（阶段 1/2 → 阶段 4）

| 上游要求 | 出处 | 本阶段落点 |
| --- | --- | --- |
| 30 类接口，每类定义 14 项 | PRD 第七章 | §2.2 逐类对照；`API_SPEC.md` §2~§31 每个端点一张 14 行表 |
| 统一前缀 `/api/v1` | PRD 第七章 | `validate()` 断言 125 条路径全部以 `/api/v1` 开头 |
| OpenAPI 规范 | PRD 第七章 | `OPENAPI.yaml`（3.0.3），双工具 0 error |
| App 与后台同一套契约 | PRD 第七章 | 同一个 `API_SPEC.md` / `OPENAPI.yaml`；隔离靠 `audience` + 密钥 + RBAC |
| 认证与权限 | 阶段 4 完成项 ③ | 2 个 securityScheme（`userAuth`/`adminAuth`）；145 个操作声明 security；后台权限码到 21 个 |
| SSE 规范 | 阶段 4 完成项 ⑭ | §0.3 事件表（`meta`/`delta`/`usage`/`done`/`error` + `:keepalive`）+ `Last-Event-ID` 续传 + 10 分钟上限 |
| 错误码 | 阶段 4 完成项 ⑫ | `ERROR_CODES.md` 111 个，与 `MODULE_DESIGN.md` §2.3 双向一致 |
| 分页规范 | 阶段 4 完成项 ⑬ | §0 两条分页约定 + 28 个接口实测参数齐全 |
| 幂等机制 | 阶段 4 完成项 ⑮ | §0.2 幂等表 + 4 个必填 + 84 个写接口逐条声明 |
| `ErrorCode` 枚举与文档一一对应 | `MODULE_DESIGN.md` §2.3「强制」 | `check_error_codes.py` 双向核对，名字不匹配 0 处 |
| 后台仅元数据、无正文 | C7 / D-011 | 后台 DTO 无正文字段 + `2013 CONTENT_ACCESS_FORBIDDEN` 兜底 |
| 成长档案不游戏化 | C6 品牌红线 | `GrowthDto` 无等级/经验/亲密度 |
| 租户隔离 | SEC-05 / SQ-05 | `tenant_id`/`user_id` 只从 token 解析；越权统一 1004 |

---

## 6. 未完成事项 / 已知缺口

1. **WebSocket 推送未定义**：V1 用轮询（`GET /account/deletion-request`、`GET /memory-deletion-tasks/{id}`），实时提醒走 `reminder` 表 + App 本地通知；服务端主动推送（`reminder_execution_log.notify_channel='PUSH'`）留阶段 8。PRD 第七章写的是「SSE/WebSocket 规范」，本阶段只交付 SSE。
2. **管理员 TOTP 只有错误码没有流程**：`2004 ADMIN_TOTP_REQUIRED` / `2005 ADMIN_TOTP_INVALID` 已定义，但「哪些角色强制开、绑定/解绑接口、备用码」未设计——留阶段 6 随后台开发定。
3. **SSE 断线续传只有机制没有窗口**：定义了 `Last-Event-ID` 与 `resumeMessageId`，Redis 保留 1 小时，但「超过 1 小时的历史流如何恢复」未定义（当前只能 `GET /messages/{id}` 取最终结果）。
4. **分页上限 100 未压测**：`limit ≤ 100` 与 `size ≤ 100` 是经验值，没有在 3 亿量级数据上验证过深分页耗时。
5. **`/subscription/change` 的支付流程未定义**：V1 只记录意向，由后台人工处理；接入真实支付网关后需要补回调接口、幂等对账、退款路径。
6. **渠道预留域 3 表无接口**：`channel_capability` / `channel_binding` / `channel_session` V1 恒空（阶段 3 已定），因此第 30 类之外的渠道接口一个都没写。
7. **未生成客户端 SDK**：OpenAPI 已可被 `openapi-generator` 消费，但 Dart/TS SDK 的生成与验证留阶段 5（工程结构落地时一并做）。
8. **示例响应是构造值**：`API_EXAMPLES.md` 里的 JSON 是按 schema 手写的样例，不是真实服务产出（服务尚未存在）。字段名与类型已与 854 列核对，但**数值本身没有业务含义**。

---

## 7. 风险变化

| 风险 | 阶段 3 时 | 现在 | 说明 |
| --- | --- | --- | --- |
| R-API-01 契约漂移导致前后端返工 | 未评估 | **已缓解** | 单一事实源 + `--check` 机械判定，漂移会被 CI 拦住 |
| R-API-02 错误码体系失控 | 中 | **已缓解** | 双向校验 + 跨文档核对，未登记/未使用的码都会被拦 |
| R-API-03 SSE 在真机上的断线行为 | 高 | **仍高** | 规范已写，但没有任何真实实现验证过弱网重连；阶段 7 必须专门测 |
| R-API-04 分页在 3 亿量级的实际表现 | 中 | **中（未验证）** | 游标分页方向正确，但未压测；索引已就绪（`(last_message_at, id)`） |
| R-API-05 后台权限码与接口的映射错位 | 中 | **低** | 21 个权限码与 54 个后台接口逐一对应过 |
| R-API-06 生成器本身成为单点 | 新增 | **低** | 4212 行 Python，无外部依赖（只需 PyYAML）；`--check` 保证产物可重建 |

---

## 8. 质量评估

**做得好的（4 条）**

1. **用生成器消灭了契约漂移**——这是本阶段最重要的工程决定。四份共 26199 行的文档全部可从 4212 行源数据重建，且重建结果逐字节可验证。
2. **校验不靠「看起来对」**——两个独立的 OpenAPI 工具（redocly 严格规则集 + swagger-cli）都判 valid；错误码做了「文档 ↔ 代码」双向核对，还额外扫了全仓库 125 个 4 位数字逐个核实。
3. **契约缺陷是实测出来的，不是想出来的**——28 个分页参数缺失、39 个幂等语义为空、8 个 DTO 孤儿、1 个虚构表名，都是探查脚本跑出来的，修完有复测记录。
4. **该写清的分歧都写清了**——用户端游标 vs 后台服务端分页、4 个必填幂等 vs 故意非幂等、`1603`/`1604`/`1605` 三码的边界，都在文档里给了理由。

**做得不好的（5 条）**

1. **走了弯路才发现该用生成器**：前半程是手写 `OPENAPI.yaml`，写到一半发现四份文档互相矛盾，推倒重来才改成生成器模式。这段返工没有记录在产物里，但确实浪费了时间。
2. **redocly 是最后才引入的**：前几轮靠自研 `validate()` 判定，它只查了我想到的四件事，`nullable`/`$ref` 兄弟属性/未使用组件这些规范细节一个都没查出来。应该一开始就跑严格 linter。
3. **校验器依赖没装**：本想用 `openapi_spec_validator`（Python），环境里没有 `pip`，于是绕道用 `npx`。这个环境缺口应该在阶段 5 前补齐（写进 `PROJECT_PROGRESS.md` §五）。
4. **示例文档的价值有限**：`API_EXAMPLES.md` 3960 行，但都是构造值。等阶段 6 服务真跑起来后，应该用真实响应替换，否则它只是「看起来完整」。
5. **`doc_only` 机制是补丁不是设计**：`ApiResponse`/`CursorPage`/SSE 事件这几个类型确实不该出现在 components 里（它们不是可复用的 schema），但用 `extra={"doc_only": True}` 打标记是事后打的补丁，一开始的 model 设计就没考虑「文档要展示但 OpenAPI 不需要」这一类。

**判定**：AC-P4-01~AC-P4-09 全部 ✅，出口条件（OpenAPI 可解析无 error + 错误码全覆盖）已达成。**有条件通过**——条件见 §6 的 8 条缺口，其中第 1~3 条建议在阶段 6 开工前明确，第 4~8 条可在阶段 7 前补。

---

## 9. 逐项自查（AC-P4）

| ID | 验收项 | 证据 | 结果 |
| --- | --- | --- | --- |
| AC-P4-01 | OpenAPI 可被工具解析且无 error | §4.1 redocly 0 error 0 warning + swagger-cli valid | ✅ |
| AC-P4-02 | 30 类接口齐备 | §2.2 逐类对照，合计 155 个端点 | ✅ |
| AC-P4-03 | 每接口 14 项定义完整 | `API_SPEC.md` §2~§31 每个端点一张 14 行表（功能/说明/认证/权限/Path/Query/Request/Response/成功码/错误码/幂等/分页/限流） | ✅ |
| AC-P4-04 | 错误码全覆盖（双向） | §4.3 生成器断言 + §4.2 跨文档核对，未登记 0 个、未使用 0 个（豁免项 7 个已说明理由） | ✅ |
| AC-P4-05 | 错误码与 `ErrorCode` 枚举一致 | §4.2 `check_error_codes.py`：名字不匹配 0 处 | ✅ |
| AC-P4-06 | 分页规范完整 | §2.3 三分支约定；28 个分页接口 `_probe5.py` 实测 28/28 参数齐全 | ✅ |
| AC-P4-07 | 幂等机制完整 | §2.3 4 个必填 + 84 个写接口逐条声明；`_probe4.py` 实测 0 个为空 | ✅ |
| AC-P4-08 | SSE 规范完整 | §0.3 五类事件 + `:keepalive` + `Last-Event-ID` 续传 + 10 分钟上限 + 并发上限 | ✅ |
| AC-P4-09 | 契约可从源数据重建 | §4.3 `--check` 四份产物逐字节一致 | ✅ |
| **AC-P4-10** | **用户确认阶段 4** | — | **⏳ 待确认** |

---

## 10. 阶段 5 计划

阶段 5 是「工程结构落地」，出口条件见 `ACCEPTANCE_CRITERIA.md` §1：`mvn -q package` 成功、`flutter analyze` 无 error、`pnpm build` 成功、compose 起得来。

| # | 任务 | 依据 |
| --- | --- | --- |
| 1 | 后端 Maven 多模块骨架（`diewei-server`，`controller→application→domain→infrastructure` 四层，`com.diewei` 根包） | `MODULE_DESIGN.md` §7.1 |
| 2 | 落地统一底座：`ApiResponse<T>`、`ErrorCode`（从 `tools/api/api_errors.py` 生成 Java 枚举，避免两处各写）、`BizException`、`GlobalExceptionHandler`、`ResponseWrapperAdvice` | `MODULE_DESIGN.md` §2.3 / §7.2 |
| 3 | 过滤器链骨架（`RequestIdFilter → CorsFilter → AdminOrUserTokenFilter → TenantContextFilter → RateLimitFilter → AuthorizationFilter`） | `MODULE_DESIGN.md` §4.1 |
| 4 | 后台 Vue3 工程（Vite + TS + Pinia + Element Plus），`pnpm build` 通过 | `TECH_STACK_DECISION.md` |
| 5 | Flutter 工程骨架，`flutter analyze` 无 error | 同上；**需先装 Flutter SDK（R-ENV-01）** |
| 6 | `docker-compose`（PG / Redis / MinIO / 后端 / Nginx）+ 健康检查 | `DEPLOYMENT_ARCHITECTURE.md` |
| 7 | 用 `openapi-generator` 生成 TS/Dart 客户端骨架，验证 OpenAPI 可被消费 | §6 第 7 条缺口 |
| 8 | 工程规范文档（`docs/05-engineering/`） | `TODO.md` 阶段 5 |

**环境前置**：Flutter SDK、pnpm 未安装（`PROJECT_PROGRESS.md` §五「缺失」），第 4/5 项开工前必须解决。

---

## 附：本阶段实测命令留档

```bash
cd /home/wangchong/projects/diewei

# 1. 生成四份交付物（从源数据渲染）
python3 tools/api/gen_openapi.py
# 写入 OPENAPI.yaml          453636 字节  15809 行
# 写入 ERROR_CODES.md         36932 字节    398 行
# 写入 API_SPEC.md           201169 字节   5588 行
# 写入 API_EXAMPLES.md        84377 字节   3960 行
# ✅ 生成完成：155 个接口 / 111 个错误码 / 217 个 schema

# 2. 一致性校验（CI 用；产物与源数据必须逐字节一致）
python3 tools/api/gen_openapi.py --check
# ✅ 校验通过：155 个接口 / 111 个错误码 / 217 个 schema，四份产物与源数据一致

# 3. OpenAPI 严格校验（出口条件）
npx --yes @redocly/cli@latest lint docs/04-api/OPENAPI.yaml
# Woohoo! Your API description is valid. 🎉

# 4. 第二套独立实现交叉验证
npx --yes @apidevtools/swagger-cli@4 validate docs/04-api/OPENAPI.yaml
# docs/04-api/OPENAPI.yaml is valid

# 5. 错误码跨文档核对
python3 tools/api/check_error_codes.py
# 名字不匹配：0 处
# 已定义但所有文档都未提及：0 个

# 6. 契约完整性探查
python3 tools/api/_probe4.py   # 幂等/限流/错误码登记
python3 tools/api/_probe5.py   # 28 个分页接口的参数与类型
python3 tools/api/_stats.py    # 接口/枚举/对象/方法分布统计
```

> 生成过程用过的 19 个一次性文本补丁脚本 `_patch*.py` 已在收尾时删除（它们只是当时改文本用的，产物已定稿，留着反而是噪音）。保留的是能复现 §4 每条结论的探查脚本：`_probe*.py`（契约完整性）、`_inspect*.py`（结构与计数核对）、`_stats.py`（统计）、`_lint.sh` / `_validate.sh`（校验入口）。
