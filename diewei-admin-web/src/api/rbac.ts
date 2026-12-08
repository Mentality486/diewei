/**
 * 后台管理员账号与 RBAC 字典（A-100 / A-101）。
 *
 * 对齐 `tools/api/api_endpoints.py:1025-1056`。新建管理员时初始密码不在此接口返回
 * （走邮件；邮件通道未接入时 sendInvite=true 会报 2014）。需要下发口令时改走
 * 「重置初始口令」接口（该接口在响应中返回一次性口令）。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/** 管理员账号（`AdminAccountDto`，api_schemas.py:1111）。 */
export interface AdminAccount {
  id: number
  username: string
  displayName: string
  email?: string | null
  roles: string[]
  status: 'ACTIVE' | 'DISABLED' | 'LOCKED'
  totpEnabled: boolean
  lastLoginAt?: string | null
  createdAt: string
}

/** 新建管理员（`AdminCreateRequest`，api_schemas.py:1570）。 */
export interface AdminCreateRequest {
  username: string
  displayName: string
  email: string
  roleCodes: string[]
  sendInvite?: boolean
}

/** 更新管理员（`AdminUpdateRequest`，api_schemas.py:1577）。 */
export interface AdminUpdateRequest {
  displayName?: string
  roleCodes?: string[]
  status?: 'ACTIVE' | 'DISABLED'
  reason: string
}

/** 重置口令结果（`AdminPasswordResetResponse`，api_schemas.py:1586）。 */
export interface AdminPasswordResetResponse {
  username: string
  initialPassword: string
}

/** 角色（`RoleDto`，api_schemas.py:1534）。 */
export interface Role {
  id: number
  code: string
  name: string
  description?: string | null
  builtin: boolean
  permissions?: string[]
}

/** 权限码（`PermissionDto`，api_schemas.py:1542）。 */
export interface Permission {
  code: string
  name: string
  module: string
  action: 'READ' | 'WRITE' | 'DELETE' | 'EXECUTE' | 'PUBLISH'
  description?: string | null
}

export function listAdmins(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<AdminAccount>> {
  return api.get<OffsetPage<AdminAccount>>('/admin/admins', { ...query })
}

export function createAdmin(body: AdminCreateRequest): Promise<AdminAccount> {
  return api.post<AdminAccount>('/admin/admins', body)
}

export function updateAdmin(id: number, body: AdminUpdateRequest): Promise<AdminAccount> {
  return api.patch<AdminAccount>(`/admin/admins/${id}`, body)
}

export function resetAdminPassword(
  id: number,
  body: { reason: string }
): Promise<AdminPasswordResetResponse> {
  return api.post<AdminPasswordResetResponse>(`/admin/admins/${id}/reset-password`, body)
}

export function listRoles(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<Role>> {
  return api.get<OffsetPage<Role>>('/admin/roles', { ...query })
}

export function listPermissions(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<Permission>> {
  return api.get<OffsetPage<Permission>>('/admin/permissions', { ...query })
}
