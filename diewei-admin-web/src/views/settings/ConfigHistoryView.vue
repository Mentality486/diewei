<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listConfigHistory } from '@/api/system'
import type { ConfigHistory } from '@/api/system'
import { formatDateTime } from '@/utils/format'

/** A-81 配置变更历史（只读）。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<ConfigHistory[]>([])
const total = ref(0)
const query = reactive<{ configKey?: string; page: number; size: number }>({
  configKey: undefined,
  page: 1,
  size: 20
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listConfigHistory({ ...query })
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
        <el-form-item label="配置键">
          <el-input v-model="query.configKey" placeholder="如 quota.daily_limit" clearable style="width: 220px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="query.page = 1; load()">查询</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无变更历史" />
        </template>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="configKey" label="配置键" min-width="200" />
        <el-table-column prop="oldValue" label="原值" min-width="160">
          <template #default="{ row }">{{ row.oldValue ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="newValue" label="新值" min-width="160" />
        <el-table-column label="操作人" width="120">
          <template #default="{ row }">{{ row.changedBy ? `管理员 #${row.changedBy}` : '—' }}</template>
        </el-table-column>
        <el-table-column prop="changeReason" label="原因" min-width="180">
          <template #default="{ row }">{{ row.changeReason ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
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
