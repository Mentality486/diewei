import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { PermissionCode } from '@/api/permissions'

/**
 * 路由表。
 *
 * `meta.permission` 是声明式的可见性标注——它决定「菜单是否出现、能否直达」，
 * **不是安全边界**。真正的拦截在后端：前端隐藏了按钮，攻击者仍可直接 POST，
 * 那时后端必须按 RBAC 返回 2002。
 *
 * 页面编号对应 `docs/01-product/ADMIN_PAGE_LIST.md` 的 A-xx。
 *
 * <b>本阶段只登记已完成纵向闭环的页面。</b>
 * ADMIN_PAGE_LIST 共 41 个页面，阶段 5 的出口条件是「工程结构落地 + pnpm build 通过」，
 * 不是「41 个页面全做完」。把没实现的页面登记进来、用空组件占位，会让
 * `pnpm build` 绿灯而实际跑起来是 13 个白屏——那正是 AGENTS.md §5.1 禁止的
 * 「空文件冒充完成」。所以下列页面之外的一律不登记，阶段 6 逐批补：
 *
 *   待补（阶段 6，按批次）：A-24 删除申请、A-30/A-31 Agent、A-40~A-45 模型、
 *   A-50~A-53 额度规则/流水/异常、A-60~A-63 订阅套餐/记录/到期、
 *   A-70~A-72 内容与存储、A-81 配置历史、A-82 安全策略、A-90~A-92 任务、
 *   A-101 角色管理、A-110/A-111 审计。
 */
const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/',
    component: () => import('@/layouts/AdminLayout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/dashboard/OverviewView.vue'),
        meta: { title: '数据总览', permission: PermissionCode.DASHBOARD_READ, icon: 'DataBoard' }
      },
      {
        path: 'dashboard/health',
        name: 'dashboard-health',
        component: () => import('@/views/dashboard/HealthView.vue'),
        meta: { title: '系统运行状态', permission: PermissionCode.SYSTEM_READ, icon: 'Monitor' }
      },
      {
        path: 'users',
        name: 'users',
        component: () => import('@/views/users/UserListView.vue'),
        meta: { title: '用户管理', permission: PermissionCode.USER_READ, icon: 'User' }
      },
      {
        path: 'users/:id(\\d+)',
        name: 'user-detail',
        component: () => import('@/views/users/UserDetailView.vue'),
        // 详情页不出现在菜单里：它靠列表点进去，独立成菜单项会让人以为可以乱输 ID
        meta: { title: '用户详情', permission: PermissionCode.USER_READ, hidden: true }
      },
      {
        path: 'me',
        name: 'me',
        component: () => import('@/views/me/ProfileView.vue'),
        meta: { title: '我的账号', icon: 'Avatar' }
      },
      {
        path: '403',
        name: 'forbidden',
        component: () => import('@/views/error/ForbiddenView.vue'),
        meta: { title: '无权限' }
      }
    ]
  },
  {
    // 未匹配路径单列：落 403 会让「路径拼错」与「没权限」混淆
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/error/NotFoundView.vue'),
    meta: { public: true, title: '页面不存在' }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  // 公开页（登录、404）直接放行；但已登录时访问 /login 要弹回首页，
  // 否则用户会看到一个「已经登着却让你登」的怪页面
  if (to.meta.public === true) {
    if (to.name === 'login' && auth.isLoggedIn) {
      return { name: 'dashboard' }
    }
    return true
  }

  // 刷新页面后内存里没有身份，先用 sessionStorage 里的 token 恢复
  if (!auth.initialized) {
    const ok = await auth.restore()
    if (!ok) {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }

  // 权限不满足：跳 403 而不是静默回首页——静默回首页会让用户以为功能不存在，
  // 而 403 页会明确告知缺哪个权限码，便于找管理员申请
  const required = to.meta.permission as string | string[] | undefined
  if (required && !auth.has(required)) {
    // 带上缺的权限码，403 页才能说清「你缺的是 user:write 还是 quota:read」
    const permission = Array.isArray(required) ? required : [required]
    return { name: 'forbidden', query: { path: to.fullPath, permission } }
  }

  return true
})

router.afterEach((to) => {
  const base = '迭未 · 管理后台'
  const title = to.meta.title as string | undefined
  document.title = title ? `${title} | ${base}` : base
})

export default router
