import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/global.css'
import App from './App.vue'
import router from './router'
import { useAuthStore } from './stores/auth'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)
// 语言包固定中文：后台使用者是内部运营，不做多语言
app.use(ElementPlus, { locale: zhCn })

// 把「会话失效」接到路由跳转上。必须在此处（router 就绪之后）绑定，
// 否则 http 层一拿到 401 就调 router，而那时 router 还没装到 app 上
const auth = useAuthStore(pinia)
auth.bindSessionExpiry(() => {
  const current = router.currentRoute.value
  if (current.name === 'login') {
    return
  }
  void router.replace({ name: 'login', query: { redirect: current.fullPath } })
})

app.mount('#app')
