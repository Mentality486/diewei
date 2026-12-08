/**
 * 后台额度管理（A-50~A-53）。
 *
 * 路径与 DTO 严格对齐 `tools/api/api_endpoints.py:883-914` 与
 * `tools/api/api_schemas.py` 的 QuotaAccountDto / QuotaTransactionDto /
 * QuotaRuleDto / QuotaAnomalyDto。额度是钱，任何写操作都必须带 reason。
 */

import { api } from './http'
import type { OffsetPage } from './types'
import type { QuotaAccount } from './admin'

export type QuotaType = 'TOKEN' | 'STORAGE' | 'CALL'

/** 后台额度账户（`AdminQuotaAccountDto`）：在用户端 `QuotaAccountDto` 之上补 accountId / userId。 */
export interface AdminQuotaAccount extends QuotaAccount {
  accountId: number
  userId: number
}

/** 额度流水（`QuotaTransactionDto`，api_schemas.py:1017）。 */
export interface QuotaTransaction {
  id: number
  quotaType: QuotaType
  txType: 'GRANT' | 'RESERVE' | 'SETTLE' | 'RELEASE' | 'REFUND' | 'EXPIRE' | 'ADMIN_ADJUST'
  /** 变动量，正负号表示增减。 */
  amount: number
  balanceAfter: number
  refType?: string | null
  refId?: number | null
  remark?: string | null
  createdAt: string
}

/** 计费/赠送规则（`QuotaRuleDto`，api_schemas.py:1469）。 */
export interface QuotaRule {
  id: number
  ruleType: 'BILLING' | 'CREDIT'
  code: string
  name: string
  unit?: string | null
  unitPrice?: number | null
  currency?: string | null
  triggerEvent?: string | null
  amount?: number | null
  maxPerPeriod?: number | null
  period?: string | null
  priority?: number
  effectiveFrom?: string | null
  effectiveTo?: string | null
  status: 'ACTIVE' | 'DISABLED'
  remark?: string | null
}

/** 更新规则的单项（`QuotaRuleUpsertItem`，api_schemas.py:1494）。 */
export interface QuotaRuleUpsertItem {
  ruleType: 'BILLING' | 'CREDIT'
  code: string
  name: string
  unit?: string
  unitPrice?: number
  currency?: string
  triggerEvent?: string
  amount?: number
  maxPerPeriod?: number
  period?: string
  priority?: number
  effectiveFrom?: string
  effectiveTo?: string
  status?: 'ACTIVE' | 'DISABLED'
  remark?: string
}

/** 额度异常（`QuotaAnomalyDto`，api_schemas.py:1511）。 */
export interface QuotaAnomaly {
  accountId: number
  userId: number
  quotaType: QuotaType
  anomalyType: 'NEGATIVE_BALANCE' | 'OVER_GRANT' | 'SETTLE_MISMATCH'
  balance: number
  expected?: number | null
  diff?: number | null
  detectedAt: string
}

/** 后台额度账户列表（A-51）。 */
export function listQuotaAccounts(query: {
  userId?: number
  quotaType?: QuotaType
  lowBalance?: boolean
  page?: number
  size?: number
}): Promise<OffsetPage<AdminQuotaAccount>> {
  return api.get<OffsetPage<AdminQuotaAccount>>('/admin/quota/accounts', { ...query })
}

/** 额度流水（A-52）。 */
export function listQuotaTransactions(query: {
  userId?: number
  txType?: QuotaTransaction['txType']
  from?: string
  to?: string
  page?: number
  size?: number
}): Promise<OffsetPage<QuotaTransaction>> {
  return api.get<OffsetPage<QuotaTransaction>>('/admin/quota/transactions', { ...query })
}

/** 计费与赠送规则列表（A-50）。 */
export function getQuotaRules(): Promise<{ items: QuotaRule[] }> {
  return api.get<{ items: QuotaRule[] }>('/admin/quota/rules')
}

/** 按 code 批量 upsert 规则（整批生效，必须带 reason）。 */
export function updateQuotaRules(payload: {
  items: QuotaRuleUpsertItem[]
  reason: string
}): Promise<{ items: QuotaRule[] }> {
  return api.put<{ items: QuotaRule[] }>('/admin/quota/rules', payload)
}

/** 额度异常记录（A-53）。 */
export function listQuotaAnomalies(query: {
  page?: number
  size?: number
}): Promise<OffsetPage<QuotaAnomaly>> {
  return api.get<OffsetPage<QuotaAnomaly>>('/admin/quota/anomalies', { ...query })
}
