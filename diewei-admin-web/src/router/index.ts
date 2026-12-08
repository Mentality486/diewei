import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { PermissionCode } from '@/api/permissions'

/**
 * 路由表（第 10 批：后台 39 页全量接线）。
 *
 * `meta.permission` 是声明式可见性标注——决定「菜单是否出现、能否直达」，
 * **不是安全边界**。真正的拦截在后端：前端隐藏了按钮，攻击者仍可直接 POST，
 * 那时后端必须按 RBAC 返回 2002。
 *
 * `meta.group` 只影响左侧菜单分组，不影响权限。
 * 页面编号对应 `docs/01-product/ADMIN_PAGE_LIST.md` 的 A-xx。
 *
 * <b>未登记的三页</b>：A-30/A-31（Agent 管理）、A-62（续费/退款记录）——
 * 后端当前没有对应 admin 端点，按 AGENTS §5.1「禁止空组件占位」不予登记，
 * 详见 `docs/05-engineering/STAGE6_BATCH10_ACCEPTANCE_REPORT.md`。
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
      // ---- 概览 ----
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/dashboard/OverviewView.vue'),
        meta: { title: '数据总览', permission: PermissionCode.DASHBOARD_READ, icon: 'DataBoard', group: '概览' }
      },
      {
        path: 'dashboard/health',
        name: 'dashboard-health',
        component: () => import('@/views/dashboard/HealthView.vue'),
        meta: { title: '系统运行状态', permission: PermissionCode.SYSTEM_READ, icon: 'Monitor', group: '概览' }
      },

      // ---- 用户 ----
      {
        path: 'users',
        name: 'users',
        component: () => import('@/views/users/UserListView.vue'),
        meta: { title: '用户管理', permission: PermissionCode.USER_READ, icon: 'User', group: '用户' }
      },
      {
        path: 'users/:id(\\d+)',
        name: 'user-detail',
        component: () => import('@/views/users/UserDetailView.vue'),
        meta: { title: '用户详情', permission: PermissionCode.USER_READ, hidden: true, group: '用户' }
      },
      {
        path: 'deletion-requests',
        name: 'deletion-requests',
        component: () => import('@/views/deletion/DeletionRequestListView.vue'),
        meta: { title: '注销申请', permission: PermissionCode.DELETION_READ, icon: 'Delete', group: '用户' }
      },

      // ---- 模型 ----
      {
        path: 'models/providers',
        name: 'model-providers',
        component: () => import('@/views/models/ProvidersView.vue'),
        meta: { title: '供应商', permission: PermissionCode.MODEL_READ, icon: 'Connection', group: '模型' }
      },
      {
        path: 'models',
        name: 'models',
        component: () => import('@/views/models/ModelsView.vue'),
        meta: { title: '模型列表', permission: PermissionCode.MODEL_READ, icon: 'Cpu', group: '模型' }
      },
      {
        path: 'models/failures',
        name: 'model-failures',
        component: () => import('@/views/models/ModelFailuresView.vue'),
        meta: { title: '失败记录', permission: PermissionCode.MODEL_READ, icon: 'WarningFilled', group: '模型' }
      },
      {
        path: 'models/usage',
        name: 'model-usage',
        component: () => import('@/views/models/ModelUsageView.vue'),
        meta: { title: '用量统计', permission: PermissionCode.MODEL_READ, icon: 'TrendCharts', group: '模型' }
      },
      {
        path: 'models/:id(\\d+)',
        name: 'model-detail',
        component: () => import('@/views/models/ModelDetailView.vue'),
        meta: { title: '模型详情', permission: PermissionCode.MODEL_WRITE, hidden: true, group: '模型' }
      },
      {
        path: 'models/:id(\\d+)/test',
        name: 'model-test',
        component: () => import('@/views/models/ModelTestView.vue'),
        meta: { title: '模型连通性测试', permission: PermissionCode.MODEL_WRITE, hidden: true, group: '模型' }
      },

      // ---- 额度 ----
      {
        path: 'quota/accounts',
        name: 'quota-accounts',
        component: () => import('@/views/quota/QuotaAccountsView.vue'),
        meta: { title: '额度账户', permission: PermissionCode.QUOTA_READ, icon: 'Wallet', group: '额度' }
      },
      {
        path: 'quota/transactions',
        name: 'quota-transactions',
        component: () => import('@/views/quota/QuotaTransactionsView.vue'),
        meta: { title: '额度流水', permission: PermissionCode.QUOTA_READ, icon: 'Tickets', group: '额度' }
      },
      {
        path: 'quota/rules',
        name: 'quota-rules',
        component: () => import('@/views/quota/QuotaRulesView.vue'),
        meta: { title: '计费与赠送规则', permission: PermissionCode.QUOTA_READ, icon: 'Money', group: '额度' }
      },
      {
        path: 'quota/anomalies',
        name: 'quota-anomalies',
        component: () => import('@/views/quota/QuotaAnomaliesView.vue'),
        meta: { title: '额度异常', permission: PermissionCode.QUOTA_READ, icon: 'Aim', group: '额度' }
      },

      // ---- 订阅 ----
      {
        path: 'subscriptions/plans',
        name: 'subscription-plans',
        component: () => import('@/views/subscriptions/SubscriptionPlansView.vue'),
        meta: { title: '套餐管理', permission: PermissionCode.SUBSCRIPTION_READ, icon: 'Box', group: '订阅' }
      },
      {
        path: 'subscriptions',
        name: 'subscriptions',
        component: () => import('@/views/subscriptions/SubscriptionsView.vue'),
        meta: { title: '订阅用户', permission: PermissionCode.SUBSCRIPTION_READ, icon: 'CreditCard', group: '订阅' }
      },
      {
        path: 'subscriptions/expiring',
        name: 'subscriptions-expiring',
        component: () => import('@/views/subscriptions/ExpiringSubscriptionsView.vue'),
        meta: { title: '即将到期', permission: PermissionCode.SUBSCRIPTION_READ, icon: 'AlarmClock', group: '订阅' }
      },

      // ---- 内容 ----
      {
        path: 'content/documents',
        name: 'content-documents',
        component: () => import('@/views/content/ContentDocumentsView.vue'),
        meta: { title: '文档处理任务', permission: PermissionCode.CONTENT_READ, icon: 'Document', group: '内容' }
      },
      {
        path: 'content/storage',
        name: 'content-storage',
        component: () => import('@/views/content/ContentStorageView.vue'),
        meta: { title: '知识库存储', permission: PermissionCode.CONTENT_READ, icon: 'FolderOpened', group: '内容' }
      },
      {
        path: 'content/cleanup',
        name: 'content-cleanup',
        component: () => import('@/views/content/CleanupTasksView.vue'),
        meta: { title: '媒体清理', permission: PermissionCode.CONTENT_READ, icon: 'DeleteFilled', group: '内容' }
      },

      // ---- 任务 ----
      {
        path: 'jobs',
        name: 'jobs',
        component: () => import('@/views/jobs/JobListView.vue'),
        meta: { title: '任务列表', permission: PermissionCode.JOB_READ, icon: 'List', group: '任务' }
      },
      {
        path: 'jobs/cleanup',
        name: 'jobs-cleanup',
        component: () => import('@/views/content/CleanupTasksView.vue'),
        meta: { title: '清理任务', permission: PermissionCode.JOB_READ, icon: 'Brush', group: '任务' }
      },
      {
        path: 'jobs/:id(\\d+)',
        name: 'job-detail',
        component: () => import('@/views/jobs/JobDetailView.vue'),
        meta: { title: '任务详情', permission: PermissionCode.JOB_READ, hidden: true, group: '任务' }
      },

      // ---- 系统 ----
      {
        path: 'settings/config',
        name: 'system-config',
        component: () => import('@/views/settings/SystemConfigView.vue'),
        meta: { title: '系统配置', permission: PermissionCode.CONFIG_READ, icon: 'Setting', group: '系统' }
      },
      {
        path: 'settings/config/history',
        name: 'config-history',
        component: () => import('@/views/settings/ConfigHistoryView.vue'),
        meta: { title: '配置变更历史', permission: PermissionCode.CONFIG_READ, icon: 'Clock', group: '系统' }
      },
      {
        path: 'settings/security',
        name: 'security-policy',
        component: () => import('@/views/settings/SecurityPolicyView.vue'),
        meta: { title: '安全策略', permission: PermissionCode.CONFIG_READ, icon: 'Lock', group: '系统' }
      },

      // ---- 权限 ----
      {
        path: 'admins',
        name: 'admins',
        component: () => import('@/views/admins/AdminAccountsView.vue'),
        meta: { title: '管理员账号', permission: PermissionCode.ADMIN_READ, icon: 'Avatar', group: '权限' }
      },
      {
        path: 'roles',
        name: 'roles',
        component: () => import('@/views/admins/RolesView.vue'),
        meta: { title: '角色与权限', permission: PermissionCode.ADMIN_READ, icon: 'Key', group: '权限' }
      },

      // ---- 审计 ----
      {
        path: 'audit',
        name: 'audit',
        component: () => import('@/views/audit/AuditLogListView.vue'),
        meta: { title: '审计日志', permission: PermissionCode.AUDIT_READ, icon: 'Files', group: '审计' }
      },
      {
        path: 'audit/:id(\\d+)',
        name: 'audit-detail',
        component: () => import('@/views/audit/AuditLogDetailView.vue'),
        meta: { title: '审计详情', permission: PermissionCode.AUDIT_READ, hidden: true, group: '审计' }
      },

      // ---- 支付 ----
      {
        path: 'payments',
        name: 'payments',
        component: () => import('@/views/payments/PaymentOrdersView.vue'),
        meta: { title: '支付订单', permission: PermissionCode.SUBSCRIPTION_READ, icon: 'Wallet', group: '支付' }
      },

      // ---- 我的 ----
      {
        path: 'me',
        name: 'me',
        component: () => import('@/views/me/ProfileView.vue'),
        meta: { title: '我的账号', icon: 'UserFilled', group: '我的' }
      },

      {
        path: '403',
        name: 'forbidden',
        component: () => import('@/views/error/ForbiddenView.vue'),
        meta: { title: '无权限', hidden: true }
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

  if (to.meta.public === true) {
    if (to.name === 'login' && auth.isLoggedIn) {
      return { name: 'dashboard' }
    }
    return true
  }

  if (!auth.initialized) {
    const ok = await auth.restore()
    if (!ok) {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }

  const required = to.meta.permission as string | string[] | undefined
  if (required && !auth.has(required)) {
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
