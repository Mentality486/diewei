<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getSecurityPolicy, updateSecurityPolicy } from '@/api/system'
import type { SecurityPolicyUpdateRequest } from '@/api/system'

/** A-82 安全策略。整体保存，需填写原因（≥5 字）并计入审计。 */
const loading = ref(false)
const saving = ref(false)
const errorMessage = ref('')

const form = reactive<Omit<SecurityPolicyUpdateRequest, 'reason'>>({
  passwordMinLength: 8,
  passwordRequireLetterDigit: true,
  loginFailLockThreshold: 5,
  loginLockMinutes: 15,
  accessTokenTtlSeconds: 3600,
  refreshTokenTtlDays: 30,
  adminSessionTtlHours: 8,
  adminIpWhitelist: [],
  sensitiveOpRequireConfirm: true
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const p = await getSecurityPolicy()
    form.passwordMinLength = p.passwordMinLength
    form.passwordRequireLetterDigit = p.passwordRequireLetterDigit
    form.loginFailLockThreshold = p.loginFailLockThreshold
    form.loginLockMinutes = p.loginLockMinutes
    form.accessTokenTtlSeconds = p.accessTokenTtlSeconds
    form.refreshTokenTtlDays = p.refreshTokenTtlDays
    form.adminSessionTtlHours = p.adminSessionTtlHours
    form.adminIpWhitelist = p.adminIpWhitelist ?? []
    form.sensitiveOpRequireConfirm = p.sensitiveOpRequireConfirm
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt(
      '将保存安全策略并立即生效。请填写原因（至少 5 字，计入审计）：',
      '确认保存',
      {
        confirmButtonText: '确认保存',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    saving.value = true
    await updateSecurityPolicy({
      ...form,
      adminIpWhitelist: form.adminIpWhitelist ?? [],
      reason: value.trim()
    })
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
    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card v-loading="loading" shadow="never">
      <el-form label-width="200px" class="form">
        <el-form-item label="密码最小长度">
          <el-input-number v-model="form.passwordMinLength" :min="6" :max="64" />
        </el-form-item>
        <el-form-item label="密码须含字母与数字">
          <el-switch v-model="form.passwordRequireLetterDigit" />
        </el-form-item>
        <el-form-item label="登录失败锁定阈值">
          <el-input-number v-model="form.loginFailLockThreshold" :min="1" :max="20" />
          <span class="hint">连续失败达到该次数后锁定</span>
        </el-form-item>
        <el-form-item label="锁定时长（分钟）">
          <el-input-number v-model="form.loginLockMinutes" :min="1" :max="1440" />
        </el-form-item>
        <el-form-item label="访问令牌有效期（秒）">
          <el-input-number v-model="form.accessTokenTtlSeconds" :min="60" :max="86400" />
        </el-form-item>
        <el-form-item label="刷新令牌有效期（天）">
          <el-input-number v-model="form.refreshTokenTtlDays" :min="1" :max="365" />
        </el-form-item>
        <el-form-item label="管理员会话有效期（小时）">
          <el-input-number v-model="form.adminSessionTtlHours" :min="1" :max="72" />
          <span class="hint">契约上限 8 小时，超出由后端裁剪</span>
        </el-form-item>
        <el-form-item label="管理员 IP 白名单">
          <el-select
            v-model="form.adminIpWhitelist"
            multiple
            filterable
            allow-create
            default-first-option
            placeholder="留空表示不限制；回车添加 IP"
            style="width: 420px"
          >
            <el-option v-for="ip in form.adminIpWhitelist ?? []" :key="ip" :label="ip" :value="ip" />
          </el-select>
        </el-form-item>
        <el-form-item label="敏感操作需二次确认">
          <el-switch v-model="form.sensitiveOpRequireConfirm" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="saving" @click="save">保存</el-button>
          <el-button @click="load">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<style scoped>
.err {
  margin-bottom: 12px;
}
.form {
  max-width: 720px;
}
.hint {
  margin-left: 12px;
  color: #909399;
  font-size: 12px;
}
</style>
