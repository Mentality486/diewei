import axios, {
  type AxiosInstance,
  type AxiosResponse,
  type InternalAxiosRequestConfig
} from 'axios'
import { ElMessage } from 'element-plus'
import type { ApiResponse } from './types'
import { ErrorCode } from './types'

/**
 * 后台 HTTP 客户端。
 *
 * 三个职责：注入 token、把统一响应体拆封、把错误码转成人能看懂的提示。
 *
 * 不在这里做「401 就跳登录页」——跳转需要 router 实例，而 router 又依赖本模块，
 * 会形成循环依赖。交给 `util/auth.ts` 的会话失效回调，由 store 注册。
 */

const BASE_URL = '/api/v1'

/** 会话失效回调，由 auth store 在初始化时注册。 */
let onSessionExpired: (() => void) | null = null

export function setSessionExpiredHandler(fn: () => void): void {
  onSessionExpired = fn
}

/** 读取 access token（内存 + sessionStorage，不用 localStorage）。 */
const TOKEN_KEY = 'diewei_admin_access_token'

export function getToken(): string | null {
  return sessionStorage.getItem(TOKEN_KEY)
}

export function setToken(token: string): void {
  sessionStorage.setItem(TOKEN_KEY, token)
}

export function clearToken(): void {
  sessionStorage.removeItem(TOKEN_KEY)
}

const http: AxiosInstance = axios.create({
  baseURL: BASE_URL,
  timeout: 30_000,
  headers: { 'Content-Type': 'application/json' }
})

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response: AxiosResponse<ApiResponse<unknown>>) => response,
  (error: unknown) => {
    // 网络层错误（超时/断网/后端未起）没有 response，与业务错误分开处理：
    // 前者提示"网络异常"，后者按错误码给具体原因
    if (!axios.isAxiosError(error)) {
      ElMessage.error('请求失败，请重试')
      return Promise.reject(error)
    }
    if (error.code === 'ECONNABORTED') {
      ElMessage.error('请求超时，请稍后重试')
      return Promise.reject(error)
    }
    const status = error.response?.status
    const body = error.response?.data as ApiResponse<unknown> | undefined
    if (!status) {
      ElMessage.error('网络异常，请检查网络后重试')
      return Promise.reject(error)
    }
    if (status === 401 || body?.code === ErrorCode.ADMIN_AUTH_REQUIRED) {
      // 后台 token 域隔离：端用户 token 打 /admin/** 也是 401，此处一并登出
      onSessionExpired?.()
      ElMessage.error(body?.message ?? '登录已失效，请重新登录')
      return Promise.reject(error)
    }
    if (status === 403 || body?.code === ErrorCode.ADMIN_PERMISSION_DENIED) {
      // 后端会在 data.requiredPermission 里给出缺的权限码（ERROR_CODES 2002）
      ElMessage.error(body?.message ?? '缺少操作权限')
      return Promise.reject(error)
    }
    if (status === 423) {
      ElMessage.error(body?.message ?? '账号已锁定')
      return Promise.reject(error)
    }
    if (status >= 500 && !body?.message) {
      // 5xx 且后端未给出文案：说明是兜底分支，只暴露 requestId 供排查
      ElMessage.error(`服务异常，请联系运维（请求号 ${body?.requestId ?? '未知'}）`)
      return Promise.reject(error)
    }
    ElMessage.error(body?.message ?? '请求失败')
    return Promise.reject(error)
  }
)

/**
 * 解包统一响应体。
 *
 * 后端约定 HTTP 2xx 时 `code === "0"`；非 0 视为业务失败并要求显式处理，
 * 避免调用方把失败响应当成功往下传。
 */
function unwrap<T>(resp: AxiosResponse<ApiResponse<T>>): T {
  const body = resp.data
  if (body.code !== ErrorCode.OK) {
    throw new Error(`${body.code}: ${body.message}`)
  }
  // data 允许为 null（删除类接口无返回体），用泛型 T = void 承接
  return body.data as T
}

export const api = {
  get<T>(url: string, params?: Record<string, unknown>): Promise<T> {
    return http.get<ApiResponse<T>>(url, { params }).then(unwrap)
  },
  post<T>(url: string, data?: unknown, headers?: Record<string, string>): Promise<T> {
    return http.post<ApiResponse<T>>(url, data, { headers }).then(unwrap)
  },
  put<T>(url: string, data?: unknown): Promise<T> {
    return http.put<ApiResponse<T>>(url, data).then(unwrap)
  },
  patch<T>(url: string, data?: unknown): Promise<T> {
    return http.patch<ApiResponse<T>>(url, data).then(unwrap)
  },
  delete<T>(url: string): Promise<T> {
    return http.delete<ApiResponse<T>>(url).then(unwrap)
  }
}

export default http
