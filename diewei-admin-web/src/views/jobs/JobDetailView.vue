<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getJob, retryJob } from '@/api/jobs'
import type { JobDetail } from '@/api/jobs'
import { useAuthStore } from '@/stores/auth'
import { formatDateTime, stripException } from '@/utils/format'

/** A-91 任务详情。payload 只给键名（后端脱敏约定），执行日志只给 stackDigest。 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const loading = ref(false)
const errorMessage = ref('')
const detail = ref<JobDetail | null>(null)

async function load(): Promise<void> {
  const id = Number(route.params.id)
  if (!Number.isInteger(id) || id <= 0) {
    errorMessage.value = '无效的任务 ID'
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    detail.value = await getJob(id)
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function onRetry(): Promise<void> {
  if (!detail.value) return
  try {
    const { value } = await ElMessageBox.prompt(
      `将重试任务 #${detail.value.job.id}。请填写原因（至少 5 字，计入审计）：`,
      '确认重试',
      {
        confirmButtonText: '确认重试',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    await retryJob(detail.value.job.id, { reason: value.trim() })
    ElMessage.success('已提交重试')
    load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e instanceof Error ? e.message : '重试失败')
    }
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-page-header content="任务详情" @back="router.push({ name: 'jobs' })" class="back" />

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card v-loading="loading" shadow="never">
      <template v-if="detail">
        <div class="head">
          <el-tag>{{ detail.job.jobType }}</el-tag>
          <el-tag :type="detail.job.status === 'SUCCESS' ? 'success' : ['FAILED', 'DEAD'].includes(detail.job.status) ? 'danger' : 'info'" class="ml">
            {{ detail.job.status }}
          </el-tag>
          <el-button
            v-if="auth.has('job:write') && ['FAILED', 'DEAD'].includes(detail.job.status)"
            type="warning"
            class="ml-auto"
            @click="onRetry"
          >重试任务</el-button>
        </div>

        <el-descriptions :column="2" border class="desc">
          <el-descriptions-item label="任务 ID">{{ detail.job.id }}</el-descriptions-item>
          <el-descriptions-item label="租户">{{ detail.job.tenantId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="用户">{{ detail.job.userId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="尝试次数">{{ detail.job.attempts }} / {{ detail.job.maxAttempts }}</el-descriptions-item>
          <el-descriptions-item label="计划执行">{{ formatDateTime(detail.job.scheduledAt) }}</el-descriptions-item>
          <el-descriptions-item label="开始">{{ formatDateTime(detail.job.startedAt) }}</el-descriptions-item>
          <el-descriptions-item label="结束">{{ formatDateTime(detail.job.finishedAt) }}</el-descriptions-item>
          <el-descriptions-item label="创建">{{ formatDateTime(detail.job.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="错误摘要" :span="2">{{ stripException(detail.job.errorMessage) }}</el-descriptions-item>
        </el-descriptions>

        <h4>载荷键名</h4>
        <el-space v-if="detail.payloadKeys && detail.payloadKeys.length" wrap>
          <el-tag v-for="k in detail.payloadKeys" :key="k" type="info">{{ k }}</el-tag>
        </el-space>
        <el-empty v-else description="无载荷键名" :image-size="60" />

        <h4>执行记录</h4>
        <el-table :data="detail.executions ?? []" stripe>
          <template #empty>
            <el-empty description="暂无执行记录" :image-size="60" />
          </template>
          <el-table-column prop="attemptNo" label="#" width="70" />
          <el-table-column prop="workerId" label="Worker" min-width="150" />
          <el-table-column prop="status" label="状态" width="110" />
          <el-table-column label="耗时" width="110">
            <template #default="{ row }">{{ row.durationMs != null ? `${row.durationMs} ms` : '—' }}</template>
          </el-table-column>
          <el-table-column label="开始" min-width="160">
            <template #default="{ row }">{{ formatDateTime(row.startedAt) }}</template>
          </el-table-column>
          <el-table-column prop="errorMessage" label="错误" min-width="180">
            <template #default="{ row }">{{ row.errorMessage ?? '—' }}</template>
          </el-table-column>
          <el-table-column prop="stackDigest" label="堆栈摘要" min-width="160">
            <template #default="{ row }">{{ row.stackDigest ?? '—' }}</template>
          </el-table-column>
        </el-table>
      </template>
      <el-empty v-else description="暂无数据" />
    </el-card>
  </div>
</template>

<style scoped>
.back {
  margin-bottom: 12px;
}
.err {
  margin-bottom: 12px;
}
.head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}
.ml {
  margin-left: 8px;
}
.ml-auto {
  margin-left: auto;
}
.desc {
  margin-bottom: 16px;
}
h4 {
  margin: 16px 0 8px;
}
</style>
