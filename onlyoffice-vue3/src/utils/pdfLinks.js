import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from './comparisonExportFiles.js';
import { pdfOutlinePage } from './pdfPreviewViewer.js';

export const pdfLinkLabels = {
    internal: '文档内链接', broken: '内部目标无法定位', external: '外部链接', unknown: '其它或未识别的动作'
};

const maxLinks = 2000;

/** 只读取同一 PDF 快照中的链接注释，外部动作不执行也不传出地址。@author WangYunL */
export async function scanPdfLinks(pdf, signal, progress, { detailed = false } = {}) {
    const items = [];
    const namedPages = new Map();
    let skipped = 0;
    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        let links = [];
        try {
            const page = await pdf.getPage(number);
            signal.throwIfAborted();
            links = await page.getAnnotations({ intent: 'display' });
        } catch {
            signal.throwIfAborted();
            skipped++;
        }
        signal.throwIfAborted();
        for (const annotation of links) {
            if (annotation.subtype !== 'Link') continue;
            if (items.length === maxLinks) return { items, skipped, truncated: true };
            const target = await linkTarget(pdf, annotation, namedPages, detailed);
            signal.throwIfAborted();
            items.push({ ...target, ordinal: items.length + 1, page: number, rect: annotation.rect });
        }
        progress(number);
    }
    return { items, skipped, truncated: false };
}

async function linkTarget(pdf, annotation, namedPages, detailed) {
    if (annotation.url || annotation.unsafeUrl || annotation.attachment) {
        // 单文件清单及其 CSV 继续只显示外链类别，双文件对照单独读取地址文本。@author WangYunL
        return detailed ? { type: 'external', address: annotation.unsafeUrl || annotation.url } : { type: 'external' };
    }
    const destination = annotation.dest;
    if (destination == null) return { type: 'unknown' };
    if (namedPages.has(destination)) return namedPages.get(destination);
    let resolved = destination;
    if (detailed && typeof destination === 'string') {
        resolved = await pdf.getDestination(destination).catch(() => null);
    }
    const page = await pdfOutlinePage(pdf, resolved).catch(() => null);
    const target = page ? { type: 'internal', targetPage: page } : { type: 'broken' };
    if (detailed && page && Array.isArray(resolved)) {
        const mode = resolved[1]?.name;
        if (mode) target.view = [mode, ...resolved.slice(2)];
    }
    if (typeof destination === 'string') namedPages.set(destination, target);
    return target;
}

/** 保留原有物理页列，有自定义页码标签时在表尾追加标签。@author WangYunL */
export function downloadPdfLinks(items, fileName, pageLabels = []) {
    const rows = [['序号', '来源页', '链接类型', '目标页']];
    const hasLabels = pageLabels.length > 0;
    if (hasLabels) rows[0].push('来源页码标签', '目标页码标签');
    for (const item of items) {
        const row = [item.ordinal, item.page, pdfLinkLabels[item.type], item.targetPage ?? ''];
        if (hasLabels) row.push(pageLabels[item.page - 1] || '', pageLabels[item.targetPage - 1] || '');
        rows.push(row);
    }
    const blob = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(fileName, '-链接检查.csv'));
}
