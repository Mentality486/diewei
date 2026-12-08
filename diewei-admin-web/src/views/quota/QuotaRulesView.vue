<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getQuotaRules, updateQuotaRules } from '@/api/quota'
import type { QuotaRule, QuotaRuleUpsertItem } from '@/api/quota'
import { formatDate } from '@/utils/format'

/** A-50 计费与赠送规则。按 code 批量 upsert，整批生效，必须带 reason。 */
const loading = ref(false)
const saving = ref(false)
const errorMessage = ref('')
const rules = ref<QuotaRule[]>([])
/** code → 用户改动过的字段。 */
const draft = ref<Record<string, Partial<QuotaRuleUpsertItem>>>({})

const dirtyCodes = computed(() => Object.keys(draft.value))

function current<K extends keyof QuotaRule>(row: QuotaRule, key: K): QuotaRule[K] {
  const d = draft.value[row.code]
  if (d && key in d) {
    return d[key as keyof QuotaRuleUpsertItem] as unknown as QuotaRule[K]
  }
  return row[key]
}

function patch(row: QuotaRule, key: keyof QuotaRuleUpsertItem, value: unknown): void {
  const existing = draft.value[row.code] ?? {}
  draft.value = { ...draft.value, [row.code]: { ...existing, [key]: value } }
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await getQuotaRules()
    rules.value = res.items
    draft.value = {}
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  if (dirtyCodes.value.length === 0) {
    ElMessage.info('没有要保存的修改')
    return
  }
  const items: QuotaRuleUpsertItem[] = dirtyCodes.value.map((code) => {
    const row = rules.value.find((r) => r.code === code)
    const d = draft.value[code] ?? {}
    return {
      ruleType: (d.ruleType ?? row?.ruleType ?? 'BILLING') as QuotaRuleUpsertItem['ruleType'],
      code,
      name: d.name ?? row?.name ?? code,
      unit: d.unit ?? row?.unit ?? undefined,
      unitPrice: d.unitPrice ?? row?.unitPrice ?? undefined,
      currency: d.currency ?? row?.currency ?? undefined,
      triggerEvent: d.triggerEvent ?? row?.triggerEvent ?? undefined,
      amount: d.amount ?? row?.amount ?? undefined,
      maxPerPeriod: d.maxPerPeriod ?? row?.maxPerPeriod ?? undefined,
      period: d.period ?? row?.period ?? undefined,
      priority: d.priority ?? row?.priority ?? undefined,
      effectiveFrom: d.effectiveFrom ?? row?.effectiveFrom ?? undefined,
      effectiveTo: d.effectiveTo ?? row?.effectiveTo ?? undefined,
      status: (d.status ?? row?.status ?? 'ACTIVE') as QuotaRuleUpsertItem['status'],
      remark: d.remark ?? row?.remark ?? undefined
    }
  })
  try {
    const { value } = await ElMessageBox.prompt(
      `将保存 ${items.length} 条规则，整批立即生效。请填写原因（至少 5 字，计入审计）：`,
      '确认保存',
      {
        confirmButtonText: '确认保存',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    saving.value = true
    await updateQuotaRules({ items, reason: value.trim() })
    ElMessage.success('已保存')
    load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e instanceof Error ? e.message : '保存失败')
    }
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-button type="primary" @click="load">刷新</el-button>
          <el-button type="success" :loading="saving" :disabled="dirtyCodes.length === 0" @click="save">
            保存修改（{{ dirtyCodes.length }}）
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="rules" stripe>
        <template #empty>
          <el-empty description="暂无规则" />
        </template>
        <el-table-column prop="code" label="规则 code" min-width="160" />
        <el-table-column prop="name" label="名称" min-width="150" />
        <el-table-column prop="ruleType" label="类型" width="100" />
        <el-table-column label="单价" width="160">
          <template #default="{ row }">
            <el-input-number
              :model-value="current(row, 'unitPrice') ?? undefined"
              :min="0"
              :precision="6"
              :step="0.000001"
              :controls="false"
              size="small"
              style="width: 140px"
              @update:model-value="(v: number | undefined) => patch(row, 'unitPrice', v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="额度/赠送量" width="150">
          <template #default="{ row }">
            <el-input-number
              :model-value="current(row, 'amount') ?? undefined"
              :min="0"
              :controls="false"
              size="small"
              @update:model-value="(v: number | undefined) => patch(row, 'amount', v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="每周期上限" width="150">
          <template #default="{ row }">
            <el-input-number
              :model-value="current(row, 'maxPerPeriod') ?? undefined"
              :min="0"
              :controls="false"
              size="small"
              @update:model-value="(v: number | undefined) => patch(row, 'maxPerPeriod', v)"
            />
          </template>
        </el-table-column>
        <el-table-column prop="period" label="周期" width="110">
          <template #default="{ row }">{{ row.period ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="生效区间" min-width="180">
          <template #default="{ row }">{{ formatDate(row.effectiveFrom) }} ~ {{ row.effectiveTo ? formatDate(row.effectiveTo) : '至今' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-switch
              :model-value="current(row, 'status') === 'ACTIVE'"
              @update:model-value="(v: boolean) => patch(row, 'status', v ? 'ACTIVE' : 'DISABLED')"
            />
          </template>
        </el-table-column>
      </el-table>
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
</style>
