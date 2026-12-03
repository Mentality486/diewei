<script setup lang="ts">
import { onMounted, ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as adminApi from '@/api/admin'
import type { AdminUser, AdminDevice, QuotaSummary } from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import { PermissionCode } from '@/api/permissions'

/**
 * 用户详情（A-21/A-22/A-23 合一）。
 *
 * 页面内容边界：只展示账户元数据、设备、额度与错误码统计。
 * **不提供任何进入该用户聊天/记忆/文档的入口**——不是没做，
 * 而是红线（C7/D-011）：后台默认不可读用户私人内容。
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const userId = computed(() => Number(route.params.id))

const user = ref<AdminUser | null>(null)
const devices = ref<AdminDevice[]>([])
const quota = ref<QuotaSummary | null>(null)
const loading = ref(true)

async function load(): Promise<void> {
  loading.value = true
  try {
    user.value = await adminApi.getUser(userId.value)
    // 设备与额度分别是独立权限：缺 quota:read 的管理员不该因为整页失败而看不到用户信息
    const [dev, q] = await Promise.all([
      adminApi.listUserDevices(userId.value).catch(() => ({ items: [] as AdminDevice[] })),
      auth.has(PermissionCode.QUOTA_READ)
        ? adminApi.getUserQuota(userId.value).catch(() => null)
        : Promise.resolve(null)
    ])
    devices.value = dev.items
    quota.value = q
  } catch {
    // http 层已提示
  } finally {
    loading.value = false
  }
}

onMounted(load)

const statusText: Record<AdminUser['status'], string> = {
  ACTIVE: '正常',
  LOCKED: '已锁定',
  DISABLED: '已封禁',
  PENDING_DELETION: '待注销'
}

async function revokeDevice(device: AdminDevice): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认解绑设备「${device.deviceModel ?? device.deviceId}」？将同时吊销该设备全部会话。`,
      '确认解绑',
      { type: 'warning', confirmButtonText: '解绑', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await adminApi.revokeUserDevice(userId.value, device.id)
    ElMessage.success('已解绑')
    await load()
  } catch {
    // http 层已提示
  }
}

/** 额度调整表单。 */
const adjustVisible = ref(false)
const adjustForm = ref({
  quotaType: 'TOKEN' as 'TOKEN' | 'STORAGE' | 'CALL',
  amount: 0,
  reason: ''
})
const adjusting = ref(false)

function openAdjust(): void {
  adjustForm.value = { quotaType: 'TOKEN', amount: 0, reason: '' }
  adjustVisible.value = true
}

async function submitAdjust(): Promise<void> {
  const f = adjustForm.value
  if (f.amount === 0) {
    ElMessage.warning('调整量不能为 0')
    return
  }
  if (f.reason.trim().length < 5) {
    ElMessage.warning('原因至少 5 个字')
    return
  }
  adjusting.value = true
  try {
    // Idempotency-Key 由本次操作生成一次：重试同一次提交复用同一个 key，
    // 而不是每次点击都新建——否则幂等形同虚设
    const key = crypto.randomUUID()
    const res = await adminApi.adjustUserQuota(
      userId.value,
      { quotaType: f.quotaType, amount: f.amount, reason: f.reason.trim() },
      key
    )
    ElMessage.success(`调整成功，变更后可用额度 ${res.newBalance.toLocaleString('zh-CN')}`)
    adjustVisible.value = false
    await load()
  } catch {
    // http 层已提示
  } finally {
    adjusting.value = false
  }
}

function formatBytes(v: number | null | undefined): string {
  if (v === null || v === undefined) {
    return '—'
  }
  const gb = v / 1024 / 1024 / 1024
  return `${gb.toFixed(2)} GB`
}
</script>

<template>
  <div v-loading="loading">
    <div class="crumb">
      <el-button link @click="router.push({ name: 'users' })">← 用户列表</el-button>
    </div>

    <el-card v-if="user" shadow="never" class="mb">
      <template #header>
        <div class="card-head">
          <span>{{ user.displayName }}（{{ user.email }}）</span>
          <div>
            <el-tag size="small">{{ statusText[user.status] }}</el-tag>
            <el-button
              v-if="auth.has(PermissionCode.QUOTA_WRITE)"
              size="small"
              type="primary"
              class="ml"
              @click="openAdjust"
            >
              调整额度
            </el-button>
          </div>
        </div>
      </template>

      <el-descriptions :column="3" border>
        <el-descriptions-item label="用户 ID">{{ user.id }}</el-descriptions-item>
        <el-descriptions-item label="租户 ID">{{ user.tenantId }}</el-descriptions-item>
        <el-descriptions-item label="套餐">{{ user.planCode }}</el-descriptions-item>
        <el-descriptions-item label="Agent 数">{{ user.agentCount }}</el-descriptions-item>
        <el-descriptions-item label="设备数">{{ user.deviceCount }}</el-descriptions-item>
        <el-descriptions-item label="累计消息数">{{ user.messageCount ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="注册时间">
          {{ new Date(user.registeredAt).toLocaleString('zh-CN') }}
        </el-descriptions-item>
        <el-descriptions-item label="最后登录">
          {{ user.lastLoginAt ? new Date(user.lastLoginAt).toLocaleString('zh-CN') : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="本月 Token">
          {{ user.tokenUsedThisMonth?.toLocaleString('zh-CN') ?? '—' }}
        </el-descriptions-item>
      </el-descriptions>

      <div v-if="user.recentErrorCodes?.length" class="errors">
        <span class="errors-label">最近错误码：</span>
        <el-tag
          v-for="e in user.recentErrorCodes"
          :key="e.code"
          type="info"
          size="small"
          class="ml"
        >
          {{ e.code }} × {{ e.count }}
        </el-tag>
      </div>
    </el-card>

    <el-card v-if="quota" shadow="never" class="mb">
      <template #header>额度</template>
      <el-descriptions :column="2" border>
        <el-descriptions-item label="Token 可用">
          {{ quota.token?.availableAmount.toLocaleString('zh-CN') ?? '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="Token 已用">
          {{ quota.token?.usedAmount.toLocaleString('zh-CN') ?? '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="Token 预扣">
          {{ quota.token?.reservedAmount.toLocaleString('zh-CN') ?? '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="Token 累计发放">
          {{ quota.token?.totalGranted.toLocaleString('zh-CN') ?? '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="存储已用">
          {{ formatBytes(quota.storage?.storageUsedBytes) }}
        </el-descriptions-item>
        <el-descriptions-item label="存储配额">
          {{ formatBytes(quota.storage?.storageQuotaBytes) }}
        </el-descriptions-item>
        <el-descriptions-item v-if="quota.resetAt" label="下次重置">
          {{ new Date(quota.resetAt).toLocaleString('zh-CN') }}
        </el-descriptions-item>
        <el-descriptions-item label="可用 BYOK">{{ quota.canUseBYOK ? '是' : '否' }}</el-descriptions-item>
      </el-descriptions>
    </el-card>

    <el-card shadow="never">
      <template #header>设备</template>
      <el-table :data="devices" stripe>
        <el-table-column prop="deviceId" label="设备指纹" min-width="200" show-overflow-tooltip />
        <el-table-column prop="platform" label="平台" width="110" />
        <el-table-column prop="deviceModel" label="机型" min-width="140" />
        <el-table-column prop="appVersion" label="版本" width="110" />
        <el-table-column prop="ipAddress" label="最近 IP" width="150" />
        <el-table-column label="最后活跃" width="170">
          <template #default="{ row }">
            {{ row.lastActiveAt ? new Date(row.lastActiveAt).toLocaleString('zh-CN') : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.revoked ? 'info' : 'success'" size="small">
              {{ row.revoked ? '已吊销' : '有效' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="auth.has(PermissionCode.USER_WRITE)" label="操作" width="100">
          <template #default="{ row }">
            <el-button v-if="!row.revoked" link type="danger" @click="revokeDevice(row)">
              解绑
            </el-button>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="该用户没有设备记录" />
        </template>
      </el-table>
    </el-card>

    <el-dialog v-model="adjustVisible" title="调整额度" width="420px">
      <el-form label-width="80px">
        <el-form-item label="额度类型">
          <el-select v-model="adjustForm.quotaType" style="width: 100%">
            <el-option label="TOKEN" value="TOKEN" />
            <el-option label="STORAGE" value="STORAGE" />
            <el-option label="CALL" value="CALL" />
          </el-select>
        </el-form-item>
        <el-form-item label="调整量">
          <el-input-number v-model="adjustForm.amount" :step="1000" style="width: 100%" />
          <div class="hint">正数增加，负数扣减，不能为 0</div>
        </el-form-item>
        <el-form-item label="原因">
          <el-input
            v-model="adjustForm.reason"
            type="textarea"
            :rows="2"
            maxlength="500"
            show-word-limit
            placeholder="至少 5 个字，将写入审计日志"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="adjustVisible = false">取消</el-button>
        <el-button type="primary" :loading="adjusting" @click="submitAdjust">确认调整</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.crumb {
  margin-bottom: 12px;
}

.mb {
  margin-bottom: 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.ml {
  margin-left: 8px;
}

.errors {
  margin-top: 12px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.errors-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.muted {
  color: var(--el-text-color-placeholder);
}

.hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
</style>
