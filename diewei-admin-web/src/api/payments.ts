/**
 * 后台支付订单（A-63）。
 *
 * 对齐 `tools/api/api_endpoints.py` 的 `/api/v1/admin/payments/orders`：
 * 只读，权限复用 `subscription:read`。不展示渠道密钥、不展示用户隐私正文。
 */

import { api } from './http'
import type { OffsetPage } from './types'

export type PaymentChannel = 'WECHAT' | 'ALIPAY'
export type PaymentStatus = 'CREATED' | 'PAID' | 'CLOSED' | 'FAILED'
export type BillingCycle = 'MONTHLY' | 'YEARLY'

/** 后台支付订单（`AdminPaymentOrderDto`）。 */
export interface AdminPaymentOrder {
  orderNo: string
  userId: number
  username?: string | null
  channel: PaymentChannel
  status: PaymentStatus
  planCode: string
  billingCycle: BillingCycle
  amountCents: number
  currency: string
  subject?: string | null
  externalTradeNo?: string | null
  failReason?: string | null
  expiresAt?: string | null
  paidAt?: string | null
  createdAt: string
}

export function listPaymentOrders(query: {
  channel?: PaymentChannel
  status?: PaymentStatus
  orderNo?: string
  limit?: number
  offset?: number
}): Promise<OffsetPage<AdminPaymentOrder>> {
  return api.get<OffsetPage<AdminPaymentOrder>>('/admin/payments/orders', { ...query })
}

export function getPaymentOrder(orderNo: string): Promise<AdminPaymentOrder> {
  return api.get<AdminPaymentOrder>(`/admin/payments/orders/${orderNo}`)
}
