<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listConfig, updateConfig } from '@/api/system'
import type { ConfigItem } from '@/api/system'
import { formatDateTime } from '@/utils/format'

/**
 * A-80 系统配置。`isSecret=true` 的项后端恒返回 `***`，前端不提供查看明文入口。
 * 只有 `editable=true` 的项可改；保存需填写原因（≥5 字）并计入审计。
 */
const loading = ref(false)
const saving = ref(false)
const errorMessage = ref('')
const items = ref<ConfigItem[]>([])
const groupName = ref<string | undefined>(undefined)
/** configKey → 编辑中的新值（仅记录被改过的项）。 */
const draft = ref<Record<string, string>>({})

const editableItems = computed(() => items.value.filter((i) => i.editable && !i.isSecret))
const changedItems = computed(() =>
  editableItems.value
    .filter((i) => draft.value[i.configKey] !== undefined && draft.value[i.configKey] !== i.configValue)
    .map((i) => ({ configKey: i.configKey, configValue: draft.value[i.configKey] ?? '' }))
)

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listConfig(groupName.value)
    items.value = res.items
    draft.value = {}
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function onEdit(row: ConfigItem, value: string): void {
  draft.value[row.configKey] = value
}

async function save(): Promise<void> {
  if (changedItems.value.length === 0) {
    ElMessage.info('没有要保存的修改')
    return
  }
  try {
    const { value } = await ElMessageBox.prompt(
      `将保存 ${changedItems.value.length} 项配置修改。请填写原因（至少 5 字，计入审计）：`,
      '确认保存',
      {
        confirmButtonText: '确认保存',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    saving.value = true
    await updateConfig({ items: changedItems.value, reason: value.trim() })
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

function groupTag(g?: string): string {
  return g ?? '未分组'
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="配置分组">
          <el-input v-model="groupName" placeholder="如 quota / security" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="load">查询</el-button>
          <el-button type="success" :loading="saving" :disabled="changedItems.length === 0" @click="save">
            保存修改（{{ changedItems.length }}）
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无配置项" />
        </template>
        <el-table-column label="分组" width="120">
          <template #default="{ row }">{{ groupTag(row.groupName) }}</template>
        </el-table-column>
        <el-table-column prop="configKey" label="配置键" min-width="220" />
        <el-table-column label="值" min-width="260">
          <template #default="{ row }">
            <el-tag v-if="row.isSecret" type="warning">••••（已脱敏）</el-tag>
            <el-input
              v-else-if="row.editable"
              :model-value="draft[row.configKey] ?? row.configValue"
              size="small"
              @update:model-value="(v: string) => onEdit(row, v)"
            />
            <span v-else class="readonly">{{ row.configValue }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="valueType" label="类型" width="100" />
        <el-table-column prop="description" label="说明" min-width="200">
          <template #default="{ row }">{{ row.description ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="更新时间" min-width="160">
          <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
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
.readonly {
  color: #909399;
}
</style>
