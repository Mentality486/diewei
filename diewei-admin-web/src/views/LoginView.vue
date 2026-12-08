<script setup lang="ts">
import { reactive, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { ErrorCode } from '@/api/types'

/**
 * 管理员登录页（A-01）。
 *
 * TOTP 输入框不是一开始就显示：管理员大多没启用，先摆出来会让人以为必填。
 * 只有在后端回 2004 ADMIN_TOTP_REQUIRED、或用户手动点「我有验证码」时才展开。
 */
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const formRef = ref<FormInstance>()
const form = reactive({ username: '', password: '', totpCode: '' })
const showTotp = ref(false)
const submitting = ref(false)

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, message: '密码至少 8 位', trigger: 'blur' }
  ]
}

const totpRequired = computed(() => showTotp.value)

async function submit(): Promise<void> {
  if (!formRef.value) {
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }
  submitting.value = true
  try {
    await auth.login({
      username: form.username.trim(),
      password: form.password,
      // 未展开时不要传空串：后端会把空串当成「提供了一个错误的验证码」
      ...(showTotp.value && form.totpCode ? { totpCode: form.totpCode } : {})
    })
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/dashboard'
    await router.replace(redirect)
  } catch (err) {
    // http 层已经把错误文案弹过了；这里只处理「需要验证码」这一种需要改界面的情况
    const message = err instanceof Error ? err.message : ''
    if (message.includes(ErrorCode.ADMIN_TOTP_REQUIRED) || message.includes('动态验证码')) {
      showTotp.value = true
      ElMessage.warning('该账号已启用动态验证码，请补充输入')
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-shell">
      <aside class="brand-panel">
        <div class="brand-mark">迭</div>
        <h1>迭未</h1>
        <p class="brand-slogan">让智能，持续进化。</p>
        <ul class="brand-points">
          <li>用户 · Agent · 额度 · 订阅一站式运营</li>
          <li>权限码驱动，操作全部留审计</li>
          <li>不渲染聊天与记忆正文（产品红线）</li>
        </ul>
      </aside>

      <div class="login-card">
        <div class="login-head">
          <h2>管理后台</h2>
          <p>请使用管理员账号登录</p>
        </div>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="large"
          @keyup.enter="submit"
        >
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" autocomplete="username" placeholder="请输入用户名" />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              autocomplete="current-password"
              placeholder="请输入密码"
            />
          </el-form-item>

          <el-form-item v-if="totpRequired" label="动态验证码" prop="totpCode">
            <el-input
              v-model="form.totpCode"
              maxlength="6"
              placeholder="6 位验证码"
              autocomplete="one-time-code"
            />
          </el-form-item>

          <el-button type="primary" class="submit" :loading="submitting" @click="submit">
            登录
          </el-button>

          <div v-if="!totpRequired" class="totp-hint">
            <el-button link type="primary" @click="showTotp = true">我已启用动态验证码</el-button>
          </div>
        </el-form>
      </div>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background:
    radial-gradient(1200px 600px at 10% 0%, var(--el-color-primary-light-8), transparent 60%),
    radial-gradient(900px 500px at 100% 100%, #6a5cff22, transparent 55%),
    var(--el-fill-color-light);
}

.login-shell {
  display: grid;
  grid-template-columns: 1.1fr 1fr;
  width: min(880px, 100%);
  min-height: 460px;
  background: var(--el-bg-color);
  border-radius: 16px;
  overflow: hidden;
  box-shadow: 0 18px 48px rgb(31 45 61 / 14%);
}

.brand-panel {
  padding: 40px 36px;
  color: #fff;
  background: var(--diewei-brand-gradient);
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 8px;
}

.brand-mark {
  width: 46px;
  height: 46px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 24px;
  font-weight: 700;
  background: rgb(255 255 255 / 18%);
  border: 1px solid rgb(255 255 255 / 28%);
}

.brand-panel h1 {
  margin: 6px 0 0;
  font-size: 28px;
  letter-spacing: 6px;
}

.brand-slogan {
  margin: 0;
  font-size: 13px;
  opacity: 0.9;
  letter-spacing: 1px;
}

.brand-points {
  margin: 20px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 10px;
  font-size: 13px;
  opacity: 0.92;
}

.brand-points li::before {
  content: '·';
  margin-right: 8px;
  opacity: 0.8;
}

.login-card {
  padding: 40px 36px;
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.login-head {
  margin-bottom: 22px;
}

.login-head h2 {
  margin: 0;
  font-size: 20px;
}

.login-head p {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.submit {
  width: 100%;
  margin-top: 4px;
}

.totp-hint {
  margin-top: 12px;
  text-align: center;
}

@media (max-width: 760px) {
  .login-shell {
    grid-template-columns: 1fr;
    min-height: 0;
  }

  .brand-panel {
    padding: 24px 24px 20px;
  }

  .brand-points {
    display: none;
  }
}
</style>
