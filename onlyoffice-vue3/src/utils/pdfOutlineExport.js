import { encodeComparisonCsv } from './comparisonExportFiles.js';

/** 目录按前序存储，当前分支包含根条目及其后连续的更深层级。@author WangYunL */
export function selectPdfOutlineBranch(entries, id) {
    const first = entries.findIndex(entry => entry.id === id);
    if (first < 0) return [];
    const depth = entries[first].depth;
    let end = first + 1;
    while (end < entries.length && entries[end].depth > depth) end++;
    return entries.slice(first, end);
}

/** 选中部分章节时重新编号，保证 CSV 中的父序号只指向导出的实际条目。@author WangYunL */
export function pdfOutlineExportRows(entries, pages, pageLabels) {
    const numbers = new Map(entries.map((entry, index) => [entry.id, index + 1]));
    const firstLevel = entries[0]?.depth ?? 0;
    return entries.map(entry => {
        const page = pages.get(entry.id);
        return {
            number: numbers.get(entry.id), parent: numbers.get(entry.parent), level: entry.depth - firstLevel + 1,
            title: entry.title, page, label: page ? pageLabels[page - 1] : undefined,
            status: page ? '内部页' : entry.dest ? '无法解析' : '分组标题'
        };
    });
}

export function encodePdfOutlineCsv(rows) {
    const headings = ['序号', '父章节序号', '层级', '标题', '物理页码', '页码标签', '目标状态'];
    return encodeComparisonCsv([headings, ...rows.map(row => [row.number, row.parent, row.level, row.title, row.page, row.label, row.status])]);
}

/** 用纯文字条目表示层级和落点，转义标题中的 Markdown 或 HTML 标记。@author WangYunL */
export function encodePdfOutlineMarkdown(rows) {
    const text = rows.map(row => {
        const title = markdownText(row.title) || '未命名章节';
        const label = row.label === '' ? '空标签' : markdownText(row.label);
        const target = row.page ? `第 ${row.page} 页` + (label && label !== String(row.page) ? `（标签 ${label}）` : '') : row.status;
        return `${'  '.repeat(row.level - 1)}- ${title} · ${target}`;
    });
    return ['# PDF 目录', '', ...text, ''].join('\n');
}

function markdownText(value) {
    return (value ?? '').replace(/\s+/gu, ' ').trim().replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
        .replace(/[\\`*_[\]{}!()#|~]/gu, '\\$&')
        .replace(/^([-+])(?=\s|$)/u, '\\$1')
        .replace(/^(\d+)\.(?=\s|$)/u, '$1\\.');
}
