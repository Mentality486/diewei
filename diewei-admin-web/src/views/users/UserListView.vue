<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessageBox, ElMessage } from 'element-plus'
import * as adminApi from '@/api/admin'
import type { AdminUser } from '@/api/admin'

/**
 * 用户列表（A-20）。
 *
 * 红线：本页只展示元数据，**没有**任何聊天/记忆/文档正文字段（C7/D-011）。
 * 后端 `AdminUserDto` 本身就不含正文字段，前端也不许自己拼一个「查看对话」的入口。
 */
const router = useRouter()

const rows = ref<AdminUser[]>([])
const total = ref(0)
const loading = ref(false)

const query = reactive<adminApi.AdminUserQuery>({
  keyword: '',
  status: '',
  planCode: '',
  page: 1,
  size: 20
})

async function load(): Promise<void> {
  loading.value = true
  try {
    const res = await adminApi.listUsers({
      keyword: query.keyword || undefined,
      status: query.status || undefined,
      planCode: query.planCode || undefined,
      page: query.page,
      size: query.size
    })
    rows.value = res.items
    total.value = res.total
  } catch {
    // http 层已提示，这里保持旧数据不闪空表
  } finally {
    loading.value = false
  }
}

function search(): void {
  query.page = 1
  void load()
}

function reset(): void {
  query.keyword = ''
  query.status = ''
  query.planCode = ''
  query.page = 1
  void load()
}

onMounted(load)

const statusTag = {
  ACTIVE: 'success',
  LOCKED: 'warning',
  DISABLED: 'danger',
  PENDING_DELETION: 'info'
} as const

function tagType(s: AdminUser['status']): 'success' | 'warning' | 'danger' | 'info' {
  return statusTag[s]
}

const statusText: Record<AdminUser['status'], string> = {
  ACTIVE: '正常',
  LOCKED: '已锁定',
  DISABLED: '已封禁',
  PENDING_DELETION: '待注销'
}

/**
 * 封禁/解封。
 *
 * 原因必填且 ≥5 字符（后端 2012）；默认同时吊销会话——
 * access token 无法即时作废，不吊销的话被封用户在 15 分钟内还能继续用。
 */
async function toggleStatus(row: AdminUser): Promise<void> {
  const target: 'ACTIVE' | 'DISABLED' = row.status === 'DISABLED' ? 'ACTIVE' : 'DISABLED'
  const action = target === 'DISABLED' ? '封禁' : '解封'
  let reason = ''
  try {
    const result = await ElMessageBox.prompt(
      `确认${action}用户「${row.displayName}」（${row.email}）？该操作会写入审计日志。`,
      `确认${action}`,
      {
        type: 'warning',
        confirmButtonText: action,
        cancelButtonText: '取消',
        inputPlaceholder: '请输入操作原因（至少 5 个字）',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    reason = String(result.value).trim()
  } catch {
    return
  }
  try {
    await adminApi.updateUserStatus(row.id, target, reason, true)
    ElMessage.success(`${action}成功`)
    await load()
  } catch {
    // http 层已提示具体错误码
  }
}
</script>

<template>
  <div>
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="关键词">
          <el-input
            v-model="query.keyword"
            placeholder="邮箱或昵称"
            clearable
            style="width: 220px"
            @keyup.enter="search"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable placeholder="全部" style="width: 140px">
            <el-option label="正常" value="ACTIVE" />
            <el-option label="已锁定" value="LOCKED" />
            <el-option label="已封禁" value="DISABLED" />
            <el-option label="待注销" value="PENDING_DELETION" />
          </el-select>
        </el-form-item>
        <el-form-item label="套餐">
          <el-input v-model="query.planCode" clearable placeholder="如 FREE" style="width: 140px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="search">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never">
      <el-table v-loading="loading" :data="rows" stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="email" label="邮箱" min-width="200" show-overflow-tooltip />
        <el-table-column prop="displayName" label="昵称" min-width="140" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="tagType(row.status)" size="small">
              {{ statusText[row.status as AdminUser['status']] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="planCode" label="套餐" width="110" />
        <el-table-column prop="agentCount" label="Agent" width="90" align="right" />
        <el-table-column prop="deviceCount" label="设备" width="90" align="right" />
        <el-table-column label="本月 Token" width="130" align="right">
          <template #default="{ row }">
            {{ row.tokenUsedThisMonth?.toLocaleString('zh-CN') ?? '—' }}
          </template>
        </el-table-column>
        <el-table-column label="注册时间" width="170">
          <template #default="{ row }">{{ new Date(row.registeredAt).toLocaleString('zh-CN') }}</template>
        </el-table-column>
        <el-table-column label="最后登录" width="170">
          <template #default="{ row }">
            {{ row.lastLoginAt ? new Date(row.lastLoginAt).toLocaleString('zh-CN') : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name: 'user-detail', params: { id: row.id } })">
              详情
            </el-button>
            <el-button
              link
              :type="row.status === 'DISABLED' ? 'success' : 'danger'"
              @click="toggleStatus(row)"
            >
              {{ row.status === 'DISABLED' ? '解封' : '封禁' }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="没有符合条件的用户" />
        </template>
      </el-table>

      <el-pagination
        v-model:current-page="query.page"
        v-model:page-size="query.size"
        class="pager"
        layout="total, sizes, prev, pager, next"
        :total="total"
        :page-sizes="[20, 50, 100]"
        @current-change="load"
        @size-change="search"
      />
    </el-card>
  </div>
</template>

<style scoped>
.filter-card {
  margin-bottom: 16px;
}

.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>
