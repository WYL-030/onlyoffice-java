import { encode, request } from '@/api/http.js';
import { pdfOutlinePage } from './pdfPreviewViewer.js';

/** 选稿预览与正式比较共用同一个工作簿渲染请求。@author WangYunL */
export function fetchWorkbookComparisonPrintPdf(file, print, signal) {
    const { revision, sheets, ranges, layouts } = print;
    const multiple = sheets.length > 1;
    const overrides = ranges || layouts ? sheets.flatMap((sheet, index) => {
        const range = ranges?.[index];
        const layout = layouts?.[index];
        return range || layout ? [{ sheet, ...layout, range: range || undefined }] : [];
    }) : undefined;
    const body = multiple ? { revision, sheets, overrides }
        : { revision, sheet: sheets[0], ...layouts?.[0], range: ranges?.[0] || undefined };
    const archiveQuery = file.revisionId ? `?revisionId=${encode(file.revisionId)}` : '';
    return request(`documents/${encode(file.id)}/workbook-print/${multiple ? 'batch-preview' : 'preview'}${archiveQuery}`, {
        method: 'POST', json: body, binary: true, signal
    });
}

/** 从实际打印快照的书签确定页段，目录无效时保留原有页码导航。@author WangYunL */
export async function readWorkbookPrintSheetRanges(pdf, sheets) {
    if (!sheets?.length) return [];
    if (sheets.length === 1) return [{ name: sheets[0], first: 1, last: pdf.numPages }];
    try {
        const outline = await pdf.getOutline();
        if (outline?.length !== sheets.length || outline.some((item, index) => item.title !== sheets[index])) return [];
        const starts = await Promise.all(outline.map(item => pdfOutlinePage(pdf, item.dest)));
        if (starts[0] !== 1 || starts.some((page, index) => !page || (index > 0 && page <= starts[index - 1]))) return [];
        return sheets.map((name, index) => ({
            name, first: starts[index], last: index + 1 < starts.length ? starts[index + 1] - 1 : pdf.numPages
        }));
    } catch {
        return [];
    }
}
