import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { normalizeWorkbookRecordSettings } from './workbookRecordPreset.js';
import { normalizeWorkbookSheetPairs } from './workbookSheetPairPreset.js';

export const workbookComparisonLinkQuery = 'workbookDifference';
const fileId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const revisionId = /^[0-9a-f]{64}$/;

function boundedText(value, limit) { return typeof value === 'string' && value.length > 0 && value.length <= limit; }

/** 链接只携带文件、版本、清单索引及重建匹配所需的设置，不包含单元格值。@author WangYunL */
export function parseWorkbookComparisonLink(value) {
    if (typeof value !== 'string' || value.length > 14000) return null;
    try {
        const { version, ids, revision, revisions, index, sheetId, kind, records, sheetPairs, selectedSheetsOnly } = JSON.parse(value);
        if (version !== 1 || !Array.isArray(ids) || ids.length !== 2
            || !ids.every(id => typeof id === 'string' && fileId.test(id))
            || typeof revision !== 'string' || !revisionId.test(revision)
            || !Number.isInteger(index) || index < 0 || index >= 12000
            || !Number.isSafeInteger(sheetId) || sheetId < 0
            || !boundedText(kind, 48) || !/^[a-z-]+$/.test(kind)) return null;
        const sources = revisions === undefined ? ['', ''] : revisions;
        if (!Array.isArray(sources) || sources.length !== 2
            || !sources.every(source => typeof source === 'string' && (!source || revisionId.test(source)))) return null;
        const settings = records === undefined ? undefined : normalizeWorkbookRecordSettings(records);
        const pairing = sheetPairs === undefined ? undefined : normalizeWorkbookSheetPairs(sheetPairs);
        if (settings === null || pairing === null || (settings && pairing)
            || (selectedSheetsOnly !== undefined && typeof selectedSheetsOnly !== 'boolean')
            || (selectedSheetsOnly && !pairing?.length)) return null;
        if (ids[0] === ids[1] && sources[0] === sources[1] && (!selectedSheetsOnly
            || pairing.some(pair => pair.original.toLowerCase() === pair.revised.toLowerCase()))) return null;
        return { ids, revisions: sources, revision, index, sheetId, kind, records: settings, sheetPairs: pairing, selectedSheetsOnly };
    } catch {
        return null;
    }
}

export function workbookComparisonAddress(router, comparison, result, row, records, sheetPairs, selectedSheetsOnly) {
    const index = result?.changes.indexOf(row) ?? -1;
    const value = JSON.stringify({
        version: 1, ids: [comparison.originalFileId, comparison.revisedFileId],
        revisions: comparison.originalRevisionId || comparison.revisedRevisionId
            ? [comparison.originalRevisionId || '', comparison.revisedRevisionId || ''] : undefined,
        revision: result?.revision, index, sheetId: row?.sheetId, kind: row?.kind, records: records || undefined,
        sheetPairs: sheetPairs?.length ? sheetPairs : undefined, selectedSheetsOnly: selectedSheetsOnly || undefined
    });
    if (!parseWorkbookComparisonLink(value)) return '';
    const target = router.resolve({ name: workspaceRouteNames.documents, query: { [workbookComparisonLinkQuery]: value } });
    return new URL(target.href, window.location.href).href;
}
