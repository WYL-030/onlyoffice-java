import type { RouteRecordRaw } from 'vue-router'

/** 唯一的工作台菜单和页面路由清单。@author WangYunL */
export const workspaceRouteNames = {
  documents: 'WorkspaceDocuments',
  conversions: 'WorkspaceConversions',
  templates: 'WorkspaceDocumentTemplates',
  shares: 'WorkspaceDocumentShares',
  pdfPages: 'WorkspacePdfPages',
  forms: 'WorkspacePdfForms',
  // 保留历史标识用于识别已缓存的报告标签，工作台不再注册这两个页面。@author WangYunL 2026-12-20
  reports: 'WorkspaceReports',
  printing: 'WorkspacePrinting',
  systemSettings: 'WorkspaceSystemSettings',
  ocrSettings: 'WorkspaceOcrSettings',
  popup: 'WorkspaceOfficeWindow'
} as const

export const HOME_PAGE_PATH = '/documents'

export const workspaceMenuRoutes = [
  {
    path: HOME_PAGE_PATH,
    name: workspaceRouteNames.documents,
    component: () => import('@/views/document/index.vue'),
    meta: { title: '文档库', icon: 'ri:file-list-3-line', workspacePublic: true }
  },
  {
    path: '/document-conversions',
    name: workspaceRouteNames.conversions,
    component: () => import('@/views/document-conversions/index.vue'),
    meta: { title: '格式转换', icon: 'ri:repeat-line', workspacePublic: true }
  },
  {
    path: '/document-templates',
    name: workspaceRouteNames.templates,
    component: () => import('@/views/document-templates/index.vue'),
    meta: { title: '我的模板', icon: 'ri:file-copy-2-line', workspacePublic: true }
  },
  {
    path: '/document-shares',
    name: workspaceRouteNames.shares,
    component: () => import('@/views/document-shares/index.vue'),
    meta: { title: '文档分享', icon: 'ri:share-line', workspacePublic: true }
  },
  {
    path: '/pdf-pages',
    name: workspaceRouteNames.pdfPages,
    component: () => import('@/views/pdf-pages/index.vue'),
    meta: { title: 'PDF 页面整理', icon: 'ri:pages-line', workspacePublic: true }
  },
  {
    path: '/pdf-forms',
    name: workspaceRouteNames.forms,
    component: () => import('@/views/pdf-forms/index.vue'),
    meta: { title: 'PDF 表单', icon: 'ri:survey-line', workspacePublic: true }
  },
  // 系统设置作为可扩展的菜单分组，旧入口跳转到 OCR 配置。@author WangYunL
  {
    path: '/system-settings',
    name: workspaceRouteNames.systemSettings,
    redirect: { name: workspaceRouteNames.ocrSettings },
    meta: { title: '系统设置', icon: 'ri:settings-3-line', workspacePublic: true },
    children: [
      {
        path: '/system-settings/ocr',
        name: workspaceRouteNames.ocrSettings,
        component: () => import('@/views/system-settings/ocr.vue'),
        meta: { title: 'OCR 配置', icon: 'ri:scan-2-line', workspacePublic: true }
      }
    ]
  }
] satisfies RouteRecordRaw[]
