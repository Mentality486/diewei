<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listPermissions, listRoles } from '@/api/rbac'
import type { Permission, Role } from '@/api/rbac'

/** A-101 角色与权限目录（只读）。角色为内置，权限码到按钮级。 */
const loading = ref(false)
const errorMessage = ref('')
const roles = ref<Role[]>([])
const roleTotal = ref(0)
const permissions = ref<Permission[]>([])
const permTotal = ref(0)
const roleQuery = reactive({ page: 1, size: 20 })
const permQuery = reactive({ page: 1, size: 100 })

async function loadRoles(): Promise<void> {
  try {
    const res = await listRoles({ ...roleQuery })
    roles.value = res.items
    roleTotal.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  }
}

async function loadPermissions(): Promise<void> {
  try {
    const res = await listPermissions({ ...permQuery })
    permissions.value = res.items
    permTotal.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  }
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  await Promise.all([loadRoles(), loadPermissions()])
  loading.value = false
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never" class="block">
      <template #header>
        <span>内置角色（{{ roleTotal }}）</span>
      </template>
      <el-table :data="roles" stripe>
        <template #empty>
          <el-empty description="暂无角色" />
        </template>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="code" label="角色码" width="200" />
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column prop="description" label="说明" min-width="220">
          <template #default="{ row }">{{ row.description ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="内置" width="90">
          <template #default="{ row }">
            <el-tag :type="row.builtin ? 'info' : 'success'">{{ row.builtin ? '是' : '否' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="权限数" width="110">
          <template #default="{ row }">{{ row.permissions?.length ?? 0 }}</template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" class="block">
      <template #header>
        <span>权限码目录（{{ permTotal }}）</span>
      </template>
      <el-table :data="permissions" stripe>
        <template #empty>
          <el-empty description="暂无权限码" />
        </template>
        <el-table-column prop="code" label="权限码" width="240" />
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column prop="module" label="模块" width="140" />
        <el-table-column prop="action" label="动作" width="110" />
        <el-table-column prop="description" label="说明" min-width="220">
          <template #default="{ row }">{{ row.description ?? '—' }}</template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.err {
  margin-bottom: 12px;
}
.block {
  margin-bottom: 16px;
}
</style>
