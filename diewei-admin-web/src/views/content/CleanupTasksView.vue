<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listCleanupTasks } from '@/api/jobs'
import type { CleanupTask, JobStatus } from '@/api/jobs'
import { formatDateTime, formatNumber } from '@/utils/format'

/**
 * A-72 / A-92 媒体清理任务。只读——清理由系统定时触发，后台不提供手工删除媒体的入口。
 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<CleanupTask[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listCleanupTasks({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function statusTag(s: JobStatus): 'success' | 'info' | 'warning' | 'danger' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED' || s === 'DEAD') return 'danger'
  if (s === 'RUNNING') return 'warning'
  return 'info'
}

function reasonText(r: CleanupTask['reason']): string {
  const map: Record<CleanupTask['reason'], string> = {
    EXPIRED: '已过期',
    ORPHAN: '孤儿引用',
    USER_DELETED: '用户删除',
    ACCOUNT_DELETED: '账号注销',
    FAILED_UPLOAD: '上传失败'
  }
  return map[r]
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-button type="primary" @click="load">刷新</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无清理任务" />
        </template>
        <el-table-column prop="id" label="任务 ID" width="100" />
        <el-table-column prop="mediaId" label="媒体 ID" width="110" />
        <el-table-column label="清理原因" min-width="130">
          <template #default="{ row }">{{ reasonText(row.reason) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="引用数" width="120">
          <template #default="{ row }">{{ formatNumber(row.beforeCount) }} → {{ formatNumber(row.afterCount) }}</template>
        </el-table-column>
        <el-table-column label="执行时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.executeAt) }}</template>
        </el-table-column>
        <el-table-column label="完成时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template>
        </el-table-column>
        <el-table-column prop="errorMessage" label="错误摘要" min-width="180">
          <template #default="{ row }">{{ row.errorMessage ?? '—' }}</template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="query.page"
        :page-size="query.size"
        :page-sizes="[20, 50, 100]"
        @current-change="(p: number) => { query.page = p; load() }"
        @size-change="(s: number) => { query.size = s; query.page = 1; load() }"
      />
    </el-card>
  </div>
</template>

<style scoped>
.filter-card {
  margin-bottom: 12px;
}
.err {
  margin-bottom: 12px;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>
