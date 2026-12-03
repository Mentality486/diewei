<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

/**
 * 后台布局：左侧菜单 + 顶部条 + 内容区。
 *
 * 菜单项直接从路由表推导，不另维护一份菜单配置——
 * 两处维护必然漂移，而漂移的表现是「菜单能点开但页面 403」，很难查。
 */
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

interface MenuItem {
  path: string
  title: string
  icon: string
}

/** 从路由表里筛出「有标题、未标 hidden、有权限」的子路由。 */
const menus = computed<MenuItem[]>(() => {
  const parent = router.getRoutes().find((r) => r.path === '/' && r.children)
  const children = parent?.children ?? []
  return children
    .filter((r) => {
      const meta = r.meta as { title?: string; hidden?: boolean; permission?: string }
      if (!meta.title || meta.hidden === true) {
        return false
      }
      // 菜单只显示有权限的项：显示但点进去 403 是坏体验
      return meta.permission === undefined || auth.has(meta.permission)
    })
    .map((r) => {
      const meta = r.meta as { title: string; icon?: string }
      return { path: `/${r.path}`, title: meta.title, icon: meta.icon ?? 'Menu' }
    })
})

const activeMenu = computed(() => {
  // 用户详情页要高亮「用户管理」，否则侧边栏没有任何一项是亮的
  if (route.name === 'user-detail') {
    return '/users'
  }
  return route.path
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
        <el-menu-item v-for="m in menus" :key="m.path" :index="m.path">
          <span>{{ m.title }}</span>
        </el-menu-item>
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
