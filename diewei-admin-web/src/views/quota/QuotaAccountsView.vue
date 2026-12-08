<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listQuotaAccounts } from '@/api/quota'
import type { AdminQuotaAccount, QuotaType } from '@/api/quota'
import { formatDateTime, formatNumber } from '@/utils/format'

/** A-51 额度账户。按用户/类型筛选；额度是钱，页面只读。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<AdminQuotaAccount[]>([])
const total = ref(0)
const query = reactive<{
  userId?: number
  quotaType?: QuotaType
  lowBalance?: boolean
  page: number
  size: number
}>({ userId: undefined, quotaType: undefined, lowBalance: false, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listQuotaAccounts({
      userId: query.userId,
      quotaType: query.quotaType,
      lowBalance: query.lowBalance ? true : undefined,
      page: query.page,
      size: query.size
    })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.userId = undefined
  query.quotaType = undefined
  query.lowBalance = false
  query.page = 1
  load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="用户 ID">
          <el-input-number v-model="query.userId" :min="1" :controls="false" placeholder="按用户筛选" style="width: 160px" />
        </el-form-item>
        <el-form-item label="额度类型">
          <el-select v-model="query.quotaType" placeholder="全部" clearable style="width: 140px">
            <el-option label="Token" value="TOKEN" />
            <el-option label="存储" value="STORAGE" />
            <el-option label="调用次数" value="CALL" />
          </el-select>
        </el-form-item>
        <el-form-item label="仅低余额">
          <el-switch v-model="query.lowBalance" />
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
          <el-empty description="暂无额度账户" />
        </template>
        <el-table-column prop="accountId" label="账户 ID" width="100" />
        <el-table-column prop="userId" label="用户 ID" width="100" />
        <el-table-column prop="quotaType" label="类型" width="120" />
        <el-table-column label="累计发放" min-width="140">
          <template #default="{ row }">{{ formatNumber(row.totalGranted) }}</template>
        </el-table-column>
        <el-table-column label="已使用" min-width="140">
          <template #default="{ row }">{{ formatNumber(row.usedAmount) }}</template>
        </el-table-column>
        <el-table-column label="预扣中" min-width="120">
          <template #default="{ row }">{{ formatNumber(row.reservedAmount) }}</template>
        </el-table-column>
        <el-table-column label="可用" min-width="140">
          <template #default="{ row }">
            <span :class="{ danger: row.availableAmount <= 0 }">{{ formatNumber(row.availableAmount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="周期开始" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.periodStart) }}</template>
        </el-table-column>
        <el-table-column label="周期结束" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.periodEnd) }}</template>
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
  font-weight: 600;
}
</style>
