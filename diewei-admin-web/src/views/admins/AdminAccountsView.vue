<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createAdmin, listAdmins, listRoles, resetAdminPassword, updateAdmin } from '@/api/rbac'
import type { AdminAccount, AdminUpdateRequest, Role } from '@/api/rbac'
import { formatDateTime } from '@/utils/format'

/** A-100 管理员账号。新建走邮件下发口令（未接 SMTP 时 2014）；重置口令在响应里返回一次性口令。 */
const loading = ref(false)
const errorMessage = ref('')
const items = ref<AdminAccount[]>([])
const total = ref(0)
const roles = ref<Role[]>([])
const query = reactive({ page: 1, size: 20 })

const dialogVisible = ref(false)
const saving = ref(false)
const editing = ref<AdminAccount | null>(null)
const form = reactive<{
  username: string
  displayName: string
  email: string
  roleCodes: string[]
  sendInvite: boolean
  status: 'ACTIVE' | 'DISABLED'
  reason: string
}>({
  username: '',
  displayName: '',
  email: '',
  roleCodes: [],
  sendInvite: true,
  status: 'ACTIVE',
  reason: ''
})

/** 重置口令后展示一次性口令。 */
const pwdDialogVisible = ref(false)
const pwdResult = ref<{ username: string; initialPassword: string } | null>(null)

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await listAdmins({ ...query })
    items.value = res.items
    total.value = res.total
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadRoles(): Promise<void> {
  try {
    const res = await listRoles({ page: 1, size: 100 })
    roles.value = res.items
  } catch {
    roles.value = []
  }
}

function openCreate(): void {
  editing.value = null
  form.username = ''
  form.displayName = ''
  form.email = ''
  form.roleCodes = []
  form.sendInvite = true
  form.status = 'ACTIVE'
  form.reason = ''
  dialogVisible.value = true
}

function openEdit(row: AdminAccount): void {
  editing.value = row
  form.username = row.username
  form.displayName = row.displayName
  form.email = row.email ?? ''
  form.roleCodes = [...row.roles]
  form.sendInvite = false
  form.status = row.status === 'DISABLED' ? 'DISABLED' : 'ACTIVE'
  form.reason = ''
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  if (editing.value) {
    if (form.reason.trim().length < 5) {
      ElMessage.warning('原因至少 5 个字')
      return
    }
    const body: AdminUpdateRequest = {
      displayName: form.displayName,
      roleCodes: form.roleCodes,
      status: form.status,
      reason: form.reason.trim()
    }
    saving.value = true
    try {
      await updateAdmin(editing.value.id, body)
      ElMessage.success('已更新')
      dialogVisible.value = false
      load()
    } catch (e) {
      ElMessage.error(e instanceof Error ? e.message : '更新失败')
    } finally {
      saving.value = false
    }
    return
  }
  saving.value = true
  try {
    await createAdmin({
      username: form.username,
      displayName: form.displayName,
      email: form.email,
      roleCodes: form.roleCodes,
      sendInvite: form.sendInvite
    })
    ElMessage.success('已创建')
    dialogVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : '创建失败')
  } finally {
    saving.value = false
  }
}

async function onResetPassword(row: AdminAccount): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt(
      `将为管理员「${row.username}」重置初始口令，并吊销其全部会话。请填写原因（至少 5 字）：`,
      '确认重置口令',
      {
        confirmButtonText: '确认重置',
        cancelButtonText: '取消',
        inputValidator: (v: string) => (v.trim().length >= 5 ? true : '原因至少 5 个字')
      }
    )
    const res = await resetAdminPassword(row.id, { reason: value.trim() })
    pwdResult.value = res
    pwdDialogVisible.value = true
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e instanceof Error ? e.message : '重置失败')
    }
  }
}

onMounted(() => {
  load()
  loadRoles()
})
</script>

<template>
  <div class="page">
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item>
          <el-button type="primary" @click="load">刷新</el-button>
          <el-button type="success" @click="openCreate">新建管理员</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card shadow="never">
      <el-table v-loading="loading" :data="items" stripe>
        <template #empty>
          <el-empty description="暂无管理员" />
        </template>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="username" label="登录名" min-width="140" />
        <el-table-column prop="displayName" label="显示名" min-width="140" />
        <el-table-column prop="email" label="邮箱" min-width="200">
          <template #default="{ row }">{{ row.email ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="角色" min-width="200">
          <template #default="{ row }">
            <el-tag v-for="r in row.roles" :key="r" type="info" class="tag">{{ r }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="双重验证" width="100">
          <template #default="{ row }">{{ row.totpEnabled ? '已启用' : '未启用' }}</template>
        </el-table-column>
        <el-table-column label="最后登录" min-width="160">
          <template #default="{ row }">{{ formatDateTime(row.lastLoginAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="warning" @click="onResetPassword(row)">重置口令</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="query.page"
        :page-size="query.size"
        :page-sizes="[20, 50, 100]"
        @current-change="(p: number) => { query.page = p; load() }"
        @size-change="(s: number) => { query.size = s; query.page = 1; load() }"
      />
    </el-card>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑管理员' : '新建管理员'" width="520px">
      <el-form label-width="110px">
        <el-form-item label="登录名">
          <el-input v-model="form.username" :disabled="!!editing" placeholder="4~64 位字母数字下划线" />
        </el-form-item>
        <el-form-item label="显示名">
          <el-input v-model="form.displayName" placeholder="中文名" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="form.email" :disabled="!!editing" placeholder="用于接收邀请" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleCodes" multiple placeholder="至少一个" style="width: 100%">
            <el-option v-for="r in roles" :key="r.code" :label="`${r.name} (${r.code})`" :value="r.code" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="editing" label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="启用 ACTIVE" value="ACTIVE" />
            <el-option label="停用 DISABLED" value="DISABLED" />
          </el-select>
        </el-form-item>
        <el-form-item v-else label="邮件邀请">
          <el-switch v-model="form.sendInvite" />
          <span class="hint">未接入 SMTP 时会报 2014，可关掉后建号再重置口令</span>
        </el-form-item>
        <el-form-item v-if="editing" label="原因">
          <el-input v-model="form.reason" type="textarea" :rows="2" placeholder="修改原因（至少 5 字，计入审计）" />
        </el-form-item>
        <el-alert
          v-if="!editing"
          type="info"
          :closable="false"
          show-icon
          title="初始口令不在此处返回。若邮件通道未接入（报 2014），请改用列表里的「重置口令」获取一次性口令。"
        />
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="pwdDialogVisible" title="一次性初始口令" width="480px" @closed="pwdResult = null">
      <el-alert type="warning" :closable="false" show-icon title="请立即通过安全渠道转交，关闭后无法再次查看。" />
      <el-descriptions v-if="pwdResult" :column="1" border class="pwd">
        <el-descriptions-item label="登录名">{{ pwdResult.username }}</el-descriptions-item>
        <el-descriptions-item label="初始口令">
          <span class="pwd-text">{{ pwdResult.initialPassword }}</span>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button type="primary" @click="pwdDialogVisible = false">我已记录</el-button>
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
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.tag {
  margin: 2px 4px 2px 0;
}
.hint {
  margin-left: 12px;
  color: #909399;
  font-size: 12px;
}
.pwd {
  margin-top: 12px;
}
.pwd-text {
  font-family: monospace;
  font-size: 15px;
  letter-spacing: 1px;
}
</style>
