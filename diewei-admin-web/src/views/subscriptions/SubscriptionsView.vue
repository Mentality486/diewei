<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listSubscriptions } from '@/api/subscriptions'
import type { Subscription } from '@/api/subscriptions'
import { formatDate, formatDateTime } from '@/utils/format'

/** A-61 订阅用户。按套餐/状态筛选；只读（变更由用户端发起）。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Subscription[]>([])
const total = ref(0)
const query = reactive<{
  planCode?: string
  status?: Subscription['status']
  page: number
  size: number
}>({ planCode: undefined, status: undefined, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listSubscriptions({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.planCode = undefined
  query.status = undefined
  query.page = 1
  load()
}

function statusTag(s: Subscription['status']): 'success' | 'warning' | 'info' | 'danger' {
  if (s === 'ACTIVE') return 'success'
  if (s === 'PAST_DUE') return 'warning'
  if (s === 'EXPIRED') return 'danger'
  return 'info'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="套餐 code">
          <el-input v-model="query.planCode" placeholder="如 PRO" clearable style="width: 150px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 150px">
            <el-option label="生效 ACTIVE" value="ACTIVE" />
            <el-option label="逾期 PAST_DUE" value="PAST_DUE" />
            <el-option label="已取消 CANCELLED" value="CANCELLED" />
            <el-option label="已过期 EXPIRED" value="EXPIRED" />
          </el-select>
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
          <el-empty description="暂无订阅" />
        </template>
        <el-table-column prop="id" label="订阅 ID" width="100" />
        <el-table-column label="用户 ID" width="100">
          <template #default="{ row }">{{ row.userId ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="planName" label="套餐" min-width="140" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="billingCycle" label="周期" width="110" />
        <el-table-column label="当前周期" min-width="230">
          <template #default="{ row }">{{ formatDate(row.currentPeriodStart) }} ~ {{ formatDate(row.currentPeriodEnd) }}</template>
        </el-table-column>
        <el-table-column label="自动续费" width="110">
          <template #default="{ row }">{{ row.autoRenew ? '是' : '否' }}</template>
        </el-table-column>
        <el-table-column label="取消时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.cancelledAt) }}</template>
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
