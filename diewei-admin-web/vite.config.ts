import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5173,
    proxy: {
      // 开发态把 /api 转到本地后端，避免后端开 CORS。
      // 生产态由 Nginx 在同一域名下反代，前端代码里始终用相对路径 /api/v1。
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true
      }
    }
  },
  build: {
    outDir: 'dist',
    // 生产不生成 sourcemap：后台代码含权限判定逻辑，映射文件会暴露接口结构
    sourcemap: false,
    // Element Plus 全量表 948KB（gzip 306KB）。这是刻意接受的成本：
    // 后台是内部系统、用户数有限、首屏后可长期缓存，按需引入要换掉
    // app.use(ElementPlus) 并给每个组件补 import，收益不抵复杂度。
    // 阈值设 1000 是为了让这条已知项不再每次构建都刷警告——
    // 常驻警告会训练人忽略真警告。
    chunkSizeWarningLimit: 1000,
    rollupOptions: {
      output: {
        /**
         * 手动分包。
         *
         * 不分包时 Element Plus 全量引入会把首屏 js 顶到 1.1MB（gzip 379KB）。
         * 这里按「变更频率」切：vue 生态与 element-plus 都是长期不变的，
         * 单独成块可让业务代码更新时用户不必重下 300KB 的框架。
         */
        manualChunks: {
          vue: ['vue', 'vue-router', 'pinia'],
          'element-plus': ['element-plus']
        }
      }
    }
  }
})
