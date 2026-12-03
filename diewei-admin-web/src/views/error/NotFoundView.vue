<script setup lang="ts">
import { useRoute, useRouter } from 'vue-router'

/**
 * 404。
 *
 * 后台是内部系统，路径错误通常是链接过期或手工输入——
 * 不猜测意图、不做重定向，只给出返回入口。
 */
const route = useRoute()
const router = useRouter()

const attemptedPath = String(route.query.path ?? route.fullPath)
</script>

<template>
  <div class="wrap">
    <el-result icon="info" title="404 页面不存在" sub-title="链接可能已过期，或该页面尚未开放">
      <template #extra>
        <div class="detail">
          <div class="line">
            <span class="label">请求路径：</span>
            <code>{{ attemptedPath }}</code>
          </div>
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

.buttons {
  display: flex;
  justify-content: center;
  gap: 12px;
}
</style>
