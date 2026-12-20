import { workspaceRouteNames } from '@/router/routes/workspaceRoutes';
import { pdfComparisonFormat } from './documentFormats.js';
import { pdfComparisonToleranceOptions } from './pdfComparison.js';
import { validWorkbookPrintLayout, workbookPrintAreaError } from './workbookPrintOptions.js';

export const pdfComparisonLinkQuery = 'pagePair';
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const revision = /^[a-f0-9]{64}$/;
const archiveFormats = ['docx', 'xlsx', 'pptx'];

function validPrintRange(print) {
    const validSheets = typeof print?.revision === 'string' && revision.test(print.revision) && Array.isArray(print.sheets)
        && print.sheets.length > 0 && print.sheets.length <= 12
        && print.sheets.every(sheet => typeof sheet === 'string' && sheet.length > 0 && sheet.length <= 31)
        && new Set(print.sheets.map(sheet => sheet.toLowerCase())).size === print.sheets.length;
    if (!validSheets) return false;
    const ranges = print.ranges;
    const validRanges = ranges === undefined || (Array.isArray(ranges) && ranges.length === print.sheets.length
        && ranges.every(area => typeof area === 'string' && area.length <= 28 && !workbookPrintAreaError(area)));
    const layouts = print.layouts;
    const validLayouts = layouts === undefined || (Array.isArray(layouts) && layouts.length === print.sheets.length
        && layouts.every(validWorkbookPrintLayout));
    return validRanges && validLayouts;
}

function validRegion(region) {
    if (!region || !pdfComparisonToleranceOptions.some(option => option.value === region.tolerance)) return false;
    if (region.bodyOnly !== undefined && typeof region.bodyOnly !== 'boolean') return false;
    const { left, top, right, bottom } = region;
    return [left, top, right, bottom].every(value => Number.isInteger(value) && value >= 0 && value <= 20000)
        && left < right && top < bottom;
}

/** 地址只保留来源、页号、选定区域及必要的 Excel 打印范围。@author WangYunL */
export function readPdfComparisonLink(value) {
    if (typeof value !== 'string' || value.length > 2800) return null;
    try {
        const { version, ids, numbers, print, region, revisions } = JSON.parse(value);
        if (version !== 1 || !Array.isArray(ids) || ids.length !== 2
            || !ids.every(id => typeof id === 'string' && uuid.test(id))) return null;
        if (revisions !== undefined && (!Array.isArray(revisions) || revisions.length !== 2
            || !revisions.every(value => typeof value === 'string' && (!value || revision.test(value)))
            || !revisions.some(Boolean))) return null;
        if (ids[0] === ids[1] && (!revisions || revisions[0] === revisions[1])) return null;
        if (!Array.isArray(numbers) || numbers.length !== 2 || !numbers.some(Boolean)
            || !numbers.every(number => number === null || (Number.isInteger(number) && number >= 1 && number <= 200))) return null;
        if (print !== undefined && !validPrintRange(print)) return null;
        if (region !== undefined && (!numbers.every(Boolean) || !validRegion(region))) return null;
        return { ids, numbers, print, region, revisions };
    } catch {
        return null;
    }
}

/** 可以从工作台重新打开，接收方仍须通过文件列表和原预览接口的授权。@author WangYunL */
export function pdfComparisonAddress(router, comparison, pair, region) {
    const print = comparison.workbookPrintSource;
    const value = JSON.stringify({
        version: 1, ids: [comparison.original.id, comparison.revised.id], numbers: [pair.left, pair.right],
        revisions: comparison.original.revisionId || comparison.revised.revisionId
            ? [comparison.original.revisionId || '', comparison.revised.revisionId || ''] : undefined,
        print: print ? { revision: print.revision, sheets: print.sheets, ranges: print.ranges, layouts: print.layouts } : undefined, region
    });
    if (!readPdfComparisonLink(value)) return '';
    const target = router.resolve({ name: workspaceRouteNames.documents, query: { [pdfComparisonLinkQuery]: value } });
    return new URL(target.href, window.location.href).href;
}

/** 以授权文件的实际类型决定预览路径，链接本身不指定转换接口。@author WangYunL */
export function resolvePdfComparisonLink(target, original, revised) {
    const left = original?.fileType;
    const right = revised?.fileType;
    const mixed = pdfComparisonFormat(left, right);
    const presentation = left === 'pptx' && right === 'pptx';
    const excel = mixed === 'xlsx-pdf';
    if (!mixed && !presentation && !(left === 'pdf' && right === 'pdf')) return null;
    if (excel !== Boolean(target.print)) return null;
    if (target.revisions?.some((digest, index) => digest && !archiveFormats.includes(index === 0 ? left : right))) return null;
    const workbookPrintSource = excel ? {
        ...target.print, label: target.print.sheets.length === 1
            ? target.print.sheets[0] : `工作表（${target.print.sheets.length} 张）`
    } : undefined;
    return {
        original: target.revisions ? { ...original, revisionId: target.revisions[0] } : original,
        revised: target.revisions ? { ...revised, revisionId: target.revisions[1] } : revised,
        presentation, workbookPrintSource,
        mixedWord: mixed === 'docx-pdf', mixedPresentation: mixed === 'pptx-pdf',
        linkedPages: { left: target.numbers[0], right: target.numbers[1] }, linkedRegion: target.region
    };
}
