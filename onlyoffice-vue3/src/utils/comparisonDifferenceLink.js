import { request } from '@/api/http.js';

export const differenceLinkQuery = 'wordDiff';
const fileId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const digest = /^[0-9a-f]{64}$/;
const changeKey = /^[A-Za-z0-9_-]{1,80}$/;

/** 链接只保存有序的文件或归档引用及差异指纹，快照凭据由访问者重新申请。@author WangYunL */
export function parseDifferenceLink(value) {
    if (typeof value !== 'string' || value.length > 360) return null;
    const fields = value.split('.');
    if (fields.length !== 7 || fields[0] !== 'v1') return null;
    const [, originalFileId, revisedFileId, originalRevisionId, revisedRevisionId, changeId, fingerprint] = fields;
    if (![originalFileId, revisedFileId].every(id => fileId.test(id))) return null;
    if (![originalRevisionId, revisedRevisionId].every(id => !id || digest.test(id))) return null;
    if (originalFileId === revisedFileId && originalRevisionId === revisedRevisionId) return null;
    if (!changeKey.test(changeId) || !digest.test(fingerprint)) return null;
    return { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, differenceLink: { changeId, fingerprint } };
}

export function differenceLinkValue(snapshot, changeId, fingerprint) {
    const value = ['v1', snapshot.originalFileId, snapshot.revisedFileId, snapshot.originalRevisionId || '',
        snapshot.revisedRevisionId || '', changeId, fingerprint].join('.');
    if (!parseDifferenceLink(value)) throw new Error('未能生成有效的差异链接。');
    return value;
}

/** 两侧都必须是明确的归档摘要，打开链接时按分享时的方向重新授权。@author WangYunL */
export function parseWordVersionLink(value) {
    if (typeof value !== 'string' || value.length > 240) return null;
    const fields = value.split('.');
    if (fields.length !== 5 || fields[0] !== 'h1') return null;
    const [, originalFileId, originalRevisionId, revisedFileId, revisedRevisionId] = fields;
    if (![originalFileId, revisedFileId].every(id => fileId.test(id))) return null;
    if (![originalRevisionId, revisedRevisionId].every(id => digest.test(id)) || originalRevisionId === revisedRevisionId) return null;
    return { originalFileId, originalRevisionId, revisedFileId, revisedRevisionId, wordVersionLink: true };
}

/** 时间线的分享格式复用现有的只读比较路由。@author WangYunL */
export function wordVersionLinkValue({ original, revised }) {
    const value = ['h1', original.fileId, original.digest, revised.fileId, revised.digest].join('.');
    if (!parseWordVersionLink(value)) throw new Error('未能生成有效的版本对比链接。');
    return value;
}

/** 统一识别链接启动的会话，生成配置前需取得工作台身份。@author WangYunL */
export function isLinkedWordComparison(comparison) {
    return Boolean(comparison?.differenceLink || comparison?.wordPageLink || comparison?.wordVersionLink);
}

export function checkDifferenceTarget(snapshot, target, signal) {
    return request('onlyoffice/compare/difference-link', { method: 'POST', json: { ...snapshot, ...target }, signal });
}
