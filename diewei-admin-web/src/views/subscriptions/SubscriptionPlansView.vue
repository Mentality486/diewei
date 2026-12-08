<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createPlan, listPlans, updatePlan } from '@/api/subscriptions'
import type { Plan, PlanUpsertRequest } from '@/api/subscriptions'
import { formatNumber } from '@/utils/format'

/**
 * A-60 套餐管理。
 *
 * 契约 `PlanDto` 没有 id，但 PATCH 需要 id —— 编辑时若行内无 id，
 * 要求操作员手填「套餐 ID」（已知契约缺口，记录在验收报告里）。
 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Plan[]>([])

const dialogVisible = ref(false)
const saving = ref(false)
const editId = ref<number | null>(null)
const reason = ref('')
const form = reactive<PlanUpsertRequest>({
  code: '',
  name: '',
  tier: 'BASIC',
  priceMonthly: 0,
  priceYearly: null,
  currency: 'CNY',
  monthlyTokenQuota: 0,
  storageQuotaBytes: 0,
  knowledgeDocLimit: 0,
  agentLimit: 1,
  status: 'ACTIVE',
  sortOrder: 0,
  reason: ''
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listPlans()
    items.value = res.items
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editId.value = null
  reason.value = ''
  Object.assign(form, {
    code: '',
    name: '',
    tier: 'BASIC',
    priceMonthly: 0,
    priceYearly: null,
    currency: 'CNY',
    monthlyTokenQuota: 0,
    storageQuotaBytes: 0,
    knowledgeDocLimit: 0,
    agentLimit: 1,
    status: 'ACTIVE',
    sortOrder: 0,
    reason: ''
  })
  dialogVisible.value = true
}

function openEdit(row: Plan): void {
  editId.value = row.id ?? null
  reason.value = ''
  Object.assign(form, {
    code: row.code,
    name: row.name,
    tier: row.tier,
    priceMonthly: row.priceMonthly,
    priceYearly: row.priceYearly ?? null,
    currency: row.currency,
    monthlyTokenQuota: row.monthlyTokenQuota,
    storageQuotaBytes: row.storageQuotaBytes,
    knowledgeDocLimit: row.knowledgeDocLimit,
    agentLimit: row.agentLimit,
    status: row.status ?? 'ACTIVE',
    sortOrder: row.sortOrder ?? 0,
    reason: ''
  })
  dialogVisible.value = true
}

async function onSubmit(): Promise<void> {
  if (!form.code?.trim() || !form.name?.trim()) {
    ElMessage.warning('code 与名称必填')
    return
  }
  if (reason.value.trim().length < 5) {
    ElMessage.warning('变更原因至少 5 个字')
    return
  }
  const payload: PlanUpsertRequest = { ...form, reason: reason.value.trim() }
  saving.value = true
  try {
    if (editId.value === null) {
      await createPlan(payload)
      ElMessage.success('已创建套餐')
    } else {
      await updatePlan(editId.value, payload)
      ElMessage.success('已更新套餐')
    }
    dialogVisible.value = false
    load()
  } catch {
    // 错误已由 http 层提示
  } finally {
    saving.value = false
  }
}

async function resolveIdForEdit(row: Plan): Promise<void> {
  if (row.id !== undefined) {
    openEdit(row)
    return
  }
  try {
    const { value } = await ElMessageBox.prompt(
      `契约未返回套餐「${row.code}」的 ID。请输入该套餐的数据库 ID 以更新（≥1 的整数）。`,
      '需要套餐 ID',
      {
        confirmButtonText: '下一步',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (/^\d+$/.test(v) && Number(v) > 0 ? true : '请输入正整数 ID')
      }
    )
    editId.value = Number(value)
    openEditWithId(row, Number(value))
  } catch {
    // 取消
  }
}

function openEditWithId(row: Plan, id: number): void {
  openEdit(row)
  editId.value = id
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-button type="primary" @click="load">刷新</el-button>
          <el-button type="success" @click="openCreate">新建套餐</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无套餐" />
        </template>
        <el-table-column prop="code" label="code" width="130" />
        <el-table-column prop="name" label="名称" min-width="130" />
        <el-table-column prop="tier" label="档位" width="100" />
        <el-table-column label="月付" width="110">
          <template #default="{ row }">{{ row.priceMonthly }} {{ row.currency }}</template>
        </el-table-column>
        <el-table-column label="月 token 额度" min-width="150">
          <template #default="{ row }">{{ formatNumber(row.monthlyTokenQuota) }}</template>
        </el-table-column>
        <el-table-column prop="agentLimit" label="Agent 上限" width="120" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="(row.status ?? 'ACTIVE') === 'ACTIVE' ? 'success' : 'info'">{{ row.status ?? 'ACTIVE' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="resolveIdForEdit(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="editId === null ? '新建套餐' : '编辑套餐'" width="620px">
      <el-form label-width="130px">
        <el-form-item label="code" required>
          <el-input v-model="form.code" :disabled="editId !== null" placeholder="如 PRO" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="档位">
          <el-input v-model="form.tier" style="width: 200px" />
        </el-form-item>
        <el-form-item label="月付价格">
          <el-input-number v-model="form.priceMonthly" :min="0" :precision="2" :step="1" />
        </el-form-item>
        <el-form-item label="年付价格">
          <el-input-number v-model="form.priceYearly" :min="0" :precision="2" :step="1" />
        </el-form-item>
        <el-form-item label="币种">
          <el-input v-model="form.currency" style="width: 120px" />
        </el-form-item>
        <el-form-item label="月 token 额度">
          <el-input-number v-model="form.monthlyTokenQuota" :min="0" :step="100000" />
        </el-form-item>
        <el-form-item label="存储配额(字节)">
          <el-input-number v-model="form.storageQuotaBytes" :min="0" :step="1073741824" />
        </el-form-item>
        <el-form-item label="知识文档上限">
          <el-input-number v-model="form.knowledgeDocLimit" :min="0" />
        </el-form-item>
        <el-form-item label="Agent 上限">
          <el-input-number v-model="form.agentLimit" :min="1" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="在售" value="ACTIVE" />
            <el-option label="下架" value="DISABLED" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="0" />
        </el-form-item>
        <el-form-item label="变更原因" required>
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="500" show-word-limit placeholder="≥5 字，将记入审计" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSubmit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.filter-card {
  margin-bottom: 12px;
}
.err {
  margin-bottom: 12px;
}
</style>
