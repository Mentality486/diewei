/**
 * 后台审计日志（A-110 / A-111）。
 *
 * 对齐 `tools/api/api_endpoints.py:1258-1276`。`detail` 已由后端按白名单裁剪，
 * 前端不再二次裁剪，也不提供任何「导出正文」入口。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/** 审计日志（`AuditLogDto`，api_schemas.py:1405）。 */
export interface AuditLog {
  id: number
  actorType: 'USER' | 'ADMIN' | 'SYSTEM'
  actorId?: number | null
  actorName?: string | null
  action: string
  resourceType?: string | null
  resourceId?: number | null
  result: 'SUCCESS' | 'FAILURE' | 'DENIED'
  reason?: string | null
  ipAddress?: string | null
  requestId?: string | null
  createdAt: string
}

/** 审计详情（`AuditLogDetailDto`，api_schemas.py:1425）。 */
export interface AuditLogDetail {
  log: AuditLog
  detail?: Record<string, unknown>
  userAgent?: string | null
}

export function listAuditLogs(query: {
  actorType?: AuditLog['actorType']
  actorId?: number
  action?: string
  resourceType?: string
  from?: string
  to?: string
  page?: number
  size?: number
}): Promise<OffsetPage<AuditLog>> {
  return api.get<OffsetPage<AuditLog>>('/admin/audit-logs', { ...query })
}

export function getAuditLog(id: number): Promise<AuditLogDetail> {
  return api.get<AuditLogDetail>(`/admin/audit-logs/${id}`)
}
