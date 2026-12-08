# 阶段 6 第 10 批验收报告 —— 后台 Web 前端 39 页

> 批次：阶段 6 第 10 批（后台前端）
> 日期：2026-12-08
> 授权：用户 m24471「开始」
> 范围：`diewei-admin-web/`（**不涉及** `diewei-app/`——并行会话负责）

---

## 1. 目标与边界

第 9 批把后端 54 个 `/api/v1/admin/**` 端点做完，但 `diewei-admin-web/` 仍只有 8 个视图。本批目标：把后台前端补齐到 `ADMIN_PAGE_LIST` 的 **39 页**，全部接真后端（`/api/v1`，按 `@RequirePermission` 声明的权限码做按钮级守卫），**不做空壳假页**（AGENTS §5.1 / §6 管理后台约定）。

**技术栈**：Vue 3.5 + TypeScript 5.7（`strict`）+ Vite 6 + Pinia + Vue Router 4 + Element Plus 2.9。构建命令 `pnpm build` = `vue-tsc --noEmit && vite build`。

---

## 2. 规模

`git diff --stat -- diewei-admin-web/src`：

```
38 files changed, 4976 insertions(+), 53 deletions(-)
```

| 类别 | 数量 | 明细 |
| --- | --- | --- |
| 新增 api 模块 | 8 | `quota.ts` `subscriptions.ts` `models.ts` `system.ts` `jobs.ts` `audit.ts` `deletion.ts` `rbac.ts` |
| 新增工具 | 1 | `utils/format.ts`（`formatDateTime/formatDate/formatBytes/formatNumber/formatRate`，null 安全） |
| 新增视图 | 26 | 见 §4 |
| 改造 | 3 | `api/types.ts`（+`ADMIN_ONBOARDING_UNAVAILABLE:'2014'`）、`layouts/AdminLayout.vue`（菜单从路由表推导 + `DETAIL_PARENT`）、`router/index.ts`（38 条路由 + 声明式权限守卫） |

已有可复用 7 页：`Login` / `AdminLayout` / `Overview`(A-10) / `Health`(A-11) / `UserList`(A-20) / `UserDetail`(A-21+A-22 设备+A-23 额度) / `Profile`(A-102) + `Forbidden` / `NotFound`。

---

## 3. 结构设计

### 3.1 数据层
所有列表端点使用 `OffsetPage<T>`（后端 OFFSET 分页：`{ items, total, limit, offset }`）。`http.ts` 的 `api.{get,post,put,patch,delete}` 统一处理 `ApiResponse<T>` 与错误码。Token 存 `sessionStorage`（`diewei_admin_access_token`），`auth.restore()` 在路由 `beforeEach` 首次调用时恢复会话。

### 3.2 路由与权限（D-154）
`router/index.ts` 全量重写为 38 条路由：
- `meta.group` 决定菜单分组（概览 / 用户 / 模型 / 额度 / 订阅 / 内容 / 任务 / 系统 / 权限 / 审计 / 我的）；
- `meta.permission` 声明式守卫：`beforeEach` 中 `auth.restore()` 后校验 `auth.has(perm)`，不满足跳 `forbidden` 并带 `query.path` + `query.permission`；
- `afterEach` 设置文档标题；
- 详情页 `hidden`：`user-detail` / `model-detail` / `model-test` / `job-detail` / `audit-detail`（不进菜单，靠 `DETAIL_PARENT` 回父项高亮）。

### 3.3 布局
`AdminLayout.vue` 的菜单**从路由表推导**（遍历 `/` 子路由读 `meta.title`+`meta.group`+`meta.permission`），不另维护菜单配置——单一真相源，避免「菜单能点开但页面 403」的漂移（D-154）。

---

## 4. 26 个新视图清单

| 域 | 视图 | 要点 |
| --- | --- | --- |
| 用户/注销 | `deletion/DeletionRequestListView.vue` | 仅 `isSuperAdmin` 可执行；两次 prompt：confirmSubjectHash + reason≥5；仅 COOLING/FAILED 可执行 |
| 模型 | `models/ProvidersView.vue` | 新建/编辑 + 启停二次确认；**无密钥输入**（密钥只展示后 4 位） |
| 模型 | `models/ModelsView.vue` | 模型列表 + 启停 |
| 模型 | `models/ModelDetailView.vue` | 走 `GET /admin/models/{id}`（C-3 已补，D-158） |
| 模型 | `models/ModelTestView.vue` | prompt + credentialMode → `testModel`；展示 ok/httpStatus/latencyMs/replyPreview/normalizedError/rawError；embedding 返回「embedding ok：vectors=N dim=D」属 D-151 正常 |
| 模型 | `models/ModelFailuresView.vue` | 失败调用记录 |
| 模型 | `models/ModelUsageView.vue` | groupBy=DAY\|MODEL\|USER + 失败率 |
| 额度 | `quota/QuotaAccountsView.vue` | 账户列表 |
| 额度 | `quota/QuotaTransactionsView.vue` | 流水，正绿负红 |
| 额度 | `quota/QuotaRulesView.vue` | 按 code 批量 upsert + 整批 reason |
| 额度 | `quota/QuotaAnomaliesView.vue` | 异常 |
| 订阅 | `subscriptions/SubscriptionPlansView.vue` | `AdminPlanDto` 含 id（C-2 已补，D-157），编辑直接用 `plan.id` |
| 订阅 | `subscriptions/SubscriptionsView.vue` | 订阅列表 |
| 订阅 | `subscriptions/ExpiringSubscriptionsView.vue` | 即将到期 |
| 内容 | `content/ContentDocumentsView.vue` | `listKnowledgeJobs`，**无文件名/正文**（只给键名） |
| 内容 | `content/ContentStorageView.vue` | 存储用量 |
| 内容 | `content/CleanupTasksView.vue` | 清理任务（`/jobs/cleanup` 与 `/content/cleanup` 复用） |
| 任务 | `jobs/JobListView.vue` | FAILED/DEAD 行重试；`auth.has('job:write')` + reason |
| 任务 | `jobs/JobDetailView.vue` | payloadKeys 只给键名 + executions 只给 stackDigest + 重试 |
| 系统 | `settings/SystemConfigView.vue` | isSecret 显示 ••••、仅 editable 可改、批量保存 reason |
| 系统 | `settings/ConfigHistoryView.vue` | 配置变更历史 |
| 系统 | `settings/SecurityPolicyView.vue` | 整体保存 reason + IP 白名单 allow-create 多选 |
| 权限 | `admins/AdminAccountsView.vue` | 新建 sendInvite 开关 + 未配 SMTP 提示 2014 兜底 + 编辑/改角色/**重置口令 → 一次性口令 dialog「关闭后无法再次查看」** |
| 权限 | `admins/RolesView.vue` | 只读角色 + 权限码目录 |
| 审计 | `audit/AuditLogListView.vue` | 审计列表 |
| 审计 | `audit/AuditLogDetailView.vue` | detail JSON 原样展示 |

每个视图都实现 6 态（加载 / 空 / 错误 / 无权限 / 无网络 / 正常）+ 分页 + 写操作二次确认必填 reason + 脱敏（不渲染聊天/记忆/文档正文，密钥只显示后 4 位）。

---

## 5. 验证

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 类型检查 | `vue-tsc --noEmit`（随 `pnpm build`） | **0 TS 错误**（strict 模式） |
| 生产构建 | `pnpm build` | **成功**；`grep -ic error` = **0**；26 个视图 chunk 全部产出（element-plus 948KB / index 81.7KB / vue 115KB，gzip 后合计约 470KB） |

构建在 WSL 内执行：`cd diewei-admin-web && PATH="$HOME/.npm-global/bin:$PATH" pnpm build`（pnpm 12.25.1 / node v22.22.0）。

---

## 6. 明确不做（诚实登记）

| 页面 | 原因 |
| --- | --- |
| A-30 / A-31 Agent 管理 | 后端**无** `/api/v1/admin/agents/**` 端点（只有用户侧 Agent 端点） |
| A-62 续费/退款记录 | 后端无续费/退款记录端点 |

按 AGENTS §5.1「不建空类/空文件冒充完成」，这 3 页不建空占位，等后端补端点。

---

## 7. 契约缺口（C-1~C-3 已按用户指示补齐；C-4 待定夺）

> 补记（2026-12-08，用户选「补 C-1~C-3」后）：C-1~C-3 已由后端补齐并经生成器校验（`gen_openapi.py` 161 接口 / 225 schema），前端对应降级实现已移除。见 D-157 / D-158。

| 编号 | 缺口 | 处理 |
| --- | --- | --- |
| C-1 | `QuotaAccountDto` 无 `userId` | **已补 D-157**：新增 `AdminQuotaAccountDto`（+`accountId`/`userId`），`GET /admin/quota/accounts` 改返回它；额度列表显示账户/用户 ID |
| C-2 | `PlanDto` 无 `id` | **已补 D-157**：新增 `AdminPlanDto`（+`id`/`status`/`sortOrder`）；套餐编辑直接用 `plan.id`，删除 prompt 手填 |
| C-3 | 无 `GET /admin/models/{id}` | **已补 D-158**：新增该端点；`ModelDetailView` 改用 `getModel(id)` |
| C-4 | 无 `/admin/agents`、无续费/退款端点 | **未做**（属新增业务边界，需用户定夺）：3 页跳过（见 §6） |

---

## 8. 十条禁令自检（AGENTS §5）

1. 不建空目录/空类/空文件冒充完成 —— ✅（3 个无端点页明确跳过不建空壳）。
2. 不用假数据冒充真实数据 —— ✅（全部接真后端 `/api/v1`，空态而非假态）。
3. 不用 Mock 冒充真实模型调用 —— ✅（前端只调用后端，无模型桩）。
4. 不构建就声称完成 —— ✅（`pnpm build` 通过）。
5. 不测试就声称通过 —— ✅（`vue-tsc --noEmit` 严格模式通过）。
6. 不硬编码 API Key/密码/密钥 —— ✅（无任何硬编码凭据；provider 表单无密钥输入）。
7. 不跳过权限校验 —— ✅（`meta.permission` + 按钮级 `auth.has()`）。
8. 不忽略/吞异常、无无退避无限重试 —— ✅（`load()` try-catch 保留旧数据 + 错误态）。
9. 不未经确认修改产品边界 —— ✅（只做前端，不改后端/契约，缺口登记）。
10. 不确定的第三方能力标注待验证 —— ✅（无新增第三方能力）。

---

## 9. 出口条件

- [x] 26 个新视图 + 8 个 api 模块 + 路由 + 布局全部落地；
- [x] `pnpm build`（`vue-tsc --noEmit && vite build`）**0 TS 错误**；
- [x] 全部接真后端，无假数据/空壳；
- [x] 权限码驱动（路由守卫 + 按钮级）；
- [x] 3 个无端点页诚实跳过 + 4 条契约缺口登记；**C-1~C-3 已于 2026-12-08 补齐（D-157/D-158）**；
- [ ] 待用户审核（视觉/交互）；C-4（`/admin/agents`、续费退款端点）待用户定夺。

---

## 10. 下一步

- 阶段 6 全部 11 批（含 App 第 11/12 批、导出补批、后台第 10 批）已完成，进入**阶段 7 集成测试**（E2E-01~E2E-13）前待用户确认。
- 后端若补 C-4 契约（`/admin/agents`、续费退款记录端点），第 10 批可补 A-30/A-31/A-62 三页。C-1~C-3 已补齐。

---

## 附录：决策

- **D-154** 后台左侧菜单从路由表推导，不另维护菜单配置。
- **D-155**（已废弃）契约字段缺失时前端降级实现，不改后端契约（C-1~C-3）。
- **D-156** 无后端端点的后台页面（A-30/A-31/A-62）不建空壳占位页。
- **D-157** 契约缺口用「后台专用 DTO」（`AdminQuotaAccountDto`/`AdminPlanDto`）补齐，不污染用户端 DTO。
- **D-158** 新增 `GET /api/v1/admin/models/{id}`，取代「取全量列表再按 id 定位」。
