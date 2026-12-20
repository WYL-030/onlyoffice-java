import { defineComponent } from 'vue'
import type { RouteRecordRaw } from 'vue-router'
import { HOME_PAGE_PATH, workspaceMenuRoutes, workspaceRouteNames } from './workspaceRoutes'

/** 独立编辑窗口由工作台挂载编辑器，路由位置只承载窗口标记。@author WangYunL */
const WorkspaceOfficeWindow = defineComponent({
  name: 'WorkspaceOfficeWindow',
  render: () => null
})

/** 正向保留业务页面、独立编辑窗口及默认入口。@author WangYunL */
export const staticRoutes: RouteRecordRaw[] = [
  { path: '/', redirect: HOME_PAGE_PATH },
  ...workspaceMenuRoutes,
  {
    path: '/office-window',
    name: workspaceRouteNames.popup,
    component: WorkspaceOfficeWindow,
    meta: { title: '在线文档', isHide: true, isHideTab: true, workspacePublic: true }
  },
  { path: '/:pathMatch(.*)*', redirect: HOME_PAGE_PATH }
]
