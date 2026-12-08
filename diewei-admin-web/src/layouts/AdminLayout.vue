<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

/**
 * 后台布局：左侧分组菜单 + 顶部条 + 内容区。
 *
 * 菜单项直接从路由表推导（`meta.title` + `meta.permission` + `meta.group`），
 * 不另维护一份菜单配置——两处维护必然漂移，漂移的表现是「菜单能点开但页面 403」。
 *
 * 交互细节都在这里，不在各页重复：
 * - 侧栏可折叠（窄屏自动折叠），折叠状态记 localStorage，刷新后保持；
 * - 顶部面包屑 = 菜单分组 › 当前页标题，详情页显示父级链路；
 * - 右上角是用户下拉（账号 + 角色 + 退出），不再平铺一排按钮。
 */
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

interface MenuItem {
  path: string
  title: string
  group: string
}

interface MenuGroup {
  group: string
  items: MenuItem[]
}

/** 详情页 → 高亮的父菜单项（否则侧边栏没有任何一项是亮的）。 */
const DETAIL_PARENT: Record<string, string> = {
  'user-detail': '/users',
  'model-detail': '/models',
  'model-test': '/models',
  'job-detail': '/jobs',
  'audit-detail': '/audit'
}

/** 从路由表筛出「有标题、未 hidden、有权限」的子路由，并按 meta.group 分组。 */
const menuGroups = computed<MenuGroup[]>(() => {
  const parent = router.getRoutes().find((r) => r.path === '/' && r.children)
  const children = parent?.children ?? []
  const flat: MenuItem[] = []
  for (const r of children) {
    const meta = r.meta as {
      title?: string
      hidden?: boolean
      permission?: string | string[]
      group?: string
    }
    if (!meta.title || meta.hidden === true) {
      continue
    }
    // 菜单只显示有权限的项：显示但点进去 403 是坏体验
    if (meta.permission !== undefined && !auth.has(meta.permission)) {
      continue
    }
    flat.push({ path: `/${r.path}`, title: meta.title, group: meta.group ?? '其他' })
  }
  const order: string[] = []
  const bucket = new Map<string, MenuItem[]>()
  for (const item of flat) {
    if (!bucket.has(item.group)) {
      bucket.set(item.group, [])
      order.push(item.group)
    }
    bucket.get(item.group)?.push(item)
  }
  return order.map((group) => ({ group, items: bucket.get(group) ?? [] }))
})

const activeMenu = computed(() => {
  const name = typeof route.name === 'string' ? route.name : ''
  return DETAIL_PARENT[name] ?? route.path
})

/** 当前页所属分组（用于面包屑第一段）。 */
const currentGroup = computed(() => {
  const target = activeMenu.value
  for (const g of menuGroups.value) {
    if (g.items.some((i) => i.path === target)) {
      return g.group
    }
  }
  return ''
})

const collapsed = ref(false)
const isNarrow = ref(false)

function applyNarrow(): void {
  isNarrow.value = window.innerWidth < 1100
  if (isNarrow.value) {
    collapsed.value = true
  }
}

function toggleCollapse(): void {
  collapsed.value = !collapsed.value
  localStorage.setItem('diewei_admin_collapsed', collapsed.value ? '1' : '0')
}

onMounted(() => {
  const saved = localStorage.getItem('diewei_admin_collapsed')
  if (saved === '1' || saved === '0') {
    collapsed.value = saved === '1'
  }
  applyNarrow()
  window.addEventListener('resize', applyNarrow)
})

onBeforeUnmount(() => window.removeEventListener('resize', applyNarrow))

const initials = computed(() => {
  const name = auth.me?.displayName ?? auth.me?.username ?? 'A'
  return name.slice(0, 1).toUpperCase()
})

async function handleLogout(): Promise<void> {
  try {
    await ElMessageBox.confirm('退出后需要重新登录，确认退出？', '确认退出', {
      type: 'warning',
      confirmButtonText: '退出',
      cancelButtonText: '取消'
    })
  } catch {
    // 用户点了取消：ElMessageBox 以 reject 表达取消，不是错误
    return
  }
  await auth.logout()
  await router.replace({ name: 'login' })
}

function onCommand(cmd: string): void {
  if (cmd === 'me') {
    void router.push({ name: 'me' })
    return
  }
  if (cmd === 'logout') {
    void handleLogout()
  }
}
</script>

<template>
  <el-container class="admin-layout">
    <el-aside :width="collapsed ? 'var(--diewei-aside-collapsed)' : 'var(--diewei-aside-width)'" class="admin-aside">
      <div class="brand" :class="{ 'brand--collapsed': collapsed }">
        <span class="brand-mark">迭</span>
        <div v-if="!collapsed" class="brand-text">
          <span class="brand-name">迭未</span>
          <span class="brand-sub">管理后台</span>
        </div>
      </div>
      <el-menu :default-active="activeMenu" :collapse="collapsed" :collapse-transition="false" router class="admin-menu">
        <el-menu-item-group v-for="g in menuGroups" :key="g.group" :title="collapsed ? '' : g.group">
          <el-menu-item v-for="m in g.items" :key="m.path" :index="m.path">
            <span class="menu-dot" aria-hidden="true" />
            <template #title>
              <span>{{ m.title }}</span>
            </template>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
      <div v-if="!collapsed" class="aside-foot">迭未 · 管理后台 v1.0</div>
    </el-aside>

    <el-container class="admin-body">
      <el-header class="admin-header">
        <div class="header-left">
          <el-button
            class="collapse-btn"
            text
            :aria-label="collapsed ? '展开侧边栏' : '收起侧边栏'"
            @click="toggleCollapse"
          >
            <span class="collapse-icon" :class="{ 'collapse-icon--flip': collapsed }">☰</span>
          </el-button>
          <el-breadcrumb separator="/" class="breadcrumb">
            <el-breadcrumb-item v-if="currentGroup">{{ currentGroup }}</el-breadcrumb-item>
            <el-breadcrumb-item>
              <span class="crumb-current">{{ route.meta.title }}</span>
            </el-breadcrumb-item>
          </el-breadcrumb>
        </div>

        <el-dropdown trigger="click" @command="onCommand">
          <button class="user-chip" type="button">
            <span class="avatar">{{ initials }}</span>
            <span class="user-meta">
              <span class="user-name">{{ auth.me?.displayName ?? auth.me?.username }}</span>
              <span class="user-role">{{ auth.roles.join(' · ') || '—' }}</span>
            </span>
            <span class="chev" aria-hidden="true">▾</span>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="me">我的账号</el-dropdown-item>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-header>

      <el-main class="admin-main">
        <div class="admin-content">
          <router-view v-slot="{ Component }">
            <transition name="page-fade" mode="out-in">
              <component :is="Component" />
            </transition>
          </router-view>
        </div>
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-layout {
  height: 100vh;
}

.admin-aside {
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--el-border-color-lighter);
  background: var(--el-bg-color);
  transition: width 0.2s ease;
  overflow: hidden;
}

.brand {
  height: var(--diewei-header-height);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.brand--collapsed {
  justify-content: center;
  padding: 0;
}

.brand-mark {
  width: 30px;
  height: 30px;
  flex: 0 0 30px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  color: #fff;
  font-weight: 700;
  font-size: 16px;
  background: var(--diewei-brand-gradient);
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.2;
}

.brand-name {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 2px;
}

.brand-sub {
  font-size: 11px;
  color: var(--el-text-color-secondary);
}

.admin-menu {
  border-right: none;
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 6px 0;
}

/* 分组标题：小号、字距放开，作为分隔而不是标题 */
.admin-menu :deep(.el-menu-item-group__title) {
  padding: 14px 20px 6px;
  font-size: 11px;
  letter-spacing: 1px;
  color: var(--el-text-color-placeholder);
}

.admin-menu :deep(.el-menu-item) {
  height: 40px;
  line-height: 40px;
  margin: 2px 8px;
  border-radius: 8px;
}

.menu-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--el-border-color-darker);
  margin-right: 10px;
  flex: 0 0 5px;
  transition: background 0.15s ease;
}

.admin-menu :deep(.el-menu-item.is-active) {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-weight: 600;
}

.admin-menu :deep(.el-menu-item.is-active) .menu-dot {
  background: var(--el-color-primary);
}

.aside-foot {
  padding: 10px 20px 14px;
  font-size: 11px;
  color: var(--el-text-color-placeholder);
  border-top: 1px solid var(--el-border-color-lighter);
}

.admin-body {
  min-width: 0;
}

.admin-header {
  height: var(--diewei-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 20px;
  background: var(--el-bg-color);
  border-bottom: 1px solid var(--el-border-color-lighter);
  position: sticky;
  top: 0;
  z-index: 10;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.collapse-btn {
  padding: 6px;
  font-size: 16px;
  color: var(--el-text-color-regular);
}

.collapse-icon {
  display: inline-block;
  transition: transform 0.2s ease;
}

.collapse-icon--flip {
  transform: rotate(90deg);
}

.breadcrumb {
  min-width: 0;
}

.crumb-current {
  color: var(--el-text-color-primary);
  font-weight: 600;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 10px;
  border: none;
  background: transparent;
  padding: 4px 8px;
  border-radius: 999px;
  cursor: pointer;
  transition: background 0.15s ease;
}

.user-chip:hover {
  background: var(--el-fill-color-light);
}

.avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  background: var(--diewei-brand-gradient);
}

.user-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  line-height: 1.25;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
}

.user-role {
  font-size: 11px;
  color: var(--el-text-color-secondary);
}

.chev {
  font-size: 10px;
  color: var(--el-text-color-secondary);
}

.admin-main {
  background: var(--el-fill-color-lighter);
  padding: 20px;
  overflow-y: auto;
}

.admin-content {
  max-width: var(--diewei-content-max);
  margin: 0 auto;
}
</style>
