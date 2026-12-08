<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listAuditLogs } from '@/api/audit'
import type { AuditLog } from '@/api/audit'
import { formatDateTime } from '@/utils/format'

/** A-110 审计日志（只读）。detail 已由后端白名单裁剪。 */
const router = useRouter()
const loading = ref(false)
const errorMessage = ref('')
const items = ref<AuditLog[]>([])
const total = ref(0)
const query = reactive<{
  actorType?: AuditLog['actorType']
  actorId?: number | undefined
  action?: string
  resourceType?: string
  from?: string
  to?: string
  page: number
  size: number
}>({
  actorType: undefined,
  actorId: undefined,
  action: undefined,
  resourceType: undefined,
  from: undefined,
  to: undefined,
  page: 1,
  size: 20
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listAuditLogs({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.actorType = undefined
  query.actorId = undefined
  query.action = undefined
  query.resourceType = undefined
  query.from = undefined
  query.to = undefined
  query.page = 1
  load()
}

function resultTag(r: AuditLog['result']): 'success' | 'danger' | 'warning' {
  if (r === 'SUCCESS') return 'success'
  if (r === 'DENIED') return 'warning'
  return 'danger'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="主体类型">
          <el-select v-model="query.actorType" placeholder="全部" clearable style="width: 130px">
            <el-option label="USER" value="USER" />
            <el-option label="ADMIN" value="ADMIN" />
            <el-option label="SYSTEM" value="SYSTEM" />
          </el-select>
        </el-form-item>
        <el-form-item label="主体 ID">
          <el-input-number v-model="query.actorId" :min="1" :controls="false" placeholder="可选" style="width: 130px" />
        </el-form-item>
        <el-form-item label="动作">
          <el-input v-model="query.action" placeholder="如 ADMIN_CREATE" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item label="资源类型">
          <el-input v-model="query.resourceType" placeholder="如 admin" clearable style="width: 140px" />
        </el-form-item>
        <el-form-item label="开始日期">
          <el-date-picker v-model="query.from" type="date" value-format="YYYY-MM-DD" style="width: 150px" />
        </el-form-item>
        <el-form-item label="结束日期">
          <el-date-picker v-model="query.to" type="date" value-format="YYYY-MM-DD" style="width: 150px" />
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
          <el-empty description="暂无审计日志" />
        </template>
        <el-table-column prop="id" label="ID" width="90" />
        <el-table-column prop="actorType" label="主体" width="100" />
        <el-table-column prop="actorName" label="主体名" min-width="130">
          <template #default="{ row }">{{ row.actorName ?? row.actorId ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="action" label="动作" min-width="180" />
        <el-table-column prop="resourceType" label="资源类型" width="130">
          <template #default="{ row }">{{ row.resourceType ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="结果" width="100">
          <template #default="{ row }">
            <el-tag :type="resultTag(row.result)">{{ row.result }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="ipAddress" label="IP" width="140">
          <template #default="{ row }">{{ row.ipAddress ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name: 'audit-detail', params: { id: row.id } })">详情</el-button>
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
