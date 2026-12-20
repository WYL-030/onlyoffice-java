import NProgress from 'nprogress'
import type { Router } from 'vue-router'

/** 每次导航后收起进度条，使用当前页面名称更新标题。@author WangYunL */
export function setupAfterEachGuard(router: Router): void {
  router.afterEach((to, _from, failure) => {
    NProgress.done()
    if (failure) return
    const title = to.meta.title
    document.title = typeof title === 'string' ? `${title} - 文档工作台` : '文档工作台'
  })
  router.onError(() => NProgress.done())
}
