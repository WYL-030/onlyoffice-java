/** 清单使用同一组搜索范围，其中个人备注在浏览器内筛选。@author WangYunL */
export const comparisonSearchLabels = { summary: '清单摘要', both: '两侧改动', original: '原稿改动', revised: '新版改动', notes: '个人备注' };

/** 只转换全角 ASCII 字符及全角空格，保留原文本高亮索引。@author WangYunL */
export const normalizeComparisonSearchWidth = value => value.replace(/[\u3000\uFF01-\uFF5E]/gu, character =>
    character === '\u3000' ? ' ' : String.fromCharCode(character.charCodeAt(0) - 0xFEE0));

/** 摘要支持空格分词，双引号括住的内容按词组查找。@author WangYunL */
export function comparisonSummaryTerms(query) {
    const normalized = normalizeComparisonSearchWidth(query);
    const words = [...normalized.matchAll(/"([^"]+)"|(\S+)/gu)].map(match => (match[1] ?? match[2]).trim().toLocaleLowerCase());
    return [...new Set(words.filter(Boolean))];
}

/** 当大小写折叠扩大字符时，把偏移还原到原始字符边界。@author WangYunL */
function sourceOffset(text, target, atEnd) {
    let folded = 0;
    let offset = 0;
    for (const char of text) {
        const next = folded + char.toLocaleLowerCase().length;
        if (target === folded) return offset;
        if (target < next) return atEnd ? offset + char.length : offset;
        offset += char.length;
        folded = next;
    }
    return offset;
}

/** 多个命中折回原字符位置，备注摘录可只采集每个关键词的首处。@author WangYunL */
function keywordRanges(text, terms, firstOnly = false) {
    const folded = normalizeComparisonSearchWidth(text).toLocaleLowerCase();
    const ranges = [];
    for (const term of terms) {
        for (let start = folded.indexOf(term); start >= 0; start = folded.indexOf(term, start + term.length)) {
            const end = start + term.length;
            ranges.push(folded.length === text.length ? [start, end]
                : [sourceOffset(text, start, false), sourceOffset(text, end, true)]);
            if (firstOnly) break;
        }
    }
    return ranges;
}

function mergeRanges(ranges) {
    ranges.sort(([a], [b]) => a - b);
    const merged = [];
    for (const [start, end] of ranges) {
        const previous = merged.at(-1);
        if (previous && start <= previous[1]) previous[1] = Math.max(previous[1], end);
        else merged.push([start, end]);
    }
    return merged;
}

/** 备注很长时保留每个词附近的原文，避免第二个关键词被首个窗口裁掉。@author WangYunL */
export function comparisonNoteExcerpt(value, terms) {
    const text = String(value ?? '');
    if (text.length <= 150) return text;
    const context = terms.length === 1 ? 70 : 28;
    const windows = mergeRanges(keywordRanges(text, terms, true).map(([start, end]) =>
        [Math.max(0, start - context), Math.min(text.length, end + context)]));
    if (!windows.length) windows.push([0, 150]);
    const lowSurrogate = index => (text.charCodeAt(index) & 0xfc00) === 0xdc00;
    const excerpt = windows.map(([start, end]) =>
        text.slice(lowSurrogate(start) ? start - 1 : start, lowSurrogate(end) ? end + 1 : end)).join('…');
    return (windows[0][0] > 0 ? '…' : '') + excerpt + (windows.at(-1)[1] < text.length ? '…' : '');
}

/** 首处命中可沿用后端已校验的字符区间。@author WangYunL */
function multipleKeywordParts(text, terms, primary = []) {
    const ranges = [...primary, ...keywordRanges(text, terms)];
    if (!ranges.length) return [{ text }];
    const parts = [];
    let offset = 0;
    for (const [start, end] of mergeRanges(ranges)) {
        parts.push({ text: text.slice(offset, start) }, { text: text.slice(start, end), marked: true });
        offset = end;
    }
    parts.push({ text: text.slice(offset) });
    return parts;
}

export function comparisonSummaryParts(value, terms) {
    return multipleKeywordParts(String(value ?? ''), terms);
}

/** 保留裁剪提示与服务端首处命中，并标出同一片段内的其他关键词。@author WangYunL */
function windowParts(hit, terms) {
    const text = String(hit.text ?? '');
    const hasPrimary = Number.isInteger(hit.start) && Number.isInteger(hit.end)
        && hit.start >= 0 && hit.end > hit.start && hit.end <= text.length;
    const parts = multipleKeywordParts(text, terms, hasPrimary ? [[hit.start, hit.end]] : []);
    if (hit.clippedBefore) parts[0].text = '…' + parts[0].text;
    if (hit.clippedAfter) parts.at(-1).text += '…';
    return parts;
}

/** 片段逐个保留原有省略号，分散命中用分隔符区分。@author WangYunL */
export function comparisonSearchHitParts(hit, terms) {
    return [hit, ...(hit.additionalWindows || [])].flatMap((window, index) =>
        index === 0 ? windowParts(window, terms) : [{ text: ' · ' }, ...windowParts(window, terms)]);
}

/** 命中按原文输出为文本片段，可在页面和离线报告安全地标出首处。@author WangYunL */
export function comparisonKeywordParts(value, query, hit) {
    const text = hit?.text ?? String(value ?? '');
    let start = hit?.start ?? -1;
    let end = hit?.end ?? -1;
    const keyword = query.trim().toLocaleLowerCase();
    if (!hit && keyword) {
        const folded = text.toLocaleLowerCase();
        start = folded.indexOf(keyword);
        if (start >= 0) {
            end = start + keyword.length;
            if (folded.length !== text.length) {
                end = sourceOffset(text, end, true);
                start = sourceOffset(text, start, false);
            }
        }
    }
    if (start < 0 || end <= start || end > text.length) return [{ text }];
    return [
        { text: (hit?.clippedBefore ? '…' : '') + text.slice(0, start) },
        { text: text.slice(start, end), marked: true },
        { text: text.slice(end) + (hit?.clippedAfter ? '…' : '') }
    ];
}

export function comparisonHitText(hit) {
    if (!hit) return '';
    return comparisonSearchHitParts(hit, []).map(part => part.text).join('');
}
