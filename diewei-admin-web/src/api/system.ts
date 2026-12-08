/**
 * 后台系统配置与安全策略（A-80~A-82）。
 *
 * 对齐 `tools/api/api_endpoints.py:1177-1209`。配置项 `is_secret=true` 的值
 * 后端恒返回 `***`，前端不提供「查看明文」入口（也不是没做，是没有这条明文）。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/** 配置项（`ConfigItemDto`，api_schemas.py:1292）。 */
export interface ConfigItem {
  configKey: string
  configValue: string
  valueType: 'STRING' | 'NUMBER' | 'BOOLEAN' | 'JSON'
  groupName?: string
  description?: string
  isSecret: boolean
  editable: boolean
  updatedAt?: string
}

/** 配置变更历史（`ConfigHistoryDto`，api_schemas.py:1313）。 */
export interface ConfigHistory {
  id: number
  configKey: string
  oldValue?: string | null
  newValue: string
  changedBy: number
  changeReason?: string
  requestId?: string
  createdAt: string
}

/** 安全策略（`SecurityPolicyDto`，api_schemas.py:1329）。 */
export interface SecurityPolicy {
  passwordMinLength: number
  passwordRequireLetterDigit: boolean
  loginFailLockThreshold: number
  loginLockMinutes: number
  accessTokenTtlSeconds: number
  refreshTokenTtlDays: number
  adminSessionTtlHours: number
  adminIpWhitelist?: string[]
  sensitiveOpRequireConfirm: boolean
}

/** 更新安全策略（`SecurityPolicyUpdateRequest`，api_schemas.py:1606）。 */
export interface SecurityPolicyUpdateRequest {
  passwordMinLength?: number
  passwordRequireLetterDigit?: boolean
  loginFailLockThreshold?: number
  loginLockMinutes?: number
  accessTokenTtlSeconds?: number
  refreshTokenTtlDays?: number
  adminSessionTtlHours?: number
  adminIpWhitelist?: string[]
  sensitiveOpRequireConfirm?: boolean
  reason: string
}

export function listConfig(groupName?: string): Promise<{ items: ConfigItem[] }> {
  return api.get<{ items: ConfigItem[] }>('/admin/system-config', {
    groupName: groupName || undefined
  })
}

export function updateConfig(payload: {
  items: { configKey: string; configValue: string }[]
  reason: string
}): Promise<{ items: ConfigItem[] }> {
  return api.put<{ items: ConfigItem[] }>('/admin/system-config', payload)
}

export function listConfigHistory(query: {
  configKey?: string
  page?: number
  size?: number
}): Promise<OffsetPage<ConfigHistory>> {
  return api.get<OffsetPage<ConfigHistory>>('/admin/system-config/history', { ...query })
}

export function getSecurityPolicy(): Promise<SecurityPolicy> {
  return api.get<SecurityPolicy>('/admin/security-policy')
}

export function updateSecurityPolicy(
  body: SecurityPolicyUpdateRequest
): Promise<SecurityPolicy> {
  return api.put<SecurityPolicy>('/admin/security-policy', body)
}
