<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listKnowledgeJobs } from '@/api/jobs'
import type { Job, JobStatus } from '@/api/jobs'
import { formatDateTime, stripException } from '@/utils/format'

/**
 * A-70 文档处理任务（知识库解析/向量化子集）。
 *
 * 数据红线：**不展示任何文档正文，连文件名都不显示**——这里只有任务元数据。
 */
const router = useRouter()
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Job[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listKnowledgeJobs({ ...query })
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
          <el-empty description="暂无文档处理任务" />
        </template>
        <el-table-column prop="id" label="任务 ID" width="100" />
        <el-table-column prop="jobType" label="类型" width="150" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="尝试" width="100">
          <template #default="{ row }">{{ row.attempts }}/{{ row.maxAttempts }}</template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="结束时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template>
        </el-table-column>
        <el-table-column prop="errorMessage" label="错误摘要" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ stripException(row.errorMessage) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name: 'job-detail', params: { id: row.id } })">详情</el-button>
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
