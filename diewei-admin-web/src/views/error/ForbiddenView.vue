<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { PermissionLabel } from '@/api/permissions'

/**
 * 403。
 *
 * 不做静默跳首页——那会让用户以为「点错了」。
 * 这里明确说出缺哪个权限码，并给出去找谁。
 */
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const missing = computed(() => {
  const raw = route.query.permission
  if (!raw) {
    return []
  }
  return (Array.isArray(raw) ? raw : [raw]).map((p) => ({
    code: String(p),
    label: PermissionLabel[String(p)] ?? String(p)
  }))
})

const attemptedPath = computed(() => String(route.query.from ?? route.query.path ?? ''))
</script>

<template>
  <div class="wrap">
    <el-result icon="warning" title="403 无访问权限" :sub-title="`当前账号（${auth.me?.username ?? '未知'}）无权访问该页面`">
      <template #extra>
        <div class="detail">
          <div v-if="missing.length" class="line">
            <span class="label">缺少权限：</span>
            <el-tag v-for="m in missing" :key="m.code" type="danger" size="small" class="tag">
              {{ m.label }}（{{ m.code }}）
            </el-tag>
          </div>
          <div v-if="attemptedPath" class="line">
            <span class="label">尝试访问：</span>
            <code>{{ attemptedPath }}</code>
          </div>
          <div class="line muted">如需开通，请联系超级管理员在「管理员管理」中调整你的角色。</div>
        </div>
        <div class="buttons">
          <el-button type="primary" @click="router.push('/')">返回总览</el-button>
          <el-button @click="router.back()">返回上一页</el-button>
        </div>
      </template>
    </el-result>
  </div>
</template>

<style scoped>
.wrap {
  padding: 48px 16px;
}

.detail {
  margin-bottom: 20px;
  font-size: 13px;
  line-height: 2;
}

.line {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 6px;
}

.label {
  color: var(--el-text-color-secondary);
}

.tag {
  margin-right: 4px;
}

.muted {
  color: var(--el-text-color-placeholder);
}

.buttons {
  display: flex;
  justify-content: center;
  gap: 12px;
}
</style>
