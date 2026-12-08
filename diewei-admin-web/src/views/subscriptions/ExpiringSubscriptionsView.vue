<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listExpiringSubscriptions } from '@/api/subscriptions'
import type { Subscription } from '@/api/subscriptions'
import { formatDate } from '@/utils/format'

/** A-63 即将到期订阅。默认未来 7 天内到期且不自动续费。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Subscription[]>([])
const total = ref(0)
const query = reactive<{ days: number; page: number; size: number }>({ days: 7, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listExpiringSubscriptions({ ...query })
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
        <el-form-item label="未来天数">
          <el-input-number v-model="query.days" :min="1" :max="90" />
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
          <el-empty :description="`未来 ${query.days} 天内没有即将到期的订阅`" />
        </template>
        <el-table-column prop="id" label="订阅 ID" width="110" />
        <el-table-column prop="planName" label="套餐" min-width="140" />
        <el-table-column prop="status" label="状态" width="120" />
        <el-table-column label="到期日" min-width="140">
          <template #default="{ row }">{{ formatDate(row.currentPeriodEnd) }}</template>
        </el-table-column>
        <el-table-column label="自动续费" width="110">
          <template #default="{ row }">{{ row.autoRenew ? '是' : '否' }}</template>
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
