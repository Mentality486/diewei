<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

/**
 * 后台布局：左侧分组菜单 + 顶部条 + 内容区。
 *
 * 菜单项直接从路由表推导（`meta.title` + `meta.permission` + `meta.group`），
 * 不另维护一份菜单配置——两处维护必然漂移，漂移的表现是「菜单能点开但页面 403」。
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
</script>

<template>
  <el-container class="admin-layout">
    <el-aside width="216px" class="admin-aside">
      <div class="brand">
        <span class="brand-name">迭未</span>
        <span class="brand-sub">管理后台</span>
      </div>
      <el-menu :default-active="activeMenu" router class="admin-menu">
        <el-menu-item-group v-for="g in menuGroups" :key="g.group" :title="g.group">
          <el-menu-item v-for="m in g.items" :key="m.path" :index="m.path">
            <span>{{ m.title }}</span>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="admin-header">
        <div class="header-title">{{ route.meta.title }}</div>
        <div class="header-right">
          <span class="who">{{ auth.me?.displayName ?? auth.me?.username }}</span>
          <el-tag v-for="r in auth.roles" :key="r" size="small" class="role-tag">{{ r }}</el-tag>
          <el-button link type="primary" @click="router.push({ name: 'me' })">我的账号</el-button>
          <el-button link type="danger" @click="handleLogout">退出</el-button>
        </div>
      </el-header>

      <el-main class="admin-main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.admin-layout {
  height: 100vh;
}

.admin-aside {
  border-right: 1px solid var(--el-border-color-light);
  display: flex;
  flex-direction: column;
}

.brand {
  height: 56px;
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 0 20px;
  border-bottom: 1px solid var(--el-border-color-light);
}

.brand-name {
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 2px;
}

.brand-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.admin-menu {
  border-right: none;
  flex: 1;
  overflow-y: auto;
}

.admin-header {
  height: 56px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid var(--el-border-color-light);
}

.header-title {
  font-size: 15px;
  font-weight: 500;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.who {
  font-size: 13px;
  color: var(--el-text-color-regular);
}

.role-tag {
  margin-right: 2px;
}

.admin-main {
  background: var(--el-fill-color-lighter);
}
</style>
