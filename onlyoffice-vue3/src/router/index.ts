import type { App } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'
import NProgress from 'nprogress'
import { setupAfterEachGuard } from './guards/afterEach'
import { setupBeforeEachGuard } from './guards/beforeEach'
import { staticRoutes } from './routes/staticRoutes'

export { HOME_PAGE_PATH } from './routes/workspaceRoutes'

/** 沿用 Art Design Pro 的 Hash 路由，适配 Java 静态资源和原工作台链接。@author WangYunL */
export const router = createRouter({
  history: createWebHashHistory(),
  routes: staticRoutes
})

export function initRouter(app: App): void {
  NProgress.configure({ showSpinner: false })
  setupBeforeEachGuard(router)
  setupAfterEachGuard(router)
  app.use(router)
}
