<script setup lang="ts">
import { onMounted, ref } from 'vue'
import * as adminApi from '@/api/admin'
import type { DashboardOverview } from '@/api/admin'

/**
 * 数据总览（A-10）。
 *
 * 只读一屏指标卡。刻意不做图表——阶段 1 的 ADMIN_PAGE_LIST 里 A-10 描述的是
 * 「指标卡」，趋势图属于 P2；先保证数字真实，再谈可视化。
 */
const data = ref<DashboardOverview | null>(null)
const loading = ref(true)
const error = ref<string | null>(null)

async function load(): Promise<void> {
  loading.value = true
  error.value = null
  try {
    data.value = await adminApi.dashboardOverview()
  } catch (err) {
    error.value = err instanceof Error ? err.message : '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)

/** 错误率是 0~1 的小数，展示成百分数并保留两位。 */
function percent(v: number | undefined): string {
  if (v === undefined || v === null) {
    return '—'
  }
  return `${(v * 100).toFixed(2)}%`
}

function num(v: number | undefined): string {
  if (v === undefined || v === null) {
    return '—'
  }
  return v.toLocaleString('zh-CN')
}
</script>

<template>
  <div v-loading="loading">
    <el-alert
      v-if="error"
      type="error"
      :title="error"
      show-icon
      :closable="false"
      class="mb"
    />

    <el-row v-if="data" :gutter="16">
      <el-col :span="6">
        <el-card shadow="never" class="metric">
          <div class="metric-label">用户总数</div>
          <div class="metric-value">{{ num(data.userTotal) }}</div>
          <div class="metric-sub">今日活跃 {{ num(data.userActiveToday) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never" class="metric">
          <div class="metric-label">Agent 总数</div>
          <div class="metric-value">{{ num(data.agentTotal) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never" class="metric">
          <div class="metric-label">今日消息数</div>
          <div class="metric-value">{{ num(data.messageTotalToday) }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never" class="metric">
          <div class="metric-label">今日 Token 消耗</div>
          <div class="metric-value">{{ num(data.tokenUsedToday) }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-row v-if="data" :gutter="16" class="mt">
      <el-col :span="8">
        <el-card shadow="never" class="metric">
          <div class="metric-label">今日错误率</div>
          <div class="metric-value" :class="{ warn: data.errorRateToday > 0.05 }">
            {{ percent(data.errorRateToday) }}
          </div>
          <div class="metric-sub">阈值 5%，超过标红</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never" class="metric">
          <div class="metric-label">失败任务数</div>
          <div class="metric-value" :class="{ warn: data.jobFailedCount > 0 }">
            {{ num(data.jobFailedCount) }}
          </div>
          <div class="metric-sub">需人工重试</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never" class="metric">
          <div class="metric-label">待执行注销</div>
          <div class="metric-value">{{ num(data.pendingDeletionCount) }}</div>
          <div class="metric-sub">冻结期满后执行</div>
        </el-card>
      </el-col>
    </el-row>

    <el-empty v-if="!loading && !error && !data" description="暂无数据" />
  </div>
</template>

<style scoped>
.mb {
  margin-bottom: 16px;
}

.mt {
  margin-top: 16px;
}

.metric-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.metric-value {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.metric-value.warn {
  color: var(--el-color-danger);
}

.metric-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
</style>
