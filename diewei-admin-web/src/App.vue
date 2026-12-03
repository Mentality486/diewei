<script setup lang="ts">
/**
 * 根组件。
 *
 * 只做一件事：挂路由出口。全局状态（登录态、主题）都在各自的 store 里，
 * 不往这里堆——根组件一旦有逻辑，出问题时的排查面会覆盖整个应用。
 */
</script>

<template>
  <router-view />
</template>
