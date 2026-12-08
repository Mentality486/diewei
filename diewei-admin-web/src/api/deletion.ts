/**
 * 后台注销申请（A-24）。
 *
 * 对齐 `tools/api/api_endpoints.py:1301-1311`。立即执行注销仅 SUPER_ADMIN，
 * 需二次确认 + reason + confirmSubjectHash（防误操作）。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/** 注销申请（`DeletionRequestDto`，api_schemas.py:1444）。 */
export interface DeletionRequest {
  id: number
  userId?: number | null
  userEmail?: string | null
  scopeType: 'ACCOUNT' | 'CONVERSATION' | 'MEMORY' | 'MEMORY_RANGE'
  status: 'COOLING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'
  requestedAt: string
  executeAt?: string
  startedAt?: string | null
  finishedAt?: string | null
  stepStatus?: Record<string, string>
  errorMessage?: string | null
}

export function listDeletionRequests(query: {
  status?: DeletionRequest['status']
  page?: number
  size?: number
}): Promise<OffsetPage<DeletionRequest>> {
  return api.get<OffsetPage<DeletionRequest>>('/admin/deletion-requests', { ...query })
}

export function executeDeletion(
  id: number,
  body: { reason: string; confirmSubjectHash: string }
): Promise<DeletionRequest> {
  return api.post<DeletionRequest>(`/admin/deletion-requests/${id}/execute`, body)
}
