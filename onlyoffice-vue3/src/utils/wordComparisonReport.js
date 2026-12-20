import { comparisonChangeLabels, comparisonChangeOrdinals, comparisonOperation, comparisonOperationLabels, comparisonScopeLabels,
    comparisonScopeText, hasNumberChange } from './comparisonChanges.js';
import { comparisonExportName, downloadComparisonBlob } from './comparisonExportFiles.js';
import { comparisonSearchHitParts, comparisonSearchLabels, comparisonSummaryTerms } from './comparisonChangeSearch.js';
import { comparisonDeltaThreshold, comparisonDeltaUnitLabels, comparisonNumberDirectionLabel, comparisonNumberDirectionLabels } from './comparisonNumberDirection.js';
import { formatDate } from './format.js';
import { escapeHtml } from './reportHtmlText.js';

const reviewLabels = { pending: '未核对', reviewed: '已核对' };
const reportStyles = `
    :root { font: 15px/1.55 "Microsoft YaHei", "PingFang SC", system-ui, sans-serif; color: #172b42; background: #f4f7fa; }
    *, *::before, *::after { box-sizing: border-box; }
    body { margin: 0; }
    main { width: min(100%, 1080px); margin: auto; padding: 36px 24px; }
    h1, h2, h3, p, dl, dd, ol, ul { margin: 0; }
    h1 { font-size: clamp(26px, 4vw, 36px); line-height: 1.25; }
    h2 { font-size: 19px; margin: 26px 0 10px; }
    time, dt, .muted { color: #48607a; }
    .report-header { padding-bottom: 18px; border-bottom: 2px solid #244e73; }
    .report-header time { display: block; margin-top: 8px; font-size: 13px; }
    .pair { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); }
    .doc-pair { gap: 12px; margin-top: 20px; }
    .doc-pair > div, .change { border: 1px solid #cfdae6; border-radius: 8px; background: #fff; }
    .doc-pair > div { padding: 12px 14px; }
    .doc-pair dd { font-weight: 650; }
    .doc-pair dd, .summary dd, .change h3, .content dd { overflow-wrap: anywhere; }
    .summary { display: grid; grid-template-columns: max-content minmax(0,1fr); gap: 4px 16px; margin-top: 16px; }
    .types { display: flex; flex-wrap: wrap; gap: 6px 10px; list-style: none; padding: 0; margin-top: 14px; }
    .types a { display: block; padding: 2px 7px; border: 1px solid #c8d6e5; border-radius: 4px; background: #fff; }
    a { color: #194c80; }
    a:focus-visible { outline: 2px solid #194c80; outline-offset: 2px; }
    .changes { display: grid; gap: 10px; list-style: none; padding: 0; }
    .change:target { outline: 2px solid #305f94; outline-offset: 2px; }
    .change header { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 10px; padding: 10px 14px; }
    .change h3 { flex: 1 1 12rem; font-size: 15px; font-weight: 650; }
    .ordinal { font-variant-numeric: tabular-nums; }
    .status { font-size: 13px; }
    .status.done { color: #116044; }
    .content { border-top: 1px solid #e0e7ef; }
    .numbers { border-top: 1px solid #e0e7ef; padding: 5px 14px; overflow-wrap: anywhere; }
    .content > div { padding: 9px 14px 12px; }
    .content > div + div { border-inline-start: 1px solid #e0e7ef; }
    .content dt { font-size: 13px; }
    .content dd { margin-top: 3px; white-space: pre-wrap; }
    .note { padding: 8px 14px; border-top: 1px solid #e0e7ef; overflow-wrap: anywhere; }
    .note p { white-space: pre-wrap; }
    del { color: #93293c; }
    ins { color: #146247; }
    @media screen and (max-width: 560px) {
        main { padding: 18px 12px; }
        .pair { grid-template-columns: minmax(0,1fr); }
        .content > div + div { border-inline-start: 0; border-top: 1px solid #e0e7ef; }
    }
    /* 打印页边距中的标题与页码独立于正文，在支持页面边距盒的浏览器中重复显示。@author WangYunL */
    @page {
        size: A4;
        margin: 15mm 13mm;
        @top-left { content: "Word 差异核对报告"; color: #38516b; font: 9pt "Microsoft YaHei", sans-serif; }
        @top-right { content: "左侧 原稿 · 右侧 新版"; color: #38516b; font: 9pt "Microsoft YaHei", sans-serif; }
        @bottom-right { content: "第 " counter(page) " / " counter(pages) " 页"; color: #38516b; font: 9pt "Microsoft YaHei", sans-serif; }
    }
    @media print {
        :root { background: #fff; font-size: 10pt; }
        main { width: auto; padding: 0; }
        .report-header { break-inside: avoid; }
        h2, .change header, .content dt, .note strong { break-after: avoid; }
        .changes { display: block; }
        .change { break-inside: avoid; margin-block-end: 8px; border-radius: 0; }
        .content dd, .note p, .numbers { orphans: 2; widows: 2; }
        .note strong { display: block; }
        .types { display: none; }
        .ordinal { color: #172b42; text-decoration: none; }
    }`;


function changeContent(value, textTag) {
    if (!value) return '<span class="muted">无内容</span>';
    const content = escapeHtml(value);
    return textTag ? `<${textTag}>${content}</${textTag}>` : content;
}

/** 前后文沿用原位坐标，长段落的裁剪边界和单侧空缺保留在报告中。@author WangYunL */
function reportContext(side, tag) {
    if (!side) return '<span class="muted">此处没有对应段落</span>';
    const leading = (side.leadingClipped ? '…' : '') + escapeHtml(side.leading);
    const changed = side.changed ? changeContent(side.changed + (side.changedClipped ? '…' : ''), tag) : '';
    const trailing = escapeHtml(side.trailing) + (side.trailingClipped ? '…' : '');
    return leading + changed + trailing;
}

/** 追加实际命中片段，包括被常规前后文窗口裁掉的长差异。@author WangYunL */
function searchEvidence(hit, terms) {
    if (!hit) return '';
    const parts = comparisonSearchHitParts(hit, terms).map(part => part.marked ? `<mark>${escapeHtml(part.text)}</mark>` : escapeHtml(part.text));
    return `<p class="search-evidence"><strong>命中片段</strong> ${parts.join('')}</p>`;
}

function changeCard(item, ordinal, reviewed, note, context, hits, terms) {
    const number = 'change-' + ordinal;
    const done = reviewed?.has(item.id);
    const status = reviewed ? `<span class="status ${done ? 'done' : 'muted'}">${done ? '已核对' : '未核对'}</span>` : '';
    const text = item.type === 'text';
    const before = context ? reportContext(context.original, 'del') : changeContent(item.before, text ? 'del' : '');
    const after = context ? reportContext(context.revised, 'ins') : changeContent(item.after, text ? 'ins' : '');
    const delta = item.numberDelta ? ` · 变化量 ${escapeHtml(item.numberDelta)}` : '';
    const numbers = hasNumberChange(item) ? `<p class="numbers">数字 ${item.originalNumbers ? `<del>${escapeHtml(item.originalNumbers)}</del>` : '—'} → ${item.revisedNumbers ? `<ins>${escapeHtml(item.revisedNumbers)}</ins>` : '—'} · ${escapeHtml(comparisonNumberDirectionLabel(item))}${delta}</p>` : '';
    return `<li id="${number}" class="change">
    <header><a class="ordinal" href="#${number}" aria-label="原序号 ${ordinal}">#${ordinal}</a>
        <h3>${escapeHtml(comparisonChangeLabels[item.type] || item.type)} · ${escapeHtml(item.label)}</h3>
        <span class="muted">${comparisonOperationLabels[comparisonOperation(item)]} · ${escapeHtml(comparisonScopeText(item))}</span>${status}</header>${numbers}
    <dl class="pair content">
        <div><dt>原稿</dt><dd dir="auto">${before}${searchEvidence(hits?.original, terms)}</dd></div>
        <div><dt>新版</dt><dd dir="auto">${after}${searchEvidence(hits?.revised, terms)}</dd></div>
    </dl>${note ? `<div class="note"><strong>个人备注</strong><p dir="auto">${escapeHtml(note)}</p></div>` : ''}</li>`;
}

/** 各种核对报告使用同一组可读条件，保留范围和搜索方式。@author WangYunL */
export function describeWordComparisonFilters({ category, operation, scope, query = '', searchSide = 'summary', reviewState,
    chapterTitle, hideWhitespace, selectedOnly, numbersOnly, numberDirection, minimumDelta, deltaUnit }) {
    // 共享报告记录筛选口径即可，个人备注搜索词不写入文件。@author WangYunL
    const searchLabel = searchSide === 'notes' ? '按个人备注筛选'
        : query.trim() && `${searchSide === 'summary' ? '关键词' : comparisonSearchLabels[searchSide]}“${query.trim()}”`;
    const minimumLabel = numbersOnly && comparisonDeltaThreshold(minimumDelta)
        ? `变化量绝对值 ≥ ${minimumDelta}（${comparisonDeltaUnitLabels[deltaUnit]}）` : '';
    return [comparisonChangeLabels[category], comparisonOperationLabels[operation], comparisonScopeLabels[scope], searchLabel,
        reviewLabels[reviewState], chapterTitle && `章节“${chapterTitle}”`, hideWhitespace && '已隐藏纯空白差异',
        numbersOnly && (comparisonNumberDirectionLabels[numberDirection] || '仅数字改动'), minimumLabel, selectedOnly && '仅勾选项']
        .filter(Boolean).join(' · ');
}

/** 生成可脱离工作台阅读的报告，类型索引和条目锚点使用清单原序号。@author WangYunL */
export function wordComparisonReport({ items, comparison, allChanges = items, reviewed, notes, contexts, selectedOnly = false,
    category = 'all', operation = 'all', query = '', searchSide = 'summary', searchHits, scope = 'all', reviewState = 'all',
    hideWhitespace = false, chapterTitle, numbersOnly = false, numberDirection, minimumDelta, deltaUnit, generatedAt = new Date() }) {
    const ordinals = comparisonChangeOrdinals(allChanges);
    const types = new Map();
    const terms = ['both', 'original', 'revised'].includes(searchSide) ? comparisonSummaryTerms(query) : [];
    let reviewedCount = 0;
    const cards = items.map(item => {
        const ordinal = ordinals.get(item.id);
        if (!ordinal) throw new Error('这条差异的原序号不可用。');
        if (!types.has(item.type)) types.set(item.type, { ordinal, count: 0 });
        types.get(item.type).count++;
        if (reviewed?.has(item.id)) reviewedCount++;
        return changeCard(item, ordinal, reviewed, notes?.get(item.id)?.text, contexts?.get(item.id), searchHits?.get(item.id), terms);
    });
    const typeIndex = [...types].map(([key, type]) =>
        `<li><a href="#change-${type.ordinal}">${escapeHtml(comparisonChangeLabels[key] || key)}（${type.count}）</a></li>`).join('');
    const filters = describeWordComparisonFilters({ category, operation, scope, query, searchSide, reviewState, chapterTitle,
        hideWhitespace, selectedOnly, numbersOnly, numberDirection, minimumDelta, deltaUnit });
    const counts = reviewed ? `已核对 ${reviewedCount} 处，未核对 ${items.length - reviewedCount} 处` : '未取得核对状态';
    return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
<title>Word 差异核对报告</title><style>${reportStyles}</style></head>
<body><main>
<header class="report-header">
    <h1>Word 差异核对报告</h1>
    <time datetime="${generatedAt.toISOString()}">导出时间 ${escapeHtml(formatDate(generatedAt))}</time>
    <dl class="pair doc-pair">
        <div><dt>原稿文件</dt><dd dir="auto">${escapeHtml(comparison.originalName || '原稿')}</dd></div>
        <div><dt>新版文件</dt><dd dir="auto">${escapeHtml(comparison.revisedName || '新版')}</dd></div>
    </dl>
    <dl class="summary">
        <dt>报告范围</dt><dd>${items.length} / ${allChanges.length} 处 · ${escapeHtml(filters || '全部差异')}</dd>
        <dt>核对状态</dt><dd>${counts}</dd>
        ${contexts?.size ? '<dt>报告内容</dt><dd>含文字前后文</dd>' : ''}
    </dl>
    ${typeIndex ? `<nav aria-label="按差异类型定位"><ul class="types">${typeIndex}</ul></nav>` : ''}
</header>
<section aria-labelledby="changes-heading"><h2 id="changes-heading">差异条目</h2>
    ${cards.length ? `<ol class="changes" role="list">${cards.join('\n')}</ol>` : '<p class="muted">当前筛选没有匹配的差异。</p>'}
</section></main></body></html>`;
}

/** 预览与下载共用同一份 HTML、导出时间和文件名。@author WangYunL */
export function prepareWordComparisonReport(options) {
    const html = wordComparisonReport(options);
    const suffix = options.selectedOnly ? '-已选差异核对报告.html' : '-差异核对报告.html';
    const name = comparisonExportName(options.comparison.outputName || options.comparison.revisedName, suffix);
    return { html, name };
}

export function downloadWordComparisonReport({ html, name }) {
    downloadComparisonBlob(new Blob([html], { type: 'text/html;charset=utf-8' }), name);
}
