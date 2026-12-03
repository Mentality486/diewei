# DIEWEI Web 管理后台页面清单

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ADM-001 |
| 版本 | v1.0 |
| 状态 | 阶段 1 交付物 · 待用户审核 |
| 技术栈 | Vue 3 + TypeScript + Vite + Pinia + Vue Router + Axios + Element Plus |
| 定位 | **运营/管理端**，不是用户聊天 Web 客户端 |
| 上游 | [PRD.md](PRD.md) §4、§4.2 角色矩阵 |

---

## 0. 全局约定

### 0.1 工程结构

```
diewei-admin-web/
├── src/
│   ├── api/            # 按域拆分的接口封装（含类型定义）
│   ├── components/     # 通用组件（表格、筛选器、状态标签、审计抽屉）
│   ├── layouts/        # 基础布局（侧边栏 + 顶栏 + 面包屑）
│   ├── router/         # 路由与权限守卫
│   ├── stores/         # Pinia：auth、permission、app
│   ├── views/          # 页面
│   ├── utils/          # 请求封装、错误码映射、格式化、权限指令
│   └── types/
└── package.json
```

### 0.2 认证与权限

- 独立管理员登录页，Token 与端用户隔离（不同受众，后端拒绝端用户 token）。
- 登录后拉取 `GET /admin/me` 获取角色与权限码，路由守卫按权限码拦截。
- 按钮级权限用 `v-permission="'user:ban'"` 指令；无权限直接隐藏（不做"点了才报错"）。
- 所有写操作成功后刷新列表并提示，失败展示错误码 + requestId。
- 会话超时（access token 过期且刷新失败）跳登录并保留回跳地址。

### 0.3 通用状态

每个列表页必须具备：Loading（骨架/表格 loading）、Empty（"暂无数据"+ 清空筛选）、Error（重试）、无权限（403 说明页）。

### 0.4 数据红线（贯穿全部页面）

| 红线 | 页面表现 |
| --- | --- |
| 不展示聊天正文 | 用户详情只有统计（会话数、消息数、最后活跃），无内容预览 |
| 不展示记忆正文 | 只显示记忆条数、类别分布、待确认数 |
| 不展示知识库文档正文 | 只显示文档数、类型、大小、解析状态 |
| 密钥只显示后 4 位 | 任何地方不可回显明文 |
| 所有导出受权限与审计约束 | 导出即写审计 |

---

## 1. 页面总表

| 编号 | 页面 | 路由 | 所需权限 | 优先级 |
| --- | --- | --- | --- | --- |
| A-01 | 管理员登录 | `/login` | — | P0 |
| A-02 | 布局框架 | — | 登录态 | P0 |
| A-10 | 数据总览 | `/dashboard` | `dashboard:read` | P0 |
| A-11 | 系统运行状态 | `/dashboard/health` | `system:read` | P1 |
| A-20 | 用户列表 | `/users` | `user:read` | P0 |
| A-21 | 用户详情 | `/users/:id` | `user:read` | P0 |
| A-22 | 用户设备 | `/users/:id/devices` | `user:read` | P0 |
| A-23 | 用户额度 | `/users/:id/quota` | `quota:read` | P0 |
| A-24 | 数据删除申请 | `/data-deletion-requests` | `deletion:read` | P1 |
| A-30 | Agent 列表 | `/agents` | `agent:read` | P0 |
| A-31 | Agent 详情 | `/agents/:id` | `agent:read` | P0 |
| A-40 | Provider 管理 | `/models/providers` | `model:write` | P0 |
| A-41 | 模型列表 | `/models` | `model:read` | P0 |
| A-42 | 模型编辑/能力 | `/models/:id` | `model:write` | P0 |
| A-43 | 模型连接测试 | `/models/:id/test` | `model:write` | P0 |
| A-44 | 调用失败记录 | `/models/failures` | `model:read` | P0 |
| A-45 | Token/成本统计 | `/models/usage` | `model:read` | P0 |
| A-50 | 额度规则 | `/quota/rules` | `quota:write` | P0 |
| A-51 | 用户额度管理 | `/quota/accounts` | `quota:read` | P0 |
| A-52 | 额度流水 | `/quota/transactions` | `quota:read` | P0 |
| A-53 | 额度异常记录 | `/quota/anomalies` | `quota:read` | P1 |
| A-60 | 订阅套餐 | `/subscriptions/plans` | `subscription:write` | P0 |
| A-61 | 订阅用户 | `/subscriptions` | `subscription:read` | P0 |
| A-62 | 续费/退款记录 | `/subscriptions/records` | `subscription:read` | P0 |
| A-63 | 到期管理 | `/subscriptions/expiring` | `subscription:read` | P1 |
| A-70 | 文档处理任务 | `/content/documents` | `content:read` | P1 |
| A-71 | 知识库存储统计 | `/content/storage` | `content:read` | P1 |
| A-72 | 文件清理任务 | `/content/cleanup` | `content:read` | P1 |
| A-80 | 系统配置 | `/settings/config` | `config:write` | P0 |
| A-81 | 配置变更历史 | `/settings/config/history` | `config:read` | P0 |
| A-82 | 安全策略 | `/settings/security` | `config:write` | P0 |
| A-90 | 异步任务列表 | `/jobs` | `job:read` | P0 |
| A-91 | 任务详情/日志 | `/jobs/:id` | `job:read` | P0 |
| A-92 | 媒体清理任务 | `/jobs/cleanup` | `job:read` | P1 |
| A-100 | 管理员账号 | `/admins` | `admin:write` | P0 |
| A-101 | 角色管理 | `/roles` | `admin:write` | P0 |
| A-102 | 我的账号/改密 | `/me` | 登录态 | P0 |
| A-110 | 审计日志 | `/audit` | `audit:read` | P0 |
| A-111 | 审计详情 | `/audit/:id` | `audit:read` | P0 |

---

## 2. 登录与框架

### A-01 管理员登录 `/login`
- 字段：账号、密码、（预留 TOTP 输入位，V1 关闭）。
- 安全：失败计数与锁定、错误不区分账号/密码、登录成功/失败均写审计。
- 无自助注册入口，管理员由超级管理员创建。

### A-02 布局框架
- 左侧导航（按权限动态生成）、顶栏（面包屑、环境标识、当前管理员、退出）。
- 侧边栏一级菜单：总览 / 用户 / Agent / 模型 / 额度 / 订阅 / 内容 / 任务 / 系统 / 权限 / 审计。

---

## 3. 数据总览

### A-10 数据总览 `/dashboard`
- 指标卡（每个指标标注时间窗口与口径）：
  - 注册用户数（总/今日/7 日）
  - 活跃用户（DAU/WAU，口径：有消息发送）
  - Agent 总数（活跃/归档）
  - 模型调用次数（今日/本月）
  - Token 消耗（平台 vs BYOK）
  - 平台模型成本（估算，按配置单价）
  - BYOK 使用占比
  - 订阅数与 MRR（V1 为模拟收入：按套餐价格 × 订阅数，标注"未接支付"）
  - 异步任务状态（排队/运行/失败）
- 图表：近 14 天调用量与 Token 趋势、Top 模型占比、任务失败率。
- 交互：时间范围切换、指标下钻跳对应列表页。

### A-11 系统运行状态 `/dashboard/health`
- 依赖状态：数据库、Redis、对象存储、队列积压、最近一次迁移版本。
- 仅展示状态与延迟，不展示连接串/凭据。

---

## 4. 用户管理

### A-20 用户列表 `/users`
- 列：用户 ID（截断可复制）、邮箱（脱敏 `a***@x.com`，有权限者可展开）、昵称、状态、租户 ID、Agent 数、订阅、注册时间、最后活跃。
- 筛选：关键词（邮箱/ID/昵称）、状态、订阅、注册时间范围、是否有 Agent。
- 行操作：详情、封禁/解封（需原因，写审计）、重置密码邮件（不显示密码）。

### A-21 用户详情 `/users/:id`
- 分区块：
  - 基本信息（昵称、邮箱脱敏、时区、语言、注册渠道、状态）。
  - Agent 摘要（数量、状态、创建时间；不可编辑）。
  - 用量摘要（本月 Token、调用次数、额度余额、记忆条数、知识库占用）——**仅为数字**。
  - 订阅（套餐、状态、到期）。
  - 安全（登录失败次数、最近登录 IP 段、绑定设备数）。
- 危险操作区：封禁/解封、强制下线全部设备、发起额度调整。全部二次确认 + 原因 + 审计。

### A-22 用户设备 `/users/:id/devices`
- 列：设备名、平台、首次登录、最近活跃、当前状态。
- 操作：踢下线（写审计）。

### A-23 用户额度 `/users/:id/quota`
- 当前余额、本月已用、额度模式（平台/BYOK）、最近 20 条流水。
- 调整弹窗：类型（补偿/扣减/重置）、数量、原因（必填，≥10 字）、影响说明。
- 提交后：写 `quota_transaction`（不可变）+ `audit_log`，界面显示新余额。

### A-24 数据删除申请 `/data-deletion-requests`
- 列：用户、申请时间、类型（注销/导出）、状态、冷静期截止、执行结果。
- 操作：查看进度、取消（冷静期内，需原因）、触发重试（执行失败时）。
- 不允许"直接删除数据"按钮；执行只能由任务系统完成。

---

## 5. Agent 管理

### A-30 Agent 列表 `/agents`
- 列：Agent ID、名称、所属用户（脱敏）、状态（活跃/归档/异常）、人格版本号、创建时间、最近对话时间、记忆条数（数字）。
- 筛选：状态、创建时间、人格版本是否异常、记忆提取连续失败。
- 说明横幅：明确"本模块只读，管理员不可修改用户 Agent 人格"。

### A-31 Agent 详情 `/agents/:id`
- 元信息、人格版本列表（版本号、时间、来源，**不展示人格正文**）、模型配置状态（模型名、是否可用）、成长档案状态（是否有异常）。
- 异常诊断：最近错误码、失败任务列表（跳任务详情）。

---

## 6. 模型管理

### A-40 Provider 管理 `/models/providers`
- 列：Provider、类型（官方/兼容）、Base URL、状态、模型数、最近连通性。
- 操作：新增、编辑、启用/停用、删除（有模型引用时禁止删除，只能停用）。
- 平台密钥：输入即加密，列表仅显示后 4 位；支持"覆盖更新"。

### A-41 模型列表 `/models`
- 列：模型名、Provider、能力徽标、上下文窗口、输入/输出单价、启用、是否默认、最近 24h 成功率。
- 筛选：Provider、能力、启用状态。

### A-42 模型编辑 `/models/:id`
- 基础：显示名、Model ID、上下文窗口、最大输出、单价。
- 能力勾选（强制，未勾选则不可被选为默认，见冲突 C9）：文本输入、图片输入、音频输入、音频输出、Streaming、Tool Calling、Embedding。
- Embedding 模型需填维度。
- 保存校验：能力与 Provider 类型一致性提示（如 Embedding 模型不应同时勾选流式）。

### A-43 模型连接测试 `/models/:id/test`
- 发起最小请求，展示：耗时、HTTP 状态、归一化结果（成功/无效 Key/限流/模型不存在/网络）、原始错误（折叠，脱敏）。
- 测试结果落库，列表可查最近一次。

### A-44 调用失败记录 `/models/failures`
- 列：时间、模型、用户（脱敏）、错误码、上游状态、重试次数、最终结果、requestId。
- 过滤：模型、错误码、时间。**不展示 Prompt 与回复内容。**

### A-45 Token/成本统计 `/models/usage`
- 维度切换：按模型 / 按用户 / 按日。
- 指标：请求数、输入 Token、输出 Token、估算成本、BYOK 占比。
- 导出 CSV（受权限，写审计）。

---

## 7. 额度管理

### A-50 额度规则 `/quota/rules`
- 免费额度（注册赠送、月度重置量）、各类资源的 Credit 换算（模型 Token、记忆处理、ASR、TTS、存储）、Pro 权益额度。
- 保存需二次确认 + 审计；展示"将影响新产生的用量，不追溯已扣减"。

### A-51 用户额度管理 `/quota/accounts`
- 列：用户、余额、本月已用、模式、最后变动时间。
- 操作：批量查看、跳单个调整（复用 A-23 弹窗）。

### A-52 额度流水 `/quota/transactions`
- 列：时间、用户、类型、数量、余额、来源（模型/后台调整/订阅/赠送）、操作人、备注、幂等键（截断）。
- 只读，不可编辑不可删除。

### A-53 额度异常记录 `/quota/anomalies`
- 规则触发的异常（如短时间大量扣减、余额为负尝试、重复结算）。
- 操作：标记已处理（写审计），不可自动改账。

---

## 8. 订阅管理

### A-60 订阅套餐 `/subscriptions/plans`
- 套餐：名称、价格、周期、权益项（记忆上限、存储、知识库、历史检索深度、模型额度）、是否在售。
- 权益项配置化，禁止硬编码在前后端。
- 变更套餐不追溯已有订阅（提示规则）。

### A-61 订阅用户 `/subscriptions`
- 列：用户、套餐、状态（试用/生效/过期/取消/退款）、开始、到期、自动续费标记。
- 操作：查看、手动延长/取消（需原因 + 审计）。

### A-62 续费/退款记录 `/subscriptions/records`
- 列：时间、用户、类型、金额、状态、外部单号（V1 为空，标注"未接支付"）。
- 退款需二次确认 + 原因。

### A-63 到期管理 `/subscriptions/expiring`
- 7 日内到期名单、已过期未降级名单（异常）、批量处理入口（仅提示与标记，不自动扣费）。

---

## 9. 内容与知识管理

### A-70 文档处理任务 `/content/documents`
- 列：文档 ID、所属空间类型（个人/Agent）、文件类型、大小、状态、失败原因、重试次数、上传时间。
- **不提供文档名与正文查看**（文件名可能含隐私）；只显示类型与大小与 ID。
- 操作：重试解析（幂等）。

### A-71 知识库存储统计 `/content/storage`
- 按用户聚合的文档数、chunk 数、向量数、占用空间 Top 榜；总量与配额使用率。

### A-72 文件清理任务 `/content/cleanup`
- 列：任务、扫描范围、待删数量、已删数量、失败数、下次执行时间。
- 操作：手动触发一次（需原因）、查看失败明细。

---

## 10. 任务管理

### A-90 异步任务列表 `/jobs`
- 列：任务 ID、类型（记忆提取/摘要/解析/Embedding/ASR/TTS/清理/导出/删除）、关联对象、状态、尝试次数、入队/开始/结束时间、耗时。
- 筛选：类型、状态、时间范围、是否超过重试上限。
- 操作：重试（幂等）、查看日志、批量重试（限定同类型同错误）。

### A-91 任务详情 `/jobs/:id`
- 基本信息、入参摘要（脱敏，不含用户内容）、每次执行日志（时间、结果、错误堆栈摘要）、幂等键、重试按钮。

### A-92 媒体清理任务 `/jobs/cleanup`
- 按保留策略的执行历史、删除对象数量、失败对象（仅 ID）、下次执行。

---

## 11. 系统配置

### A-80 系统配置 `/settings/config`
- 分组：模型默认值、额度参数、资源限制（上传大小、图片数、音频时长）、媒体保留周期、异步任务参数（并发、重试上限、超时）、安全策略（登录失败次数、token 时长）、功能开关（记忆自动提取、TTS、知识库、多 Agent）。
- 类型化编辑器：数字/开关/枚举/文本/JSON（JSON 需 schema 校验）。
- 保存流程：编辑 → 预览 diff → 二次确认 → 发布（生成新版本）。
- 敏感项（密钥类）不在此页配置，走 Provider 页。

### A-81 配置变更历史 `/settings/config/history`
- 列：版本、变更人、时间、变更项、前后值、原因。
- 操作：查看 diff、回滚到指定版本（生成新版本，不删除历史）。

### A-82 安全策略 `/settings/security`
- 登录失败锁定、token 有效期、限流阈值、密码策略、后台 IP 白名单（可选）、敏感操作二次确认开关。
- 变更立即生效并写审计。

---

## 12. 权限管理

### A-100 管理员账号 `/admins`
- 列：账号、姓名、角色、状态、最后登录、创建人、创建时间。
- 操作：新增（初始密码一次性展示 + 强制改密）、禁用、重置密码、分配角色。
- 约束：不可删除自己；不可移除最后一个 SUPER_ADMIN。

### A-101 角色管理 `/roles`
- 内置 6 角色（见 PRD §4.2），显示权限矩阵（只读展示内置角色；自定义角色 V1 不做，标注）。
- 角色变更写审计，立即生效（权限缓存失效）。

### A-102 我的账号 `/me`
- 改密（需旧密码）、查看自己的角色与权限、退出。

---

## 13. 审计管理

### A-110 审计日志 `/audit`
- 列：时间、操作人、角色、动作、对象类型、对象 ID、结果（成功/失败）、IP、requestId。
- 筛选：时间范围、操作人、动作、对象、结果。
- 只读，无删除入口，无编辑入口。导出（CSV）需权限并再次写审计。

### A-111 审计详情 `/audit/:id`
- 完整字段、变更前后摘要（**不含**聊天/记忆/文档正文）、关联 requestId 可复制给研发排障。

---

## 14. 页面-接口映射（初步）

| 页面 | 主要接口（最终以 API 文档为准） |
| --- | --- |
| A-01 | `POST /admin/auth/login`、`POST /admin/auth/refresh` |
| A-02/A-102 | `GET /admin/me`、`POST /admin/me/password` |
| A-10/A-11 | `GET /admin/dashboard/overview`、`GET /admin/dashboard/health` |
| A-20~A-24 | `GET /admin/users`、`GET /admin/users/{id}`、`PATCH /admin/users/{id}/status`、`GET /admin/users/{id}/devices`、`DELETE /admin/users/{id}/devices/{did}`、`GET /admin/users/{id}/quota`、`POST /admin/users/{id}/quota/adjust`、`GET /admin/deletion-requests` |
| A-30/A-31 | `GET /admin/agents`、`GET /admin/agents/{id}` |
| A-40~A-45 | `GET/POST/PATCH /admin/model-providers`、`GET/POST/PATCH /admin/models`、`POST /admin/models/{id}/test`、`GET /admin/model-failures`、`GET /admin/model-usage` |
| A-50~A-53 | `GET/PUT /admin/quota-rules`、`GET /admin/quota/accounts`、`GET /admin/quota/transactions`、`GET /admin/quota/anomalies` |
| A-60~A-63 | `GET/POST/PATCH /admin/subscription-plans`、`GET /admin/subscriptions`、`GET /admin/subscription-records`、`GET /admin/subscriptions/expiring` |
| A-70~A-72 | `GET /admin/knowledge/jobs`、`GET /admin/knowledge/storage`、`GET /admin/cleanup-tasks` |
| A-80~A-82 | `GET/PUT /admin/system-config`、`GET /admin/system-config/history`、`GET/PUT /admin/security-policy` |
| A-90~A-92 | `GET /admin/jobs`、`GET /admin/jobs/{id}`、`POST /admin/jobs/{id}/retry` |
| A-100~A-101 | `GET/POST/PATCH /admin/admins`、`GET /admin/roles` |
| A-110~A-111 | `GET /admin/audit-logs`、`GET /admin/audit-logs/{id}` |

---

## 15. 后台页面 Definition of Done

1. 权限码守卫生效（直接访问 URL 也被拦截）。
2. 6 态齐备；空态有清空筛选按钮。
3. 所有写操作：二次确认 + 原因（敏感项）+ 成功刷新 + 审计可查。
4. 敏感字段（邮箱、IP）按权限脱敏展示。
5. 数据表格：可排序、可导出（受权限）、分页游标或服务端分页。
6. 错误码统一映射中文文案，保留原始 code 便于研发。
7. 生产构建通过（`pnpm build`），无 TS 类型错误、无 ESLint error。
