import { findingTypes } from './presentationInspection.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';

/** 剪贴板和 CSV 共用当前工作台的绝对地址，兼容子路径部署。@author WangYunL */
export function presentationIssueAddress(router, fileId, revision, number, item, includeHidden) {
    if (!revision) return '';
    const query = presentationIssueQuery(fileId, revision, number, item, includeHidden);
    if (!query) return '';
    const target = router.resolve({ name: workspaceRouteNames.documents, query });
    return new URL(target.href, window.location.href).href;
}

/** 定位链接只保留原稿摘要和位置键，权限仍由原检查接口校验。@author WangYunL */
export function presentationIssueQuery(fileId, revision, number, item, includeHidden) {
    const value = JSON.stringify({ fileId, revision, number, code: item.code, path: item.path, includeHidden });
    return readPresentationIssueQuery(value) ? { pptxIssue: value } : null;
}

export function readPresentationIssueQuery(value) {
    if (typeof value !== 'string' || value.length > 1400) return null;
    try {
        const { fileId, revision, number, code, path, includeHidden } = JSON.parse(value);
        if (typeof fileId !== 'string' || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(fileId)
            || typeof revision !== 'string' || !/^[0-9a-f]{64}$/.test(revision)
            || !Number.isInteger(number) || number < 1 || number > 160
            || typeof code !== 'string' || !Object.hasOwn(findingTypes, code)
            || typeof path !== 'string' || !/^[A-Za-z0-9./:@_-]{0,1024}$/.test(path)
            || typeof includeHidden !== 'boolean') return null;
        return { fileId, revision, number, includeHidden, item: { code, path } };
    } catch {
        return null;
    }
}
