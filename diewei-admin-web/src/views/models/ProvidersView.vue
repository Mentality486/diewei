<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createProvider, listProviders, updateProvider } from '@/api/models'
import type { Provider, ProviderUpsertRequest } from '@/api/models'

/**
 * A-40 模型供应商。
 *
 * 供应商接口永不返回密钥字段——密钥只走环境变量，本页没有密钥输入框。
 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<Provider[]>([])

const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const form = reactive<ProviderUpsertRequest>({
  code: '',
  name: '',
  protocol: 'OPENAI',
  baseUrl: '',
  apiPath: '',
  authType: 'BEARER',
  timeoutMs: 60000,
  maxRetries: 2,
  supportsStream: true,
  status: 'ACTIVE',
  sortOrder: 0
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listProviders()
    items.value = res.items
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  Object.assign(form, {
    code: '',
    name: '',
    protocol: 'OPENAI',
    baseUrl: '',
    apiPath: '',
    authType: 'BEARER',
    timeoutMs: 60000,
    maxRetries: 2,
    supportsStream: true,
    status: 'ACTIVE',
    sortOrder: 0
  })
  dialogVisible.value = true
}

function openEdit(row: Provider): void {
  editingId.value = row.id
  Object.assign(form, {
    code: row.code,
    name: row.name,
    protocol: row.protocol,
    baseUrl: row.baseUrl,
    apiPath: row.apiPath ?? '',
    authType: row.authType ?? 'BEARER',
    timeoutMs: row.timeoutMs ?? 60000,
    maxRetries: row.maxRetries ?? 2,
    supportsStream: row.supportsStream ?? true,
    status: row.status,
    sortOrder: row.sortOrder ?? 0
  })
  dialogVisible.value = true
}

async function onSubmit(): Promise<void> {
  if (!form.code?.trim() || !form.name?.trim() || !form.baseUrl?.trim()) {
    ElMessage.warning('code / 名称 / baseUrl 必填')
    return
  }
  saving.value = true
  try {
    if (editingId.value === null) {
      await createProvider({ ...form })
      ElMessage.success('已创建供应商')
    } else {
      const id = editingId.value
      await updateProvider(id, { ...form })
      ElMessage.success('已更新供应商')
    }
    dialogVisible.value = false
    load()
  } catch {
    // 错误已由 http 层提示
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: Provider): Promise<void> {
  const next = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  try {
    await ElMessageBox.confirm(
      `确认将供应商「${row.name}」置为 ${next}？停用后其下所有模型不可用。`,
      '变更供应商状态',
      { type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  await updateProvider(row.id, { status: next })
  ElMessage.success('已更新')
  load()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-button type="primary" @click="load">刷新</el-button>
          <el-button type="success" @click="openCreate">新建供应商</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无供应商" />
        </template>
        <el-table-column prop="code" label="code" width="140" />
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column prop="protocol" label="协议" width="130" />
        <el-table-column prop="baseUrl" label="Base URL" min-width="240" />
        <el-table-column prop="authType" label="鉴权" width="110" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link :type="row.status === 'ACTIVE' ? 'danger' : 'success'" @click="toggleStatus(row)">
              {{ row.status === 'ACTIVE' ? '停用' : '启用' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="editingId === null ? '新建供应商' : '编辑供应商'" width="560px">
      <el-form label-width="110px">
        <el-form-item label="code" required>
          <el-input v-model="form.code" :disabled="editingId !== null" placeholder="如 openai" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="form.name" />
        </el-form-item>
        <el-form-item label="协议" required>
          <el-select v-model="form.protocol" style="width: 100%">
            <el-option label="OPENAI" value="OPENAI" />
            <el-option label="ANTHROPIC" value="ANTHROPIC" />
            <el-option label="GEMINI" value="GEMINI" />
            <el-option label="CUSTOM" value="CUSTOM" />
          </el-select>
        </el-form-item>
        <el-form-item label="Base URL" required>
          <el-input v-model="form.baseUrl" placeholder="https://api.example.com/v1" />
        </el-form-item>
        <el-form-item label="API 路径">
          <el-input v-model="form.apiPath" placeholder="可选，如 /chat/completions" />
        </el-form-item>
        <el-form-item label="鉴权方式">
          <el-select v-model="form.authType" style="width: 100%">
            <el-option label="BEARER" value="BEARER" />
            <el-option label="HEADER" value="HEADER" />
            <el-option label="QUERY" value="QUERY" />
          </el-select>
        </el-form-item>
        <el-form-item label="超时(ms)">
          <el-input-number v-model="form.timeoutMs" :min="1000" :step="1000" />
        </el-form-item>
        <el-form-item label="最大重试">
          <el-input-number v-model="form.maxRetries" :min="0" :max="10" />
        </el-form-item>
        <el-form-item label="支持流式">
          <el-switch v-model="form.supportsStream" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="启用" value="ACTIVE" />
            <el-option label="停用" value="DISABLED" />
          </el-select>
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
