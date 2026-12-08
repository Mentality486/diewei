<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createModel, listModels, listProviders } from '@/api/models'
import type { AdminModel, AdminModelUpsertRequest, ModelType, Provider } from '@/api/models'

/**
 * A-41 模型列表。
 *
 * 编辑走独立详情页（A-42，`/models/:id`），连通性测试走 A-43。
 * 新建时需要选供应商；供应商停用会连带模型不可用，页面不做跨表校验——以后端为准。
 */
const router = useRouter()
const loading = ref(false)
const errorMessage = ref('')
const items = ref<AdminModel[]>([])
const providers = ref<Provider[]>([])

const filters = reactive<{ providerCode?: string; modelType?: ModelType; status?: AdminModel['status'] }>({
  providerCode: undefined,
  modelType: undefined,
  status: undefined
})

const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive<AdminModelUpsertRequest>({
  providerCode: '',
  code: '',
  displayName: '',
  upstreamName: '',
  modelType: 'CHAT',
  contextWindow: 32000,
  maxOutputTokens: 4096,
  inputPricePer1k: 0,
  outputPricePer1k: 0,
  currency: 'USD',
  isPlatform: true,
  isDefault: false,
  status: 'ACTIVE'
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listModels({ ...filters })
    items.value = res.items
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadProviders(): Promise<void> {
  try {
    const res = await listProviders()
    providers.value = res.items
  } catch {
    // 供应商加载失败不阻塞模型列表
  }
}

function reset(): void {
  filters.providerCode = undefined
  filters.modelType = undefined
  filters.status = undefined
  load()
}

function openCreate(): void {
  Object.assign(form, {
    providerCode: '',
    code: '',
    displayName: '',
    upstreamName: '',
    modelType: 'CHAT',
    contextWindow: 32000,
    maxOutputTokens: 4096,
    inputPricePer1k: 0,
    outputPricePer1k: 0,
    currency: 'USD',
    isPlatform: true,
    isDefault: false,
    status: 'ACTIVE'
  })
  dialogVisible.value = true
}

async function onCreate(): Promise<void> {
  if (!form.providerCode || !form.code?.trim() || !form.displayName?.trim() || !form.upstreamName?.trim()) {
    ElMessage.warning('供应商 / code / 名称 / upstream 名称必填')
    return
  }
  saving.value = true
  try {
    await createModel({ ...form })
    ElMessage.success('已创建模型')
    dialogVisible.value = false
    load()
  } catch {
    // 错误已由 http 层提示
  } finally {
    saving.value = false
  }
}

function statusTag(s: AdminModel['status']): 'success' | 'info' | 'warning' {
  if (s === 'ACTIVE') return 'success'
  if (s === 'DEPRECATED') return 'warning'
  return 'info'
}

onMounted(() => {
  load()
  loadProviders()
})
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="供应商">
          <el-select v-model="filters.providerCode" placeholder="全部" clearable style="width: 150px">
            <el-option v-for="p in providers" :key="p.code" :label="p.name" :value="p.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="filters.modelType" placeholder="全部" clearable style="width: 140px">
            <el-option label="对话 CHAT" value="CHAT" />
            <el-option label="向量 EMBEDDING" value="EMBEDDING" />
            <el-option label="语音识别 ASR" value="ASR" />
            <el-option label="语音合成 TTS" value="TTS" />
            <el-option label="图像 IMAGE" value="IMAGE" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filters.status" placeholder="全部" clearable style="width: 130px">
            <el-option label="启用" value="ACTIVE" />
            <el-option label="停用" value="DISABLED" />
            <el-option label="弃用" value="DEPRECATED" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="load">查询</el-button>
          <el-button @click="reset">重置</el-button>
          <el-button type="success" @click="openCreate">新建模型</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无模型" />
        </template>
        <el-table-column prop="code" label="code" width="150" />
        <el-table-column prop="displayName" label="名称" min-width="150" />
        <el-table-column prop="upstreamName" label="upstream" min-width="200" />
        <el-table-column prop="providerCode" label="供应商" width="120" />
        <el-table-column prop="modelType" label="类型" width="120" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="默认" width="80">
          <template #default="{ row }">
            <el-tag v-if="row.isDefault" type="success" size="small">默认</el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="router.push({ name: 'model-detail', params: { id: row.id } })">编辑</el-button>
            <el-button link type="warning" @click="router.push({ name: 'model-test', params: { id: row.id } })">测试</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="dialogVisible" title="新建模型" width="600px">
      <el-form label-width="120px">
        <el-form-item label="供应商" required>
          <el-select v-model="form.providerCode" style="width: 100%">
            <el-option v-for="p in providers" :key="p.code" :label="`${p.name} (${p.code})`" :value="p.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="code" required>
          <el-input v-model="form.code" placeholder="如 deepseek-chat" />
        </el-form-item>
        <el-form-item label="显示名称" required>
          <el-input v-model="form.displayName" />
        </el-form-item>
        <el-form-item label="upstream 名称" required>
          <el-input v-model="form.upstreamName" placeholder="上游真实模型 id，如 provider/model" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.modelType" style="width: 100%">
            <el-option label="CHAT" value="CHAT" />
            <el-option label="EMBEDDING" value="EMBEDDING" />
            <el-option label="ASR" value="ASR" />
            <el-option label="TTS" value="TTS" />
            <el-option label="IMAGE" value="IMAGE" />
          </el-select>
        </el-form-item>
        <el-form-item label="上下文窗口">
          <el-input-number v-model="form.contextWindow" :min="512" :step="1024" />
        </el-form-item>
        <el-form-item label="最大输出">
          <el-input-number v-model="form.maxOutputTokens" :min="1" :step="256" />
        </el-form-item>
        <el-form-item label="输入价/1K">
          <el-input-number v-model="form.inputPricePer1k" :min="0" :precision="6" :step="0.0001" />
        </el-form-item>
        <el-form-item label="输出价/1K">
          <el-input-number v-model="form.outputPricePer1k" :min="0" :precision="6" :step="0.0001" />
        </el-form-item>
        <el-form-item label="币种">
          <el-input v-model="form.currency" style="width: 120px" />
        </el-form-item>
        <el-form-item label="平台模型">
          <el-switch v-model="form.isPlatform" />
        </el-form-item>
        <el-form-item label="默认模型">
          <el-switch v-model="form.isDefault" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="启用" value="ACTIVE" />
            <el-option label="停用" value="DISABLED" />
            <el-option label="弃用" value="DEPRECATED" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onCreate">保存</el-button>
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
