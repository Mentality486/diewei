/**
 * 权限码常量。
 *
 * 取值来自 `database/migrations/V6__initial_data.sql:42-64` 的 permission 表种子，
 * 与后端 `com.diewei.common.security.PermissionCode` 完全一致（21 个）。
 *
 * 为什么前端要抄一份而不是从接口拉：
 * 路由守卫在应用启动、还没登录成功时就要判断可见性，那时没有接口可调。
 * 登录后 `GET /admin/me` 返回的 permissions 才是权威；这份常量只用于
 * 路由表声明式标注 `meta.permission`，真实拦截仍以后端 2002 为准。
 * 前端隐藏按钮不是安全边界——绕过前端直接调接口，后端必须拒绝。
 */

export const PermissionCode = {
  DASHBOARD_READ: 'dashboard:read',
  USER_READ: 'user:read',
  USER_WRITE: 'user:write',
  AGENT_READ: 'agent:read',
  MODEL_READ: 'model:read',
  MODEL_WRITE: 'model:write',
  QUOTA_READ: 'quota:read',
  QUOTA_WRITE: 'quota:write',
  SUBSCRIPTION_READ: 'subscription:read',
  SUBSCRIPTION_WRITE: 'subscription:write',
  CONTENT_READ: 'content:read',
  JOB_READ: 'job:read',
  JOB_WRITE: 'job:write',
  CONFIG_READ: 'config:read',
  CONFIG_WRITE: 'config:write',
  SYSTEM_READ: 'system:read',
  AUDIT_READ: 'audit:read',
  ADMIN_READ: 'admin:read',
  ADMIN_WRITE: 'admin:write',
  DELETION_READ: 'deletion:read',
  DELETION_WRITE: 'deletion:write'
} as const

export type PermissionCodeValue = (typeof PermissionCode)[keyof typeof PermissionCode]

/** 权限码中文名，用于「无权限」提示的兜底文案。 */
export const PermissionLabel: Record<string, string> = {
  'dashboard:read': '数据总览查看',
  'user:read': '用户查询',
  'user:write': '用户封禁解封',
  'agent:read': 'Agent 查询',
  'model:read': '模型查看',
  'model:write': '模型配置',
  'quota:read': '额度查看',
  'quota:write': '额度调整',
  'subscription:read': '订阅查看',
  'subscription:write': '订阅管理',
  'content:read': '内容与存储查看',
  'job:read': '任务查看',
  'job:write': '任务重试',
  'config:read': '配置查看',
  'config:write': '配置发布',
  'system:read': '系统状态查看',
  'audit:read': '审计日志查看',
  'admin:read': '管理员查看',
  'admin:write': '管理员管理',
  'deletion:read': '删除申请查看',
  'deletion:write': '删除申请处理'
}
