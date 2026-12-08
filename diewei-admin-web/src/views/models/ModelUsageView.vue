<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listModelUsage } from '@/api/models'
import type { UsageAggregate } from '@/api/models'
import { formatNumber, formatRate } from '@/utils/format'

/** A-45 用量统计。按 日 / 模型 / 用户 聚合；只有计量与成本，无任何内容。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<UsageAggregate[]>([])
const total = ref(0)
const query = reactive<{
  from?: string
  to?: string
  modelCode?: string
  groupBy: 'DAY' | 'MODEL' | 'USER'
  page: number
  size: number
}>({ from: undefined, to: undefined, modelCode: undefined, groupBy: 'DAY', page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listModelUsage({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.from = undefined
  query.to = undefined
  query.modelCode = undefined
  query.groupBy = 'DAY'
  query.page = 1
  load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="聚合维度">
          <el-select v-model="query.groupBy" style="width: 140px">
            <el-option label="按日" value="DAY" />
            <el-option label="按模型" value="MODEL" />
            <el-option label="按用户" value="USER" />
          </el-select>
        </el-form-item>
        <el-form-item label="模型">
          <el-input v-model="query.modelCode" placeholder="模型 code" clearable style="width: 160px" />
        </el-form-item>
        <el-form-item label="开始">
          <el-date-picker v-model="query.from" type="date" value-format="YYYY-MM-DD" placeholder="起始" style="width: 150px" />
        </el-form-item>
        <el-form-item label="结束">
          <el-date-picker v-model="query.to" type="date" value-format="YYYY-MM-DD" placeholder="结束" style="width: 150px" />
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
          <el-empty description="暂无用量数据" />
        </template>
        <el-table-column prop="key" label="分组" min-width="160" />
        <el-table-column prop="requestCount" label="调用次数" width="120" />
        <el-table-column label="输入 token" min-width="130">
          <template #default="{ row }">{{ formatNumber(row.promptTokens) }}</template>
        </el-table-column>
        <el-table-column label="输出 token" min-width="130">
          <template #default="{ row }">{{ formatNumber(row.completionTokens) }}</template>
        </el-table-column>
        <el-table-column label="总 token" min-width="130">
          <template #default="{ row }">{{ formatNumber(row.totalTokens) }}</template>
        </el-table-column>
        <el-table-column label="失败率" width="110">
          <template #default="{ row }">
            {{ row.requestCount > 0 ? formatRate((row.failureCount ?? 0) / row.requestCount) : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="估算成本" min-width="130">
          <template #default="{ row }">
            {{ row.estimatedCost }} {{ row.currency ?? '' }}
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
