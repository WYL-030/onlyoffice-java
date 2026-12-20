import ElementPlus from 'element-plus'
import { createApp } from 'vue'
import language from '@/locales'
import { initRouter, router } from '@/router'
import { initStore } from '@/store'
import '@styles/core/tailwind.css'
import '@styles/index.scss'
import 'nprogress/nprogress.css'
import '@/assets/styles/base.css'
import '@/assets/styles/workspace.css'
import '@/assets/styles/editor.css'
import App from './App.vue'

/** 初始化 Art Design Pro 状态、国际化和路由后，再挂载独立工作台。@author WangYunL */
const app = createApp(App)
initStore(app)
app.use(language)
app.use(ElementPlus)
initRouter(app)
void router.isReady().then(() => app.mount('#app'))
