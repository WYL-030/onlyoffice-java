import { request } from '@/api/http.js';
import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { differenceLinkQuery } from './comparisonDifferenceLink.js';

const fileId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const digest = /^[0-9a-f]{64}$/;
const page = /^[1-9][0-9]{0,7}$/;

/** 标记稿和原文链接分别编码视图，原文旧链接无需改写。@author WangYunL */
export function parseWordComparisonPageLink(value) {
    if (typeof value !== 'string' || value.length > 360) return null;
    const fields = value.split('.');
    if (fields.length !== 8 || !['p1', 'p2'].includes(fields[0])) return null;
    const [format, originalFileId, revisedFileId, originalRevisionId, revisedRevisionId, original, revised, fingerprint] = fields;
    if (![originalFileId, revisedFileId].every(id => fileId.test(id))
        || ![originalRevisionId, revisedRevisionId].every(id => !id || digest.test(id))
        || (originalFileId === revisedFileId && originalRevisionId === revisedRevisionId)
        || !page.test(original) || !page.test(revised) || !digest.test(fingerprint)) return null;
    return { originalFileId, revisedFileId, originalRevisionId, revisedRevisionId,
        wordPageLink: { originalPage: Number(original), revisedPage: Number(revised), fingerprint, view: format === 'p2' ? 'marked' : 'originals' } };
}

export function wordComparisonPageAddress(router, snapshot, pages, fingerprint) {
    const value = [pages.view === 'marked' ? 'p2' : 'p1', snapshot.originalFileId, snapshot.revisedFileId, snapshot.originalRevisionId || '',
        snapshot.revisedRevisionId || '', pages.originalPage, pages.revisedPage, fingerprint].join('.');
    if (!parseWordComparisonPageLink(value)) throw new Error('未能生成有效的 Word 页对链接。');
    const target = router.resolve({ name: workspaceRouteNames.documents, query: { [differenceLinkQuery]: value } });
    return new URL(target.href, window.location.href).href;
}

export function wordComparisonPageFingerprint(snapshot, { originalPage, revisedPage, view }, signal) {
    return request('onlyoffice/compare/page-link', { method: 'POST', json: { ...snapshot, originalPage, revisedPage, view }, signal });
}
