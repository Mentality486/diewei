/**
 * 统一响应体与错误码的类型定义。
 *
 * 与后端 {@code com.diewei.common.api.ApiResponse} 和
 * {@code docs/04-api/ERROR_CODES.md} 一一对应。改这里必须同步改后端，
 * 否则前端会把 1004 当成 500 展示。
 */

/** 后端统一响应体。 */
export interface ApiResponse<T> {
  code: string
  message: string
  data: T | null
  requestId: string
  timestamp: number
}

/** 游标分页（后台不使用，端用户 API 用；此处仅告示差异）。 */
export interface CursorPage<T> {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
}

/** 服务端分页（后台统一使用，带 total）。 */
export interface OffsetPage<T> {
  items: T[]
  total: number
  page: number
  size: number
}

/** 字段级校验错误。 */
export interface FieldError {
  field: string
  message: string
}

export interface ValidationDetail {
  fieldErrors: FieldError[]
}

/**
 * 前端关心的错误码子集。
 *
 * 只列后端会返回给后台的码；全量 111 个见 docs/04-api/ERROR_CODES.md。
 * 常量而非枚举：后端新增码时前端不需要同步发版，只是多走 default 分支的文案。
 */
export const ErrorCode = {
  OK: '0',
  INVALID_PARAM: '1001',
  UNAUTHENTICATED: '1002',
  FORBIDDEN: '1003',
  NOT_FOUND: '1004',
  RATE_LIMITED: '1005',
  CONFLICT: '1006',
  INTERNAL_ERROR: '1007',
  SERVICE_UNAVAILABLE: '1008',
  // 后台认证（20xx）
  ADMIN_AUTH_REQUIRED: '2001',
  ADMIN_PERMISSION_DENIED: '2002',
  ADMIN_ACCOUNT_LOCKED: '2003',
  ADMIN_TOTP_REQUIRED: '2004',
  ADMIN_TOTP_INVALID: '2005',
  ADMIN_CANNOT_MODIFY_SELF: '2006',
  ADMIN_LAST_SUPER_ADMIN: '2007',
  CONFIG_NOT_EDITABLE: '2008',
  CONFIG_VALUE_INVALID: '2009',
  USER_NOT_FOUND: '2010',
  USER_STATE_INVALID: '2011',
  REASON_REQUIRED: '2012',
  CONTENT_ACCESS_FORBIDDEN: '2013',
  // 2014（R-OPS-02）：邮件通道未接入时，新建管理员且要求发邀请会被拒。
  ADMIN_ONBOARDING_UNAVAILABLE: '2014'
} as const

export type ErrorCodeValue = (typeof ErrorCode)[keyof typeof ErrorCode]
