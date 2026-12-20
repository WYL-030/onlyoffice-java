import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from './comparisonExportFiles.js';
import { comparePdfOutlines } from './pdfOutlineComparison.js';
import { comparePdfLinks } from './pdfLinkComparison.js';
import { comparePdfDocumentMetadata } from './pdfDocumentMetadata.js';
import { comparePdfAttachments } from './pdfAttachmentComparison.js';
import { comparePdfForms } from './pdfFormComparison.js';
import { comparePdfComments } from './pdfCommentComparison.js';
import { comparePdfPageLayouts } from './pdfPageLayoutComparison.js';
import { comparePdfInitialView } from './pdfInitialViewComparison.js';
import { comparePdfPrintPreferences } from './pdfPrintPreferencesComparison.js';

// 顺序与专项菜单一致，逐项读取控制同时占用的解析资源。@author WangYunL
const checks = [
    { key: 'outline', label: '目录', read: comparePdfOutlines },
    { key: 'links', label: '链接', read: comparePdfLinks },
    { key: 'metadata', label: '文档属性', read: comparePdfDocumentMetadata },
    { key: 'initial-view', label: '打开方式', read: comparePdfInitialView },
    { key: 'print-preferences', label: '打印首选项', read: comparePdfPrintPreferences },
    { key: 'attachments', label: '附件', read: comparePdfAttachments },
    { key: 'form', label: '表单字段', read: comparePdfForms },
    { key: 'comments', label: '批注', read: comparePdfComments },
    { key: 'layout', label: '页面版式', read: comparePdfPageLayouts }
];

export function initialPdfInspectionRows() {
    return checks.map(({ key, label }) => ({ key, label, state: '未检查' }));
}

export function summarizePdfInspection(result) {
    if (result === undefined) return { state: '读取失败' };
    if (result.restricted) return { state: '权限受限' };
    const counts = { added: 0, removed: 0, modified: 0, uncertain: 0 };
    for (const row of result.rows || result) {
        if (row.status === '新增') counts.added++;
        if (row.status === '删除') counts.removed++;
        if (['修改', '内容修改', '位置或说明修改'].includes(row.status)) counts.modified++;
        if (row.status === '待核对' || row.uncertain) counts.uncertain++;
    }
    return { state: result.partial ? '部分完成' : '已完成', ...counts };
}

/** 汇总按原明细口径计数，保留每项失败和权限状态。@author WangYunL */
export async function inspectPdfPair(documents, pagePairs, signal, publish) {
    for (const { key, label, read } of checks) {
        signal.throwIfAborted();
        publish({ key, label, state: '检查中' });
        try {
            const result = await read(documents, pagePairs, signal, () => {});
            signal.throwIfAborted();
            publish({ key, label, ...summarizePdfInspection(result) }, result);
        } catch {
            signal.throwIfAborted();
            publish({ key, label, state: '读取失败' });
        }
    }
}

/** CSV 只包含汇总计数和检查状态，沿用工作台的 CSV 公式转义。@author WangYunL */
export function pdfInspectionSummaryCsv(files, rows) {
    const [original, revised] = files;
    const cells = [['原稿', '新版', '检查项', '结果状态', '新增', '删除', '修改', '待核对']];
    for (const row of rows) {
        cells.push([original.name, revised.name, row.label, row.state, row.added, row.removed, row.modified, row.uncertain]);
    }
    return new Blob([encodeComparisonCsv(cells)], { type: 'text/csv;charset=utf-8' });
}

export function downloadPdfInspectionSummary(files, rows) {
    downloadComparisonBlob(pdfInspectionSummaryCsv(files, rows), comparisonExportName(files[1].name, '-PDF专项检查汇总.csv'));
}
