<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listKnowledgeStorage } from '@/api/jobs'
import type { KnowledgeStorage } from '@/api/jobs'
import { formatBytes, formatDateTime, formatNumber } from '@/utils/format'

/**
 * A-71 知识库存储统计。按空间聚合，**不含任何正文**。
 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<KnowledgeStorage[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listKnowledgeStorage({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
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
          <el-empty description="暂无知识库空间" />
        </template>
        <el-table-column prop="spaceId" label="空间 ID" width="110" />
        <el-table-column prop="spaceName" label="空间名" min-width="180" />
        <el-table-column prop="agentId" label="Agent" width="110" />
        <el-table-column label="文档数" width="110">
          <template #default="{ row }">{{ formatNumber(row.docCount) }}</template>
        </el-table-column>
        <el-table-column label="切片数" width="110">
          <template #default="{ row }">{{ formatNumber(row.chunkCount) }}</template>
        </el-table-column>
        <el-table-column label="占用" min-width="130">
          <template #default="{ row }">{{ formatBytes(row.totalBytes) }}</template>
        </el-table-column>
        <el-table-column label="最后更新" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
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
