import { markComparisonTokens } from './comparisonTextRuns.js';

const segmenter = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter('zh', { granularity: 'word' }) : null;
const tokens = text => segmenter ? Array.from(segmenter.segment(text), item => item.segment) : Array.from(text);
const htmlLimit = 64 * 1024 * 1024;

/** 页面存在但没有文字层时保留另一侧原文，避免标成整页新增或删除。@author WangYunL */
export function comparePdfText(left, right, hasLeft, hasRight) {
    left = left || '';
    right = right || '';
    const unreadable = (hasLeft && !left) || (hasRight && !right);
    if (unreadable || left === right) {
        return { unreadable, left: [{ text: left, changed: false }], right: [{ text: right, changed: false }] };
    }
    return { unreadable: false, ...markComparisonTokens(tokens(left), tokens(right), '', 500000) };
}

function escapeHtml(text) {
    return String(text).replace(/[&<>"']/g, character => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    })[character]);
}

function textBlock(runs, text, exists, changeTag) {
    if (!text) return `<p>${exists ? '没有可提取的文字' : '无对应页'}</p>`;
    const markup = runs.map(run => run.changed
        ? `<${changeTag}>${escapeHtml(run.text)}</${changeTag}>` : escapeHtml(run.text)).join('');
    return `<div class="text">${markup}</div>`;
}

/** 生成自包含、静态的离线报告，文件名和文本只作为显示内容。@author WangYunL */
export async function buildPdfTextComparisonHtml({ groups, comparison, pageTexts, signal }) {
    const sections = [];
    const index = [];
    const encoder = new TextEncoder();
    let bytes = 0;
    for (const [position, { pair, number }] of groups.entries()) {
        if (position % 8 === 0) await new Promise(resolve => window.setTimeout(resolve, 0));
        signal.throwIfAborted();
        const label = pair.manual ? '手动页对' : `第 ${number} 组`;
        const id = 'group-' + (position + 1);
        const left = pageTexts.left[pair.left - 1] ?? '';
        const right = pageTexts.right[pair.right - 1] ?? '';
        const runs = comparePdfText(left, right, Boolean(pair.left), Boolean(pair.right));
        const notice = !left && !right ? '本组没有可提取的文字。' : runs.unreadable ? '一侧有页面但缺少可提取的文字，请核对画面。'
            : runs.coarse ? '改动跨度较大，按连续片段显示。' : left === right ? '本组提取的文字一致。' : '';
        const section = `<section id="${id}"><h2>${label}</h2>${notice ? `<p>${notice}</p>` : ''}
<div class="pair"><section><h3>原稿 · ${pair.left ? '第 ' + escapeHtml(pair.left) + ' 页' : '无对应页'}</h3>
${textBlock(runs.left, left, pair.left, 'del')}</section>
<section><h3>新版 · ${pair.right ? '第 ' + escapeHtml(pair.right) + ' 页' : '无对应页'}</h3>
${textBlock(runs.right, right, pair.right, 'ins')}</section></div></section>`;
        bytes += encoder.encode(section).byteLength;
        if (bytes > htmlLimit) throw new Error('文字对照报告超过 64 MiB，请缩小导出范围。');
        index.push(`<li><a href="#${id}">${label}</a></li>`);
        sections.push(section);
    }
    const header = `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
<title>页内文字对照</title><style>
body{margin:1.25rem auto;padding:0 1rem;max-width:72rem;font:16px/1.55 system-ui,sans-serif;color:#17212f}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:.75rem}
.pair>section{min-width:0;padding:.5rem .75rem;border:1px solid #cad2dc;border-radius:.4rem}
h3{margin:.1rem 0 .5rem;font-size:1rem}.text{white-space:pre-wrap;overflow-wrap:anywhere}
del{color:#8b1e2d;background:#fce7eb}ins{color:#146037;background:#e4f5e8}p{overflow-wrap:anywhere}
@media(max-width:600px){.pair{grid-template-columns:1fr}}
</style></head><body><main><h1>页内文字对照</h1>
<p>原稿 ${escapeHtml(comparison.original.name)} · 新版 ${escapeHtml(comparison.revised.name)}</p>
<p>使用 PDF 可提取的页内文字。扫描页和图像请核对画面对照。</p>
<nav aria-label="对照组目录"><ul>${index.join('')}</ul></nav>`;
    return new Blob([header, ...sections, '</main></body></html>'], { type: 'text/html;charset=utf-8' });
}
