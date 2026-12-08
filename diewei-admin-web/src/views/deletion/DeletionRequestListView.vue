<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { executeDeletion, listDeletionRequests } from '@/api/deletion'
import type { DeletionRequest } from '@/api/deletion'
import { useAuthStore } from '@/stores/auth'
import { formatDateTime, stripException } from '@/utils/format'

/** A-24 注销申请。立即执行只对 SUPER_ADMIN 开放，且必须二次确认 + 原因 + 确认码。 */
const auth = useAuthStore()

const loading = ref(false)
const errorMessage = ref('')
const items = ref<DeletionRequest[]>([])
const total = ref(0)
const query = reactive<{
  status?: DeletionRequest['status']
  page: number
  size: number
}>({ status: undefined, page: 1, size: 20 })

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listDeletionRequests({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function reset(): void {
  query.status = undefined
  query.page = 1
  load()
}

async function onExecute(row: DeletionRequest): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt(
      '立即执行注销会真实删除该用户全部数据且不可恢复。请输入「确认码」（申请记录中的主体哈希）以继续。',
      '立即执行注销',
      {
        type: 'warning',
        confirmButtonText: '确认执行',
        cancelButtonText: '取消',
        inputPlaceholder: 'confirmSubjectHash',
        inputValidator: (v: string) => (v && v.trim().length > 0 ? true : '确认码不能为空')
      }
    )
    const reason = await ElMessageBox.prompt('请输入执行原因（≥5 字，将记入审计）', '执行原因', {
      confirmButtonText: '提交',
      cancelButtonText: '取消',
      inputValidator: (v: string) => (v && v.trim().length >= 5 ? true : '原因至少 5 个字')
    })
    await executeDeletion(row.id, {
      reason: reason.value.trim(),
      confirmSubjectHash: value.trim()
    })
    ElMessage.success('已提交执行')
    load()
  } catch (e) {
    if (e === 'cancel' || e === 'close') {
      return
    }
    // 错误已由 http 层提示，这里只兜底
  }
}

function statusTag(s: DeletionRequest['status']): 'success' | 'info' | 'warning' | 'danger' {
  if (s === 'SUCCEEDED') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'RUNNING') return 'warning'
  return 'info'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 160px">
            <el-option label="冷静期" value="COOLING" />
            <el-option label="执行中" value="RUNNING" />
            <el-option label="已完成" value="SUCCEEDED" />
            <el-option label="失败" value="FAILED" />
            <el-option label="已撤销" value="CANCELLED" />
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
          <el-empty description="暂无注销申请" />
        </template>
        <el-table-column prop="id" label="申请 ID" width="100" />
        <el-table-column prop="userEmail" label="用户邮箱" min-width="180">
          <template #default="{ row }">{{ row.userEmail ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="scopeType" label="粒度" width="120" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="申请时间" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.requestedAt) }}</template>
        </el-table-column>
        <el-table-column label="计划执行" min-width="170">
          <template #default="{ row }">{{ formatDateTime(row.executeAt) }}</template>
        </el-table-column>
        <el-table-column prop="errorMessage" label="失败原因" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ stripException(row.errorMessage) }}</template>
        </el-table-column>
        <el-table-column v-if="auth.isSuperAdmin" label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="danger"
              :disabled="row.status !== 'COOLING' && row.status !== 'FAILED'"
              @click="onExecute(row)"
            >
              立即执行
            </el-button>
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
