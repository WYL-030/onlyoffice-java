import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';

/** 解析文件库中的物理页链接，只接受文档标识和正整数页码。@author WangYunL */
export function readPdfPageLink(value) {
    if (typeof value !== 'string' || value.length > 47) return null;
    const match = /^([a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}):([1-9]\d{0,9})$/i.exec(value);
    return match ? { fileId: match[1].toLowerCase(), page: Number(match[2]) } : null;
}

/** 使用工作台路由地址，接收方通过自己的会话完成原有读取校验。@author WangYunL */
export function pdfPageAddress(router, fileId, page) {
    const target = router.resolve({ name: workspaceRouteNames.documents, query: { pdfPage: `${fileId}:${page}` } });
    return new URL(target.href, window.location.href).href;
}
