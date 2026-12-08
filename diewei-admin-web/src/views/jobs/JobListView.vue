<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listJobs, retryJob } from '@/api/jobs'
import type { Job, JobStatus } from '@/api/jobs'
import { useAuthStore } from '@/stores/auth'
import { formatDateTime } from '@/utils/format'

/** A-90 异步任务列表。重试属写操作（job:write），需二次确认 + 原因。 */
const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Job[]>([])
const total = ref(0)
const query = reactive<{
  jobType?: string
  status?: JobStatus
  userId?: number | undefined
  from?: string
  to?: string
  page: number
  size: number
}>({ jobType: undefined, status: undefined, userId: undefined, from: undefined, to: undefined, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listJobs({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.jobType = undefined
  query.status = undefined
  query.userId = undefined
  query.from = undefined
  query.to = undefined
  query.page = 1
  load()
}

function statusTag(s: JobStatus): 'success' | 'info' | 'warning' | 'danger' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED' || s === 'DEAD') return 'danger'
  if (s === 'RUNNING') return 'warning'
  return 'info'
}

async function onRetry(row: Job): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt(
      `将重试任务 #${row.id}（${row.jobType}）。请填写原因（至少 5 字，计入审计）：`,
      '确认重试',
      {
        confirmButtonText: '确认重试',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    await retryJob(row.id, { reason: value.trim() })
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
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="任务类型">
          <el-input v-model="query.jobType" placeholder="如 EMBEDDING" clearable style="width: 160px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 150px">
            <el-option label="PENDING" value="PENDING" />
            <el-option label="RUNNING" value="RUNNING" />
            <el-option label="SUCCESS" value="SUCCESS" />
            <el-option label="FAILED" value="FAILED" />
            <el-option label="DEAD" value="DEAD" />
            <el-option label="CANCELLED" value="CANCELLED" />
          </el-select>
        </el-form-item>
        <el-form-item label="用户 ID">
          <el-input-number v-model="query.userId" :min="1" :controls="false" placeholder="可选" style="width: 130px" />
        </el-form-item>
        <el-form-item label="开始日期">
          <el-date-picker v-model="query.from" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" style="width: 150px" />
        </el-form-item>
        <el-form-item label="结束日期">
          <el-date-picker v-model="query.to" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" style="width: 150px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="query.page = 1; load()">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无任务" />
        </template>
        <el-table-column prop="id" label="任务 ID" width="100" />
        <el-table-column prop="jobType" label="类型" width="175" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="尝试" width="95">
          <template #default="{ row }">{{ row.attempts }}/{{ row.maxAttempts }}</template>
        </el-table-column>
        <el-table-column prop="userId" label="用户" width="90">
          <template #default="{ row }">{{ row.userId ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="结束时间" min-width="160">
          <template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name: 'job-detail', params: { id: row.id } })">详情</el-button>
            <el-button
              v-if="auth.has('job:write') && ['FAILED', 'DEAD'].includes(row.status)"
              link
              type="warning"
              @click="onRetry(row)"
            >重试</el-button>
          </template>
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
