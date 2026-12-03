import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import type { AdminMe, AdminLoginRequest } from '@/api/admin'
import * as adminApi from '@/api/admin'
import { clearToken, setToken, setSessionExpiredHandler } from '@/api/http'

/**
 * 登录态与权限。
 *
 * token 存 sessionStorage 而非 localStorage：后台会话本来就只有 8 小时，
 * 关掉标签页即失效更符合管理场景的安全预期；localStorage 会让共享电脑上的
 * 下一个使用者直接拿到上一个管理员的后台。
 */
export const useAuthStore = defineStore('auth', () => {
  const me = ref<AdminMe | null>(null)
  const loading = ref(false)
  /** 已登录但权限列表尚未拉取完成时，路由守卫不能放行也不能跳登录页。 */
  const initialized = ref(false)

  const isLoggedIn = computed(() => me.value !== null)
  const permissions = computed(() => new Set(me.value?.permissions ?? []))
  const roles = computed(() => me.value?.roles ?? [])
  const isSuperAdmin = computed(() => roles.value.includes('SUPER_ADMIN'))

  /**
   * 权限判定。
   *
   * 只接受单个码或码数组，不接受通配；SUPER_ADMIN 直接放行，
   * 因为后端 6 个内置角色里 SUPER_ADMIN 拥有全部权限码，
   * 前端再逐个比对只是浪费一次遍历。
   */
  function has(required?: string | string[]): boolean {
    if (!required || (Array.isArray(required) && required.length === 0)) {
      return true
    }
    if (isSuperAdmin.value) {
      return true
    }
    const need = Array.isArray(required) ? required : [required]
    // 多码默认「满足其一即可」：页面通常用最宽的那个权限标注
    return need.some((code) => permissions.value.has(code))
  }

  /** 有权限码但不在集合里就是无权限；用它驱动 router 的 403 分支。 */
  function hasAll(required: string[]): boolean {
    if (isSuperAdmin.value) {
      return true
    }
    return required.every((code) => permissions.value.has(code))
  }

  async function login(payload: AdminLoginRequest): Promise<void> {
    loading.value = true
    try {
      const res = await adminApi.login(payload)
      setToken(res.accessToken)
      me.value = res.admin
      initialized.value = true
      // refresh token 不落前端：后台 refresh 走 httpOnly Cookie 更安全，
      // 若后端不改，refresh 也只在内存里由 http 层负责轮换（见阶段 6 接线）
    } finally {
      loading.value = false
    }
  }

  /** 用已有 token 拉当前身份；失败即视为未登录，不抛给路由。 */
  async function restore(): Promise<boolean> {
    if (initialized.value) {
      return me.value !== null
    }
    loading.value = true
    try {
      me.value = await adminApi.me()
      initialized.value = true
      return true
    } catch {
      clearToken()
      me.value = null
      initialized.value = true
      return false
    } finally {
      loading.value = false
    }
  }

  async function logout(): Promise<void> {
    try {
      await adminApi.logout()
    } catch {
      // 登出失败（token 已过期/网络断）也必须清本地状态，
      // 否则用户会卡在「点登出没反应」——服务端会话反正会过期
    } finally {
      clearToken()
      me.value = null
      initialized.value = false
    }
  }

  /**
   * 注册会话失效回调。
   *
   * 由 http 层在收到 401 时调用。这里只清状态并交给调用方跳转，
   * 不直接 import router——router 依赖本 store，会循环。
   */
  function bindSessionExpiry(onExpired: () => void): void {
    setSessionExpiredHandler(() => {
      clearToken()
      me.value = null
      initialized.value = false
      onExpired()
    })
  }

  return {
    me,
    loading,
    initialized,
    isLoggedIn,
    permissions,
    roles,
    isSuperAdmin,
    has,
    hasAll,
    login,
    restore,
    logout,
    bindSessionExpiry
  }
})
