/**
 * 后台异步任务与内容存储（A-70~A-72 / A-90~A-92）。
 *
 * 对齐 `tools/api/api_endpoints.py:1217-1251`。任务 payload 只返回键名，
 * 不返回值；错误信息与堆栈均脱敏（只给 stackDigest）。
 */

import { api } from './http'
import type { OffsetPage } from './types'

export type JobStatus = 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'DEAD' | 'CANCELLED'

/** 异步任务（`JobDto`，api_schemas.py:1365）。 */
export interface Job {
  id: number
  jobType: string
  status: JobStatus
  attempts: number
  maxAttempts: number
  tenantId?: number | null
  userId?: number | null
  scheduledAt?: string
  startedAt?: string | null
  finishedAt?: string | null
  errorMessage?: string | null
  createdAt: string
}

/** 任务执行日志（`JobExecutionDto`，api_schemas.py:1392）。 */
export interface JobExecution {
  attemptNo: number
  workerId: string
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  durationMs?: number | null
  errorMessage?: string | null
  stackDigest?: string | null
  startedAt: string
}

/** 任务详情（`JobDetailDto`，api_schemas.py:1387）。 */
export interface JobDetail {
  job: Job
  payloadKeys?: string[]
  executions?: JobExecution[]
}

/** 知识库存储统计（`KnowledgeStorageDto`，api_schemas.py:1549）。 */
export interface KnowledgeStorage {
  spaceId: number
  spaceName: string
  agentId: number
  docCount: number
  chunkCount: number
  totalBytes: number
  updatedAt?: string | null
}

/** 媒体清理任务（`CleanupTaskDto`，api_schemas.py:1558）。 */
export interface CleanupTask {
  id: number
  mediaId: number
  reason: 'EXPIRED' | 'ORPHAN' | 'USER_DELETED' | 'ACCOUNT_DELETED' | 'FAILED_UPLOAD'
  status: JobStatus
  beforeCount?: number | null
  afterCount?: number | null
  executeAt?: string | null
  finishedAt?: string | null
  errorMessage?: string | null
}

export function listJobs(query: {
  jobType?: string
  status?: JobStatus
  userId?: number
  from?: string
  to?: string
  page?: number
  size?: number
}): Promise<OffsetPage<Job>> {
  return api.get<OffsetPage<Job>>('/admin/jobs', { ...query })
}

export function getJob(id: number): Promise<JobDetail> {
  return api.get<JobDetail>(`/admin/jobs/${id}`)
}

export function retryJob(
  id: number,
  body: { reason: string; resetAttempts?: boolean }
): Promise<Job> {
  return api.post<Job>(`/admin/jobs/${id}/retry`, body)
}

export function listKnowledgeJobs(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<Job>> {
  return api.get<OffsetPage<Job>>('/admin/knowledge/jobs', { ...query })
}

export function listKnowledgeStorage(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<KnowledgeStorage>> {
  return api.get<OffsetPage<KnowledgeStorage>>('/admin/knowledge/storage', { ...query })
}

export function listCleanupTasks(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<CleanupTask>> {
  return api.get<OffsetPage<CleanupTask>>('/admin/cleanup-tasks', { ...query })
}
