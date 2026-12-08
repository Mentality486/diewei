<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listModelFailures } from '@/api/models'
import type { ModelFailure } from '@/api/models'
import { formatDateTime, orDash } from '@/utils/format'

/** A-44 模型调用失败记录。只读，用于定位上游问题。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<ModelFailure[]>([])
const total = ref(0)
const query = reactive<{
  modelCode?: string
  errorCode?: string
  from?: string
  to?: string
  page: number
  size: number
}>({ modelCode: undefined, errorCode: undefined, from: undefined, to: undefined, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listModelFailures({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.modelCode = undefined
  query.errorCode = undefined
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
        <el-form-item label="模型">
          <el-input v-model="query.modelCode" placeholder="模型 code" clearable style="width: 170px" />
        </el-form-item>
        <el-form-item label="错误码">
          <el-input v-model="query.errorCode" placeholder="如 1601" clearable style="width: 130px" />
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
          <el-empty description="暂无失败记录" />
        </template>
        <el-table-column prop="id" label="记录 ID" width="110" />
        <el-table-column prop="modelCode" label="模型" min-width="160" />
        <el-table-column prop="userId" label="用户 ID" width="110" />
        <el-table-column label="错误码" width="110">
          <template #default="{ row }">{{ orDash(row.errorCode) }}</template>
        </el-table-column>
        <el-table-column prop="latencyMs" label="耗时(ms)" width="110" />
        <el-table-column label="请求 ID" min-width="220">
          <template #default="{ row }">{{ orDash(row.requestId) }}</template>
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
