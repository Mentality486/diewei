/**
 * 后台模型管理（A-40~A-45）。
 *
 * 对齐 `tools/api/api_endpoints.py:1123-1170` 与 ProviderDto / AdminModelDto /
 * ModelFailureDto / UsageAggregateDto。**供应商接口永不返回密钥字段**——
 * 密钥只走环境变量，前端也不该有密钥输入框。
 */

import { api } from './http'
import type { OffsetPage } from './types'

export type ModelType = 'CHAT' | 'EMBEDDING' | 'ASR' | 'TTS' | 'IMAGE'
export type ProviderStatus = 'ACTIVE' | 'DISABLED'

/** 供应商（`ProviderDto`，api_schemas.py:1190）。 */
export interface Provider {
  id: number
  code: string
  name: string
  protocol: 'OPENAI' | 'ANTHROPIC' | 'GEMINI' | 'CUSTOM'
  baseUrl: string
  apiPath?: string
  authType?: 'BEARER' | 'HEADER' | 'QUERY'
  timeoutMs?: number
  maxRetries?: number
  supportsStream?: boolean
  status: ProviderStatus
  sortOrder?: number
}

/** 新建/更新供应商（`ProviderUpsertRequest`，api_schemas.py:1207）。 */
export interface ProviderUpsertRequest {
  code?: string
  name?: string
  protocol?: Provider['protocol']
  baseUrl?: string
  apiPath?: string
  authType?: Provider['authType']
  timeoutMs?: number
  maxRetries?: number
  supportsStream?: boolean
  status?: ProviderStatus
  sortOrder?: number
}

/** 模型能力（`ModelCapabilityDto` / `ModelCapabilityInput`）。 */
export interface ModelCapability {
  capability: string
  level: 'FULL' | 'PARTIAL' | 'NONE'
  remark?: string
}

/** 后台模型（`AdminModelDto`，api_schemas.py:1220）。 */
export interface AdminModel {
  id: number
  providerCode: string
  code: string
  displayName: string
  upstreamName: string
  modelType: ModelType
  contextWindow: number
  maxOutputTokens: number
  inputPricePer1k?: number | null
  outputPricePer1k?: number | null
  currency?: string
  isPlatform: boolean
  isDefault: boolean
  status: 'ACTIVE' | 'DISABLED' | 'DEPRECATED'
  capabilities?: ModelCapability[]
}

/** 新建/更新模型（`AdminModelUpsertRequest`，api_schemas.py:1240）。 */
export interface AdminModelUpsertRequest {
  providerCode?: string
  code?: string
  displayName?: string
  upstreamName?: string
  modelType?: ModelType
  contextWindow?: number
  maxOutputTokens?: number
  inputPricePer1k?: number | null
  outputPricePer1k?: number | null
  currency?: string
  isPlatform?: boolean
  isDefault?: boolean
  status?: AdminModel['status']
  capabilities?: ModelCapability[]
}

/** 模型测试结果（`ModelTestResult`，api_schemas.py:1265）。 */
export interface ModelTestResult {
  ok: boolean
  httpStatus?: number
  latencyMs?: number
  normalizedError?: string | null
  rawError?: string | null
  replyPreview?: string | null
}

/** 调用失败记录（`ModelFailureDto`，api_schemas.py:1273）。 */
export interface ModelFailure {
  id: number
  modelCode: string
  userId: number
  errorCode: string
  latencyMs: number
  requestId: string
  createdAt: string
}

/** 用量聚合行（`UsageAggregateDto`，api_schemas.py:1521）。 */
export interface UsageAggregate {
  key: string
  day?: string | null
  modelCode?: string | null
  userId?: number | null
  requestCount: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
  failureCount?: number
  estimatedCost: number
  currency?: string
}

export function listProviders(): Promise<{ items: Provider[] }> {
  return api.get<{ items: Provider[] }>('/admin/model-providers')
}

export function createProvider(body: ProviderUpsertRequest): Promise<Provider> {
  return api.post<Provider>('/admin/model-providers', body)
}

export function updateProvider(id: number, body: ProviderUpsertRequest): Promise<Provider> {
  return api.patch<Provider>(`/admin/model-providers/${id}`, body)
}

export function listModels(query: {
  providerCode?: string
  modelType?: ModelType
  status?: AdminModel['status']
}): Promise<{ items: AdminModel[] }> {
  return api.get<{ items: AdminModel[] }>('/admin/models', { ...query })
}

/** 单个模型详情（`GET /admin/models/{id}`）。不存在后端返 1004。 */
export function getModel(id: number): Promise<AdminModel> {
  return api.get<AdminModel>(`/admin/models/${id}`)
}

export function createModel(body: AdminModelUpsertRequest): Promise<AdminModel> {  return api.post<AdminModel>('/admin/models', body)
}

export function updateModel(id: number, body: AdminModelUpsertRequest): Promise<AdminModel> {
  return api.patch<AdminModel>(`/admin/models/${id}`, body)
}

export function testModel(
  id: number,
  body: { prompt?: string; credentialMode?: 'PLATFORM' | 'BYOK' }
): Promise<ModelTestResult> {
  return api.post<ModelTestResult>(`/admin/models/${id}/test`, body)
}

export function listModelFailures(query: {
  modelCode?: string
  errorCode?: string
  from?: string
  to?: string
  page?: number
  size?: number
}): Promise<OffsetPage<ModelFailure>> {
  return api.get<OffsetPage<ModelFailure>>('/admin/model-failures', { ...query })
}

export function listModelUsage(query: {
  from?: string
  to?: string
  modelCode?: string
  groupBy?: 'DAY' | 'MODEL' | 'USER'
  page?: number
  size?: number
}): Promise<OffsetPage<UsageAggregate>> {
  return api.get<OffsetPage<UsageAggregate>>('/admin/model-usage', { ...query })
}
