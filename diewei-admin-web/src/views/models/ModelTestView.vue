<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { testModel } from '@/api/models'
import type { ModelTestResult } from '@/api/models'

/**
 * A-43 模型连通性测试。
 *
 * 对 EMBEDDING 模型，后端走 embeddings 探活（D-151），返回的 replyPreview 是
 * 「embedding ok：vectors=N dim=D」而不是文本回复——这是正常的。
 */
const route = useRoute()
const router = useRouter()
const modelId = Number(route.params.id)

const testing = ref(false)
const result = ref<ModelTestResult | null>(null)
const errorMessage = ref('')
const form = reactive<{ prompt: string; credentialMode: 'PLATFORM' | 'BYOK' }>({
  prompt: 'ping',
  credentialMode: 'PLATFORM'
})

async function run(): Promise<void> {
  testing.value = true
  errorMessage.value = ''
  result.value = null
  try {
    result.value = await testModel(modelId, {
      prompt: form.prompt || 'ping',
      credentialMode: form.credentialMode
    })
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '测试失败'
  } finally {
    testing.value = false
  }
}
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <template #header>
        <div class="head">
          <span>模型 #{{ modelId }} 连通性测试</span>
          <el-button @click="router.back()">返回</el-button>
        </div>
      </template>

      <el-form label-width="110px" class="form">
        <el-form-item label="测试提示词">
          <el-input v-model="form.prompt" maxlength="200" show-word-limit placeholder="默认 ping" />
        </el-form-item>
        <el-form-item label="凭据模式">
          <el-select v-model="form.credentialMode" style="width: 200px">
            <el-option label="平台 Key" value="PLATFORM" />
            <el-option label="用户 BYOK" value="BYOK" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="testing" @click="run">开始测试</el-button>
        </el-form-item>
      </el-form>

      <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

      <el-descriptions v-if="result" :column="1" border class="result">
        <el-descriptions-item label="结果">
          <el-tag :type="result.ok ? 'success' : 'danger'">{{ result.ok ? '通过' : '失败' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="HTTP 状态">{{ result.httpStatus ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="耗时(ms)">{{ result.latencyMs ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="返回预览">{{ result.replyPreview ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="规范化错误">{{ result.normalizedError ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="原始错误">{{ result.rawError ?? '—' }}</el-descriptions-item>
      </el-descriptions>
    </el-card>
  </div>
</template>

<style scoped>
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.form {
  max-width: 640px;
}
.err {
  margin-bottom: 12px;
}
.result {
  max-width: 760px;
  margin-top: 8px;
}
</style>
