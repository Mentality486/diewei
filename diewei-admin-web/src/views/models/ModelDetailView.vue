<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listModels, updateModel } from '@/api/models'
import type { AdminModel, AdminModelUpsertRequest } from '@/api/models'

/**
 * A-42 模型详情 / 编辑。
 *
 * 契约没有 `GET /admin/models/{id}`，只能取全量列表后按 id 定位。
 * `code` 创建后不可改（契约注明），编辑时禁用。
 */
const route = useRoute()
const router = useRouter()

const modelId = Number(route.params.id)
const loading = ref(true)
const errorMessage = ref('')
const found = ref<AdminModel | null>(null)
const saving = ref(false)

const form = reactive<AdminModelUpsertRequest>({
  displayName: '',
  upstreamName: '',
  modelType: 'CHAT',
  contextWindow: 0,
  maxOutputTokens: 0,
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
    const res = await listModels({})
    const hit = res.items.find((m) => m.id === modelId) ?? null
    found.value = hit
    if (!hit) {
      errorMessage.value = `未找到 id=${modelId} 的模型`
      return
    }
    Object.assign(form, {
      displayName: hit.displayName,
      upstreamName: hit.upstreamName,
      modelType: hit.modelType,
      contextWindow: hit.contextWindow,
      maxOutputTokens: hit.maxOutputTokens,
      inputPricePer1k: hit.inputPricePer1k ?? 0,
      outputPricePer1k: hit.outputPricePer1k ?? 0,
      currency: hit.currency ?? 'USD',
      isPlatform: hit.isPlatform,
      isDefault: hit.isDefault,
      status: hit.status
    })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function onSave(): Promise<void> {
  if (!form.displayName?.trim() || !form.upstreamName?.trim()) {
    ElMessage.warning('名称与 upstream 名称必填')
    return
  }
  try {
    await ElMessageBox.confirm('确认保存对该模型的修改？修改价格会立即影响后续计费。', '保存模型', {
      type: 'warning',
      confirmButtonText: '保存',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  saving.value = true
  try {
    await updateModel(modelId, { ...form })
    ElMessage.success('已保存')
    load()
  } catch {
    // 错误已由 http 层提示
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <template #header>
        <div class="head">
          <span>模型 #{{ modelId }} 详情</span>
          <div>
            <el-button @click="router.back()">返回</el-button>
            <el-button type="warning" @click="router.push({ name: 'model-test', params: { id: modelId } })">连通性测试</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

      <div v-loading="loading">
        <el-form v-if="found" label-width="130px" class="form">
          <el-form-item label="code">
            <el-input :model-value="found.code" disabled />
          </el-form-item>
          <el-form-item label="供应商">
            <el-input :model-value="found.providerCode" disabled />
          </el-form-item>
          <el-form-item label="显示名称" required>
            <el-input v-model="form.displayName" />
          </el-form-item>
          <el-form-item label="upstream 名称" required>
            <el-input v-model="form.upstreamName" />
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
            <el-input-number v-model="form.contextWindow" :min="0" :step="1024" />
          </el-form-item>
          <el-form-item label="最大输出">
            <el-input-number v-model="form.maxOutputTokens" :min="0" :step="256" />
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
          <el-form-item>
            <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
          </el-form-item>
        </el-form>
        <el-empty v-else-if="!loading" description="模型不存在" />
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.err {
  margin-bottom: 12px;
}
.form {
  max-width: 640px;
}
</style>
