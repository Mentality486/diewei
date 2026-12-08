/**
 * 后台订阅管理（A-60 / A-61 / A-63）。
 *
 * 对齐 `tools/api/api_endpoints.py:968-996` 与 Quota 无关的套餐/订阅 DTO。
 * 注意：契约里没有「续费记录 / 退款记录」接口（A-62），故不提供对应页面。
 */

import { api } from './http'
import type { OffsetPage } from './types'

/**
 * 订阅套餐（后台专用 `AdminPlanDto`，api_schemas.py）。
 *
 * 后台契约补了 `id`（PATCH 需要）、`status`、`sortOrder`；用户端 `PlanDto` 仍不含这些。
 */
export interface Plan {
  id: number
  code: string
  name: string
  tier?: string | null
  priceMonthly: number
  priceYearly?: number | null
  currency: string
  monthlyTokenQuota: number
  storageQuotaBytes: number
  knowledgeDocLimit: number
  agentLimit: number
  features?: Record<string, unknown>
  /** 上下架状态（后台补充字段）。 */
  status: 'ACTIVE' | 'DISABLED'
  sortOrder: number
}

/** 新建/更新套餐（`PlanUpsertRequest`，api_schemas.py:1590）。 */
export interface PlanUpsertRequest {
  code?: string
  name?: string
  tier?: string
  priceMonthly?: number
  priceYearly?: number | null
  currency?: string
  monthlyTokenQuota?: number
  storageQuotaBytes?: number
  knowledgeDocLimit?: number
  agentLimit?: number
  features?: Record<string, unknown>
  status?: 'ACTIVE' | 'DISABLED'
  sortOrder?: number
  reason: string
}

/** 订阅（`SubscriptionDto`，api_schemas.py:1070）。 */
export interface Subscription {
  id: number
  planCode: string
  planName: string
  status: 'ACTIVE' | 'PAST_DUE' | 'CANCELLED' | 'EXPIRED'
  billingCycle: 'MONTHLY' | 'YEARLY'
  currentPeriodStart: string
  currentPeriodEnd: string
  autoRenew: boolean
  cancelledAt?: string | null
  entitlements?: Record<string, unknown>
}

export function listPlans(): Promise<{ items: Plan[] }> {
  return api.get<{ items: Plan[] }>('/admin/subscription-plans')
}

export function createPlan(body: PlanUpsertRequest): Promise<Plan> {
  return api.post<Plan>('/admin/subscription-plans', body)
}

export function updatePlan(id: number, body: PlanUpsertRequest): Promise<Plan> {
  return api.patch<Plan>(`/admin/subscription-plans/${id}`, body)
}

export function listSubscriptions(query: {
  planCode?: string
  status?: Subscription['status']
  page?: number
  size?: number
}): Promise<OffsetPage<Subscription>> {
  return api.get<OffsetPage<Subscription>>('/admin/subscriptions', { ...query })
}

export function listExpiringSubscriptions(query: {
  days?: number
  page?: number
  size?: number
}): Promise<OffsetPage<Subscription>> {
  return api.get<OffsetPage<Subscription>>('/admin/subscriptions/expiring', { ...query })
}
