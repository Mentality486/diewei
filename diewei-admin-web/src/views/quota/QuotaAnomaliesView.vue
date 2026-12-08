<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listQuotaAnomalies } from '@/api/quota'
import type { QuotaAnomaly } from '@/api/quota'
import { formatDateTime, formatNumber } from '@/utils/format'

/** A-53 额度异常。供财务核查：负余额 / 超发 / 结算差异。只读。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<QuotaAnomaly[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listQuotaAnomalies({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function anomalyTag(t: QuotaAnomaly['anomalyType']): 'danger' | 'warning' | 'info' {
  if (t === 'NEGATIVE_BALANCE') return 'danger'
  if (t === 'OVER_GRANT') return 'warning'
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
          <el-empty description="没有发现额度异常" />
        </template>
        <el-table-column prop="accountId" label="账户 ID" width="110" />
        <el-table-column prop="userId" label="用户 ID" width="110" />
        <el-table-column prop="quotaType" label="类型" width="100" />
        <el-table-column label="异常类型" width="160">
          <template #default="{ row }">
            <el-tag :type="anomalyTag(row.anomalyType)">{{ row.anomalyType }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="当前余额" min-width="130">
          <template #default="{ row }">{{ formatNumber(row.balance) }}</template>
        </el-table-column>
        <el-table-column label="应有值" min-width="130">
          <template #default="{ row }">{{ formatNumber(row.expected) }}</template>
        </el-table-column>
        <el-table-column label="差异" min-width="130">
          <template #default="{ row }">
            <span class="danger">{{ formatNumber(row.diff) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发现时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.detectedAt) }}</template>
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
.danger {
  color: var(--el-color-danger);
}
</style>
