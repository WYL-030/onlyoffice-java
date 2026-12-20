import { request } from '@/api/http.js';

export const recentWordComparisonsPath = 'onlyoffice/compare/recent';

/** 个人比较记录统一从现有服务查询，文件权限由原接口校验。@author WangYunL */
export async function loadRecentWordComparisons(signal) {
    const rows = await request(recentWordComparisonsPath, { signal });
    if (!Array.isArray(rows)) throw new Error('未取得有效的最近比较记录。');
    return rows;
}

/** 选稿仅能使用当前稿。行内入口优先保留用户指定的原稿方向。@author WangYunL */
export function recentWordComparisonChoices(rows, files, anchor) {
    const available = new Map(files.map(file => [file.id, file]));
    const choices = new Map();
    for (const row of rows) {
        if (row.originalRevisionId || row.revisedRevisionId || row.originalFileId === row.revisedFileId) continue;
        const left = available.get(row.originalFileId);
        const right = available.get(row.revisedFileId);
        if (!left || !right || (anchor && anchor !== left.id && anchor !== right.id)) continue;
        const original = anchor === right.id ? right : left;
        const revised = anchor === right.id ? left : right;
        const key = JSON.stringify([original.id, revised.id]);
        if (!choices.has(key)) choices.set(key, { key, original, revised, pinned: row.pinned === true, openedAt: row.openedAt });
    }
    return [...choices.values()];
}
