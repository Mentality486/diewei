/**
 * 后台管理员相关接口。
 *
 * 路径与方法对齐 `docs/04-api/API_SPEC.md` 的「管理员认证」分组（10 个操作），
 * 以及 `docs/01-product/ADMIN_PAGE_LIST.md:335-347` 的页面-接口映射表。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/** 管理员账号概要（`AdminMeDto`，api_schemas.py:1077）。 */
export interface AdminMe {
  id: number
  username: string
  displayName: string
  roles: string[]
  permissions: string[]
  totpEnabled: boolean
  lastLoginAt: string | null
}

/** 登录请求（`AdminLoginRequest`，api_schemas.py:1066）。 */
export interface AdminLoginRequest {
  username: string
  password: string
  /** 已启用 TOTP 时必填（6 位）。 */
  totpCode?: string
}

/** 登录响应（`AdminLoginResponse`，api_schemas.py:1071）。 */
export interface AdminLoginResponse {
  accessToken: string
  refreshToken: string
  expiresIn: number
  admin: AdminMe
}

/**
 * 管理员登录。
 *
 * 可能返回 2004（需要 TOTP）——此时接口是 401，由 http 层透出；
 * 调用方据 `totpEnabled` 或捕获的错误决定是否展示验证码输入框。
 */
export function login(payload: AdminLoginRequest): Promise<AdminLoginResponse> {
  return api.post<AdminLoginResponse>('/admin/auth/login', payload)
}

/** 登出：吊销当前 refresh token。 */
export function logout(): Promise<void> {
  return api.post<void>('/admin/auth/logout')
}

/** 当前管理员信息（含角色与权限码）。 */
export function me(): Promise<AdminMe> {
  return api.get<AdminMe>('/admin/me')
}

/**
 * 修改管理员密码请求（`AdminPasswordChangeRequest`，api_schemas.py:1098）。
 *
 * 字段名是 `oldPassword` 不是 `currentPassword`；`totpCode` 在已启用 TOTP 时必填
 * （缺失返回 2004，错误返回 2005）。
 */
export interface AdminPasswordChangeRequest {
  oldPassword: string
  /** ≥12 位，且含大写、小写、数字、符号中的三类（后端 1102 校验）。 */
  newPassword: string
  totpCode?: string
}

/** 修改本账号密码（`PUT /admin/me/password`，API_SPEC.md:2207）。 */
export function changePassword(payload: AdminPasswordChangeRequest): Promise<void> {
  return api.put<void>('/admin/me/password', payload)
}

/**
 * 数据总览（A-10）。
 *
 * 字段严格对齐 `DashboardOverviewDto`（`tools/api/api_schemas.py:1315-1324`）。
 * 首版我按「用户/Agent/会话/模型/额度/任务」编了嵌套结构——那是猜的，
 * 与契约不符。此处已改为契约的真实扁平字段。
 */
export interface DashboardOverview {
  userTotal: number
  userActiveToday: number
  agentTotal: number
  messageTotalToday: number
  tokenUsedToday: number
  /** 今日错误率，0~1 的小数（不是百分数）。 */
  errorRateToday: number
  jobFailedCount: number
  pendingDeletionCount: number
}

export function dashboardOverview(): Promise<DashboardOverview> {
  return api.get<DashboardOverview>('/admin/dashboard/overview')
}

/** 单个依赖组件的健康状态（`HealthComponentDto`，api_schemas.py:1330）。 */
export interface HealthComponent {
  /** postgres / redis / object-storage / model-gateway */
  name: string
  status: 'UP' | 'DEGRADED' | 'DOWN'
  latencyMs?: number
  message?: string | null
}

/** 系统运行状态（A-11，`HealthDto`，api_schemas.py:1325）。 */
export interface DashboardHealth {
  status: 'UP' | 'DEGRADED' | 'DOWN'
  components: HealthComponent[]
  checkedAt: string
}

export function dashboardHealth(): Promise<DashboardHealth> {
  return api.get<DashboardHealth>('/admin/dashboard/health')
}

/**
 * 用户列表项（`AdminUserDto`，api_schemas.py:1107-1121）。
 *
 * **仅元数据**：没有任何聊天/记忆/文档正文字段（C7/D-011）。
 * 列表与详情复用同一个 DTO——`GET /admin/users/{id}` 返回的也是它
 * （API_SPEC.md:2346），首版我另编了一个 `AdminUserDetail` 继承结构，
 * 那是凭空多出来的一层，已删。
 */
export interface AdminUser {
  id: number
  tenantId: number
  /** 邮箱按权限脱敏，后台看到的可能是 `a***@example.com`。 */
  email: string
  displayName: string
  status: 'ACTIVE' | 'LOCKED' | 'DISABLED' | 'PENDING_DELETION'
  planCode: string
  agentCount: number
  deviceCount: number
  /** 累计消息数，仅计数。 */
  messageCount?: number
  tokenUsedThisMonth?: number
  registeredAt: string
  lastLoginAt?: string | null
  /** 最近错误码统计（最多 5 项）。 */
  recentErrorCodes?: { code: string; count: number }[]
}

/** `GET /admin/users` 的查询参数（API_SPEC.md:2326）。 */
export interface AdminUserQuery {
  keyword?: string
  status?: string
  planCode?: string
  page?: number
  size?: number
}

export function listUsers(query: AdminUserQuery): Promise<OffsetPage<AdminUser>> {
  return api.get<OffsetPage<AdminUser>>('/admin/users', { ...query })
}

export function getUser(id: number): Promise<AdminUser> {
  return api.get<AdminUser>(`/admin/users/${id}`)
}

/** 后台设备视图（`AdminDeviceDto`，api_schemas.py:1148）。 */
export interface AdminDevice {
  id: number
  deviceId: string
  platform: 'ANDROID' | 'IOS' | 'WEB' | 'DESKTOP'
  deviceModel?: string | null
  appVersion?: string | null
  lastActiveAt?: string
  /** 最近 IP，按权限脱敏。 */
  ipAddress?: string | null
  revoked: boolean
}

/** `GET /admin/users/{id}/devices` → `AdminDeviceList`（裸 `{items}`，不是分页体）。 */
export function listUserDevices(id: number): Promise<{ items: AdminDevice[] }> {
  return api.get<{ items: AdminDevice[] }>(`/admin/users/${id}/devices`)
}

/** 强制解绑设备（`did` 是设备**记录 ID**，不是设备指纹串，见 API_SPEC.md:2397）。 */
export function revokeUserDevice(userId: number, deviceRecordId: number): Promise<void> {
  return api.delete<void>(`/admin/users/${userId}/devices/${deviceRecordId}`)
}

/**
 * 变更用户状态（`UserStatusUpdateRequest`，api_schemas.py:1132）。
 *
 * 注意枚举只有 `ACTIVE | DISABLED`——契约里**没有** `LOCKED`：
 * LOCKED 是登录失败自动触发的临时态，不由后台手工设置。
 * `revokeSessions` 不传时封禁最长 15 分钟内仍可访问（access token 无法即时作废），
 * 所以封禁默认勾选吊销。
 */
export function updateUserStatus(
  id: number,
  status: 'ACTIVE' | 'DISABLED',
  reason: string,
  revokeSessions = true
): Promise<AdminUser> {
  return api.patch<AdminUser>(`/admin/users/${id}/status`, { status, reason, revokeSessions })
}

/** 额度账户（`QuotaAccountDto`，api_schemas.py:974）。 */
export interface QuotaAccount {
  quotaType: 'TOKEN' | 'STORAGE' | 'CALL'
  totalGranted: number
  usedAmount: number
  reservedAmount: number
  availableAmount: number
  periodStart?: string
  periodEnd?: string
  storageUsedBytes?: number | null
  storageQuotaBytes?: number | null
}

/**
 * 额度摘要（`QuotaSummaryDto`，api_schemas.py:985）。
 *
 * 契约里是 `token` / `storage` 两个具名对象，不是数组——
 * 首版我按「账户数组」写了，与契约不符。
 */
export interface QuotaSummary {
  token?: QuotaAccount
  storage?: QuotaAccount
  planCode?: string
  resetAt?: string | null
  canUseBYOK: boolean
}

export function getUserQuota(id: number): Promise<QuotaSummary> {
  return api.get<QuotaSummary>(`/admin/users/${id}/quota`)
}

/** 调整结果（`QuotaAdjustResponse`，api_schemas.py:1143）。 */
export interface QuotaAdjustResult {
  transactionId: number
  newBalance: number
  quotaType: 'TOKEN' | 'STORAGE' | 'CALL'
}

/**
 * 人工调整额度（`QuotaAdjustRequest`，api_schemas.py:1137）。
 *
 * **必须带 Idempotency-Key**（API_SPEC.md:2439）：这个接口真实增减余额，
 * 重复提交会重复发放。后端会把同 key 的第二次请求判为 1011/1012。
 * 这里要求调用方显式传入 key，而不是替它生成 UUID——
 * 自动生成等于每次点击都是新请求，幂等就失效了。
 */
export function adjustUserQuota(
  id: number,
  payload: {
    quotaType: 'TOKEN' | 'STORAGE' | 'CALL'
    amount: number
    reason: string
    expireAt?: string | null
  },
  idempotencyKey: string
): Promise<QuotaAdjustResult> {
  return api.post<QuotaAdjustResult>(
    `/admin/users/${id}/quota/adjust`,
    payload,
    { 'Idempotency-Key': idempotencyKey }
  )
}
