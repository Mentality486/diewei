<script setup lang="ts">
/**
 * 后台支付订单（A-63，只读）。
 *
 * 只展示订单与金额，不展示渠道密钥；用户身份只给 userId/username。
 */
import { onMounted, reactive, ref } from 'vue'
import { listPaymentOrders } from '@/api/payments'
import type { AdminPaymentOrder, PaymentChannel, PaymentStatus } from '@/api/payments'
import { formatDateTime } from '@/utils/format'

const loading = ref(false)
const errorMessage = ref('')
const items = ref<AdminPaymentOrder[]>([])
const total = ref(0)
const query = reactive<{
  channel?: PaymentChannel
  status?: PaymentStatus
  orderNo?: string
  page: number
  size: number
}>({
  channel: undefined,
  status: undefined,
  orderNo: undefined,
  page: 1,
  size: 20
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listPaymentOrders({
      channel: query.channel,
      status: query.status,
      orderNo: query.orderNo || undefined,
      limit: query.size,
      offset: (query.page - 1) * query.size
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
  query.channel = undefined
  query.status = undefined
  query.orderNo = undefined
  query.page = 1
  load()
}

function statusTag(s: PaymentStatus): 'success' | 'info' | 'warning' | 'danger' {
  if (s === 'PAID') return 'success'
  if (s === 'CREATED') return 'info'
  if (s === 'FAILED') return 'danger'
  return 'warning'
}

function yuan(cents: number): string {
  return (cents / 100).toFixed(2)
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="渠道">
          <el-select v-model="query.channel" placeholder="全部" clearable style="width: 130px">
            <el-option label="微信支付" value="WECHAT" />
            <el-option label="支付宝" value="ALIPAY" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 130px">
            <el-option label="待支付" value="CREATED" />
            <el-option label="已支付" value="PAID" />
            <el-option label="已关闭" value="CLOSED" />
            <el-option label="失败" value="FAILED" />
          </el-select>
        </el-form-item>
        <el-form-item label="订单号">
          <el-input v-model="query.orderNo" placeholder="精确匹配" clearable style="width: 220px" />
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
          <el-empty description="暂无支付订单" />
        </template>
        <el-table-column prop="orderNo" label="订单号" min-width="185" show-overflow-tooltip />
        <el-table-column label="渠道" width="110">
          <template #default="{ row }">
            <el-tag :type="row.channel === 'WECHAT' ? 'success' : 'primary'">
              {{ row.channel === 'WECHAT' ? '微信' : '支付宝' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="planCode" label="套餐" width="84" />
        <el-table-column label="周期" width="80">
          <template #default="{ row }">{{ row.billingCycle === 'MONTHLY' ? '月付' : '年付' }}</template>
        </el-table-column>
        <el-table-column label="金额" width="108" align="right">
          <template #default="{ row }">{{ row.currency }} {{ yuan(row.amountCents) }}</template>
        </el-table-column>
        <el-table-column label="用户" width="72">
          <template #default="{ row }">{{ row.username ?? ('#' + row.userId) }}</template>
        </el-table-column>
        <el-table-column label="渠道流水号" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.externalTradeNo ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="创建时间" width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="支付时间" width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.paidAt ? formatDateTime(row.paidAt) : '—' }}</template>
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
