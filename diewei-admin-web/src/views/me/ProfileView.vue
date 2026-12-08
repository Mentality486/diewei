<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import * as adminApi from '@/api/admin'
import { useAuthStore } from '@/stores/auth'

/**
 * 个人设置（A-01 侧的 /me）。
 *
 * 只做两件事：看自己的身份与权限、改自己的密码。
 * 权限码是只读的——改角色走 A-101，不在这里给自己提权。
 */
const auth = useAuthStore()
const me = computed(() => auth.me)

const pwdVisible = ref(false)
const pwdForm = reactive({ current: '', next: '', confirm: '', totp: '' })
const submitting = ref(false)

onMounted(() => {
  // 直接进本页（刷新）时 store 可能还没 restore
  if (!auth.initialized) {
    void auth.restore()
  }
})

function openPwd(): void {
  pwdForm.current = ''
  pwdForm.next = ''
  pwdForm.confirm = ''
  pwdForm.totp = ''
  pwdVisible.value = true
}

/**
 * 前端只做「一致性与格式」预检，真正的强度判定在后端：
 * 长度 ≥12、含大小写/数字/符号三类里至少三类（错误码 1102）。
 * 这里不复制那套正则——两处判定一旦不一致，用户会看到前后矛盾的提示。
 */
function validate(): string | null {
  if (!pwdForm.current) {
    return '请输入当前密码'
  }
  if (pwdForm.next.length < 12) {
    return '新密码至少 12 位'
  }
  if (pwdForm.next !== pwdForm.confirm) {
    return '两次输入的新密码不一致'
  }
  if (pwdForm.next === pwdForm.current) {
    return '新密码不能与当前密码相同'
  }
  // 已启用 TOTP 时动态码必填：不填后端返回 2004，不如前端先说明
  if (me.value?.totpEnabled && !/^\d{6}$/.test(pwdForm.totp)) {
    return '请输入 6 位动态验证码'
  }
  return null
}

async function submitPwd(): Promise<void> {
  const err = validate()
  if (err) {
    ElMessage.warning(err)
    return
  }
  submitting.value = true
  try {
    await adminApi.changePassword({
      oldPassword: pwdForm.current,
      newPassword: pwdForm.next,
      // 未启用时传 undefined 而不是空串：后端会把空串当成「提供了错误的验证码」
      totpCode: me.value?.totpEnabled ? pwdForm.totp : undefined
    })
    ElMessage.success('密码已修改，请用新密码重新登录')
    pwdVisible.value = false
    // 改密后当前会话在服务端已被吊销，这里主动登出避免用户下次操作才 401
    await auth.logout()
    window.location.assign('/login')
  } catch {
    // http 层已按错误码提示（1102 强度不足 / 2004、2005 需要动态码）
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div>
    <el-card shadow="never" class="mb">
      <template #header>账号信息</template>
      <el-descriptions :column="2" border>
        <el-descriptions-item label="管理员 ID">{{ me?.id ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="用户名">{{ me?.username ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="显示名">{{ me?.displayName ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="双重验证（TOTP）">
          <el-tag :type="me?.totpEnabled ? 'success' : 'info'" size="small">
            {{ me?.totpEnabled ? '已启用' : '未启用' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="最后登录">
          {{ me?.lastLoginAt ? new Date(me.lastLoginAt).toLocaleString('zh-CN') : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="角色">
          <el-tag v-for="r in me?.roles ?? []" :key="r" size="small" class="tag">{{ r }}</el-tag>
          <span v-if="!me?.roles?.length" class="muted">—</span>
        </el-descriptions-item>
      </el-descriptions>
      <div class="actions">
        <el-button type="primary" @click="openPwd">修改密码</el-button>
      </div>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="head">
          <span>我的权限（{{ me?.permissions?.length ?? 0 }} 项）</span>
          <span class="hint">只读；如需变更请联系超级管理员在「管理员管理」中调整角色</span>
        </div>
      </template>
      <div class="perms">
        <el-tag v-for="p in me?.permissions ?? []" :key="p" size="small" type="info" class="tag">
          {{ p }}
        </el-tag>
        <el-empty v-if="!me?.permissions?.length" description="未分配任何权限" :image-size="60" />
      </div>
    </el-card>

    <el-dialog v-model="pwdVisible" title="修改密码" width="440px">
      <el-form label-width="90px">
        <el-form-item label="当前密码">
          <el-input v-model="pwdForm.current" type="password" show-password autocomplete="current-password" />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="pwdForm.next" type="password" show-password autocomplete="new-password" />
          <div class="hint">至少 12 位，需含大写、小写、数字、符号中的三类</div>
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="pwdForm.confirm" type="password" show-password autocomplete="new-password" />
        </el-form-item>
        <el-form-item v-if="me?.totpEnabled" label="动态验证码">
          <el-input
            v-model="pwdForm.totp"
            maxlength="6"
            placeholder="6 位数字"
            autocomplete="one-time-code"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitPwd">确认修改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.mb {
  margin-bottom: 16px;
}

.actions {
  margin-top: 16px;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.perms {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tag {
  margin-right: 6px;
  margin-bottom: 4px;
}

.hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.muted {
  color: var(--el-text-color-placeholder);
}
</style>
