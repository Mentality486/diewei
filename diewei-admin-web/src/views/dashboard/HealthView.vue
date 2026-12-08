<script setup lang="ts">
import { onMounted, ref } from 'vue'
import * as adminApi from '@/api/admin'
import type { DashboardHealth } from '@/api/admin'
import { formatDateTime } from '@/utils/format'

/**
 * 系统运行状态（A-11）。
 *
 * 依赖探测由后端做（postgres / redis / object-storage / model-gateway 四类），
 * 前端只负责展示。不在这里做前端直连探测——那会绕过后端把内网地址暴露给浏览器。
 */
const data = ref<DashboardHealth | null>(null)
const loading = ref(true)
const error = ref<string | null>(null)
const checkedAt = ref<string>('')

async function load(): Promise<void> {
  loading.value = true
  error.value = null
  try {
    data.value = await adminApi.dashboardHealth()
    checkedAt.value = new Date().toLocaleTimeString('zh-CN')
  } catch (err) {
    error.value = err instanceof Error ? err.message : '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)

const statusType = {
  UP: 'success',
  DEGRADED: 'warning',
  DOWN: 'danger'
} as const

function tagType(s: 'UP' | 'DEGRADED' | 'DOWN'): 'success' | 'warning' | 'danger' {
  return statusType[s]
}
</script>

<template>
  <div v-loading="loading">
    <div class="toolbar">
      <el-button size="small" @click="load">重新探测</el-button>
      <span v-if="checkedAt" class="checked-at">最近一次：{{ checkedAt }}</span>
    </div>

    <el-alert v-if="error" type="error" :title="error" show-icon :closable="false" class="mb" />

    <el-card v-if="data" shadow="never" class="mb">
      <div class="overall">
        <span class="overall-label">总体状态</span>
        <el-tag :type="tagType(data.status)" size="large">{{ data.status }}</el-tag>
        <span class="overall-time">后端探测于 {{ formatDateTime(data.checkedAt) }}</span>
      </div>
    </el-card>

    <el-card v-if="data" shadow="never">
      <el-table :data="data.components" stripe>
        <el-table-column prop="name" label="组件" min-width="160" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="tagType(row.status)" size="small">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="120">
          <template #default="{ row }">
            <span v-if="row.latencyMs !== undefined && row.latencyMs !== null">
              {{ row.latencyMs }} ms
            </span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="240">
          <template #default="{ row }">
            <span v-if="row.message">{{ row.message }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-empty v-if="!loading && !error && !data" description="暂无数据" />
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.checked-at {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.mb {
  margin-bottom: 16px;
}

.overall {
  display: flex;
  align-items: center;
  gap: 12px;
}

.overall-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.overall-time {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.muted {
  color: var(--el-text-color-placeholder);
}
</style>
