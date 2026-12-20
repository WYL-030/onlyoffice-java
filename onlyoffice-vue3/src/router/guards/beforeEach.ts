import NProgress from 'nprogress'
import type { Router } from 'vue-router'
import { workspaceRouteNames } from '../routes/workspaceRoutes'

/** 工作台只注册公开页面入口，文档和报告权限继续由 Java API 校验。@author WangYunL */
export function setupBeforeEachGuard(router: Router): void {
  router.beforeEach((to) => {
    if (to.meta.workspacePublic !== true) {
      return { name: workspaceRouteNames.documents, replace: true }
    }
    NProgress.start()
    return true
  })
}
