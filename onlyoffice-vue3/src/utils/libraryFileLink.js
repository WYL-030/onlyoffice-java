import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { textPreviewEncodings } from './textPreviewDecoding.js';

/** 内部文件链接仅携带文档标识，取件权限由接收方的会话校验。@author WangYunL */
export function readLibraryFileLink(value) {
    return typeof value === 'string' && /^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i.test(value)
        ? value.toLowerCase() : null;
}

/** 文本链接使用原文行号及实际解码设置。@author WangYunL */
export function readLibraryTextLocation(row, encoding) {
    if (typeof row !== 'string' || !/^[1-9]\d{0,6}$/u.test(row) || Number(row) > 1048577
        || !textPreviewEncodings.some(([value]) => value !== 'auto' && value === encoding)) return null;
    return { textLine: Number(row), encoding };
}

export function libraryFileAddress(router, fileId, location) {
    const query = { fileView: fileId };
    if (location) {
        query.textLine = String(location.textLine);
        query.textEncoding = location.encoding;
    }
    const target = router.resolve({ name: workspaceRouteNames.documents, query });
    return new URL(target.href, window.location.href).href;
}
