<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getAuditLog } from '@/api/audit'
import type { AuditLogDetail } from '@/api/audit'
import { formatDateTime } from '@/utils/format'

/** A-111 审计日志详情。`detail` 由后端按白名单裁剪，前端原样 JSON 展示。 */
const route = useRoute()
const router = useRouter()
const loading = ref(false)
const errorMessage = ref('')
const detail = ref<AuditLogDetail | null>(null)

async function load(): Promise<void> {
  const id = Number(route.params.id)
  if (!Number.isInteger(id) || id <= 0) {
    errorMessage.value = '无效的审计日志 ID'
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    detail.value = await getAuditLog(id)
  } catch (e) {
    errorMessage.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="page">
    <el-page-header content="审计日志详情" @back="router.push({ name: 'audit' })" class="back" />

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" class="err" />

    <el-card v-loading="loading" shadow="never">
      <template v-if="detail">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="日志 ID">{{ detail.log.id }}</el-descriptions-item>
          <el-descriptions-item label="结果">{{ detail.log.result }}</el-descriptions-item>
          <el-descriptions-item label="主体类型">{{ detail.log.actorType }}</el-descriptions-item>
          <el-descriptions-item label="主体">{{ detail.log.actorName ?? detail.log.actorId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="动作">{{ detail.log.action }}</el-descriptions-item>
          <el-descriptions-item label="资源">{{ detail.log.resourceType ?? '—' }} / {{ detail.log.resourceId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="IP">{{ detail.log.ipAddress ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="请求 ID">{{ detail.log.requestId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="时间">{{ formatDateTime(detail.log.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="原因">{{ detail.log.reason ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="User-Agent" :span="2">{{ detail.userAgent ?? '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4>结构化明细（后端白名单裁剪后）</h4>
        <pre class="json">{{ detail.detail ? JSON.stringify(detail.detail, null, 2) : '（无）' }}</pre>
      </template>
      <el-empty v-else description="暂无数据" />
    </el-card>
  </div>
</template>

<style scoped>
.back {
  margin-bottom: 12px;
}
.err {
  margin-bottom: 12px;
}
h4 {
  margin: 16px 0 8px;
}
.json {
  background: #f5f7fa;
  border-radius: 4px;
  padding: 12px;
  font-family: monospace;
  font-size: 12px;
  max-height: 420px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
