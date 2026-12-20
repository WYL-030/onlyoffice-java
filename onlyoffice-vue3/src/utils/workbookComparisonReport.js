import { comparisonExportName, downloadComparisonBlob } from './comparisonExportFiles.js';
import { formatDate } from './format.js';
import { escapeHtml } from './reportHtmlText.js';

const reportStyles = `
    :root { font: 14px/1.55 "Microsoft YaHei", "PingFang SC", system-ui, sans-serif; color: #172b42; background: #f4f7fa; }
    *, *::before, *::after { box-sizing: border-box; }
    body { margin: 0; }
    main { width: min(100%, 1160px); margin: auto; padding: 28px 18px; }
    h1, h2, p, dl, dd { margin: 0; }
    h1 { font-size: clamp(24px, 4vw, 34px); }
    h2 { font-size: 18px; margin-bottom: 6px; }
    header { padding-bottom: 16px; border-bottom: 2px solid #315979; }
    header p { color: #486078; }
    section { margin-top: 18px; }
    .scope { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 10px; }
    dt { color: #415b75; }
    dd, th, td, a { overflow-wrap: anywhere; }
    nav { display: flex; flex-wrap: wrap; gap: 6px; }
    nav a { color: #164f7c; display: block; padding: 4px 8px; background: #fff; border: 1px solid #cad6e1; border-radius: 4px; }
    .sheet-count { color: #486078; }
    table { width: 100%; table-layout: fixed; border-collapse: collapse; background: #fff; }
    col.location { width: 24%; }
    thead { background: #e8f0f8; }
    th, td { padding: 8px; border: 1px solid #cbd9e6; text-align: start; vertical-align: top; }
    tbody th { background: #f9fbfd; font-weight: 600; }
    td { white-space: pre-wrap; }
    td.before { background: #fff7f5; }
    td.after { background: #f2faf5; }
    small { display: block; font-weight: 400; color: #435c73; }
    code { display: block; white-space: pre-wrap; color: #233f5a; }
    tr:target { outline: 2px solid #2a6088; outline-offset: -2px; }
    @media screen and (max-width: 540px) { th, td { padding: 5px; } main { padding: 16px 8px; } }
    @page { size: A4 landscape; margin: 12mm; }
    @media print {
        :root { background: #fff; font-size: 10pt; }
        main { width: auto; padding: 0; }
        header, tr { break-inside: avoid; }
        thead { display: table-header-group; }
    }`;

function scopeRows(entries) {
    return entries.map(([key, value]) => `<dt>${escapeHtml(key)}</dt><dd>${escapeHtml(value)}</dd>`).join('');
}

function sheetIndex(rows) {
    const groups = new Map();
    rows.forEach((row, index) => {
        if (groups.has(row.sheet)) groups.get(row.sheet).count++;
        else groups.set(row.sheet, { first: index + 1, count: 1 });
    });
    return [...groups].map(([name, group]) =>
        `<a href="#change-${group.first}">${escapeHtml(name)} <span class="sheet-count">（${group.count}）</span></a>`).join('');
}

function cell(side, css) {
    if (!side) return '<td>—</td>';
    const context = [side.sheet, side.address].filter(Boolean).join(' · ');
    const metadata = [
        context,
        side.type && '值类型：' + side.type,
        side.raw !== undefined && side.raw !== null && side.raw !== side.display ? '存储值：' + side.raw : '',
        side.numberFormat && '格式：' + side.numberFormat
    ].filter(Boolean).map(value => `<small>${escapeHtml(value)}</small>`).join('');
    return `<td class="${css}">${escapeHtml(side.display)}${metadata}${side.formula ? `<code>${escapeHtml(side.formula)}</code>` : ''}</td>`;
}

/** 保留当前清单顺序，工作表索引直达首处差异；离线文件无脚本和外部资源。@author WangYunL */
export function workbookComparisonReport({ original, revised, rows, total, criteria, generatedAt = new Date() }) {
    const list = rows.map((row, index) => {
        const metadata = [row.sheet, row.kind, row.recordKey,
            row.delta, row.percent].filter(Boolean).map(value => `<small>${escapeHtml(value)}</small>`).join('');
        return `<tr id="change-${index + 1}"><th scope="row"><a href="#change-${index + 1}">${index + 1}</a> · ${escapeHtml(row.location)}${metadata}</th>`
            + cell(row.before, 'before') + cell(row.after, 'after') + '</tr>';
    }).join('');
    return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
<title>Excel 差异报告</title><style>${reportStyles}</style></head>
<body><main><header><h1>Excel 差异报告</h1><p>报告时间 ${escapeHtml(formatDate(generatedAt))} · 当前范围 ${rows.length} / ${total} 处差异</p></header>
<section aria-labelledby="comparison-scope"><h2 id="comparison-scope">比较范围</h2>
<dl class="scope">${scopeRows([['原表', original], ['新版', revised], ...criteria])}</dl></section>
<section aria-labelledby="sheet-index"><h2 id="sheet-index">工作表索引</h2><nav aria-label="工作表索引">${sheetIndex(rows)}</nav></section>
<section aria-labelledby="change-detail"><h2 id="change-detail">差异明细</h2>
<table aria-label="Excel 两侧差异明细"><colgroup><col class="location"><col><col></colgroup>
<thead><tr><th scope="col">位置与类型</th><th scope="col">原表</th><th scope="col">新版</th></tr></thead>
<tbody>${list}</tbody></table></section></main></body></html>`;
}

/** 固定报告内容和文件名，预览与下载使用同一份 HTML。@author WangYunL */
export function prepareWorkbookComparisonReport(data, suffix = '-Excel差异报告.html') {
    return { html: workbookComparisonReport(data), name: comparisonExportName(data.revised, suffix) };
}

export function downloadWorkbookComparisonReport(data, suffix) {
    const artifact = prepareWorkbookComparisonReport(data, suffix);
    downloadComparisonBlob(new Blob([artifact.html], { type: 'text/html;charset=utf-8' }), artifact.name);
}
