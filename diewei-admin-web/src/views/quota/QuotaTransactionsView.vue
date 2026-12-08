<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listQuotaTransactions } from '@/api/quota'
import type { QuotaTransaction } from '@/api/quota'
import { formatDateTime, formatNumber } from '@/utils/format'

/** A-52 额度流水。倒序分页；只读。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<QuotaTransaction[]>([])
const total = ref(0)
const query = reactive<{
  userId?: number
  txType?: QuotaTransaction['txType']
  from?: string
  to?: string
  page: number
  size: number
}>({ userId: undefined, txType: undefined, from: undefined, to: undefined, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listQuotaTransactions({ ...query })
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
  query.txType = undefined
  query.from = undefined
  query.to = undefined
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
          <el-input-number v-model="query.userId" :min="1" :controls="false" placeholder="用户" style="width: 130px" />
        </el-form-item>
        <el-form-item label="流水类型">
          <el-select v-model="query.txType" placeholder="全部" clearable style="width: 150px">
            <el-option label="发放 GRANT" value="GRANT" />
            <el-option label="预扣 RESERVE" value="RESERVE" />
            <el-option label="结算 SETTLE" value="SETTLE" />
            <el-option label="释放 RELEASE" value="RELEASE" />
            <el-option label="退款 REFUND" value="REFUND" />
            <el-option label="过期 EXPIRE" value="EXPIRE" />
            <el-option label="人工调整 ADMIN_ADJUST" value="ADMIN_ADJUST" />
          </el-select>
        </el-form-item>
        <el-form-item label="开始">
          <el-date-picker v-model="query.from" type="date" value-format="YYYY-MM-DD" placeholder="起始日期" style="width: 150px" />
        </el-form-item>
        <el-form-item label="结束">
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
          <el-empty description="暂无流水" />
        </template>
        <el-table-column prop="id" label="流水 ID" width="100" />
        <el-table-column prop="quotaType" label="类型" width="100" />
        <el-table-column prop="txType" label="流水类型" width="150" />
        <el-table-column label="变动量" min-width="120">
          <template #default="{ row }">
            <span :class="row.amount < 0 ? 'neg' : 'pos'">{{ row.amount > 0 ? '+' : '' }}{{ formatNumber(row.amount) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="变动后余额" min-width="140">
          <template #default="{ row }">{{ formatNumber(row.balanceAfter) }}</template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="200">
          <template #default="{ row }">{{ row.remark ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="发生时间" min-width="170">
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
.pos {
  color: var(--el-color-success);
}
.neg {
  color: var(--el-color-danger);
}
</style>
