import { request } from '@/api/http.js';
import { encodeComparisonCsv } from './comparisonExportFiles.js';
import { compactPdfPageRange } from './pdfPageRanges.js';
import { comparisonGroupLabel, pdfComparisonLabels, pdfReviewExportLabel } from './pdfComparisonReport.js';

/** 读取比较开始时的 PDF 字节，只提取选中源页及其实际顺序。@author WangYunL */
async function extractPages(side, pages, readSource, preserveNavigation, signal) {
    const bytes = await readSource(side);
    signal.throwIfAborted();
    const body = new FormData();
    body.append('pdf', new Blob([bytes], { type: 'application/pdf' }), side + '.pdf');
    body.append('range', compactPdfPageRange(pages, true));
    body.append('preserveNavigation', String(preserveNavigation));
    body.append('preservePageLabels', String(preserveNavigation));
    return request('documents/pdf-pages/extract-temporary', { method: 'POST', body, binary: true, signal });
}

/** 缺页只在对应侧留空，CSV 保存源物理页码和提取后的页码。@author WangYunL */
export async function collectPdfComparisonSourceFiles({ groups, comparison, readSource, preserveNavigation, reviewedIds, reviewNotes, signal }) {
    const left = [];
    const right = [];
    const rows = [['原对照组', '原稿源页码', '原稿附件页码', '新版源页码', '新版附件页码', '状态', '原稿文件', '新版文件']];
    if (reviewedIds) rows[0].push('个人核对状态');
    if (reviewNotes) rows[0].push('个人核对备注');
    for (const group of groups) {
        const { pair } = group;
        const row = [
            comparisonGroupLabel(group),
            pair.left, pair.left ? left.push(pair.left) : '',
            pair.right, pair.right ? right.push(pair.right) : '',
            pdfComparisonLabels[pair.state], comparison.original.name, comparison.revised.name
        ];
        if (reviewedIds) row.push(pdfReviewExportLabel(pair, reviewedIds));
        if (reviewNotes) row.push(reviewNotes.get(pair.id) || '');
        rows.push(row);
    }
    const files = [];
    // 服务端临时提取共用一个配额，逐侧请求。@author WangYunL
    if (left.length) files.push({ name: '原稿源页.pdf', blob: await extractPages('left', left, readSource, preserveNavigation, signal) });
    if (right.length) files.push({ name: '新版源页.pdf', blob: await extractPages('right', right, readSource, preserveNavigation, signal) });
    files.push({ name: '页对映射.csv', blob: new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' }) });
    return files;
}
