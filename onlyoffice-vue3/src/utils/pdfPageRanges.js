export const pdfPageRangeLimit = 400;

/** 将页码输入校验为有向页段，展开前可先检查输出额度。@author WangYunL */
export function readPdfPageRanges(range, maximum, allowInterval = false) {
    let count = 0;
    const ordered = [];
    for (const piece of range.split(/[,，]/)) {
        const match = piece.trim().match(/^([1-9][0-9]{0,6})(?:\s*-\s*([1-9][0-9]{0,6})(?:\s*\/\s*([1-9][0-9]{0,6}))?)?$/);
        if (!match || (match[3] && !allowInterval)) {
            return { count: 0, error: allowInterval ? '请输入页码或范围，例如 1-3,5 或 1-9/2。' : '请输入页码或范围，例如 1-3,5。' };
        }
        const start = Number(match[1]);
        const end = Number(match[2] || start);
        if (Math.max(start, end) > maximum) return { count: 0, error: `页码应在 1 至 ${maximum} 之间。` };
        const interval = Number(match[3] || 1);
        const distance = Math.abs(end - start);
        if (distance % interval) return { count: 0, error: '页码终点须能按指定间隔从起点到达。' };
        count += distance / interval + 1;
        ordered.push({ start, end, interval });
    }
    return { count, ordered };
}

/** 将已经校验且在页数额度内的页段转成有序页号，保留倒序和重复。@author WangYunL */
export function expandPdfPageRanges(ordered) {
    const pages = [];
    for (const { start, end, interval = 1 } of ordered) {
        const step = start <= end ? interval : -interval;
        for (let page = start; page !== end + step; page += step) pages.push(page);
    }
    return pages;
}

/** PDF 副本允许指定间隔范围，同一源页只计为一次处理。@author WangYunL */
export function planPdfCopyPages(scope, range, samplePage, pageCount) {
    if (scope === 'all') return { value: 'all', count: pageCount };
    if (scope === 'current') return { value: String(samplePage), count: 1 };
    const result = readPdfPageRanges(range, pageCount, true);
    if (result.error) return { error: result.error };
    if (result.count > 300) return { error: '指定范围最多选择 300 页。' };
    return { value: range, count: new Set(expandPdfPageRanges(result.ordered)).size };
}

/** 同向页段可以是连续页，也可以用斜线附上固定间隔。@author WangYunL */
export function formatPdfPageSegment(first, last, interval) {
    if (first === last) return String(first);
    return `${first}-${last}${interval > 1 ? '/' + interval : ''}`;
}

/** 按物理页码选定整份文档的同类页，按输出方向计算各批起止页。@author WangYunL */
export function planPdfExtractionPreset(pages, mode, descending, limit) {
    const first = mode === 'even' ? 2 : 1;
    const step = mode === 'all' ? 1 : 2;
    const count = pages < first ? 0 : Math.floor((pages - first) / step) + 1;
    const batchCount = Math.ceil(count / limit);
    const start = descending ? first + step * (count - 1) : first;
    const increment = descending ? -step : step;
    return {
        count, batchCount,
        range(index) {
            if (!Number.isInteger(index) || index < 0 || index >= batchCount) return '';
            const offset = index * limit;
            const length = Math.min(limit, count - offset);
            const batchStart = start + offset * increment;
            return formatPdfPageSegment(batchStart, batchStart + (length - 1) * increment, step);
        }
    };
}

/** 只压缩有序、等距且各不相同的页，重复页仍保留。@author WangYunL */
export function compactPdfPageRange(pages, allowInterval = false) {
    const parts = [];
    for (let index = 0; index < pages.length;) {
        const first = pages[index];
        const step = pages[index + 1] - first;
        const interval = Math.abs(step);
        let end = index;
        if (interval === 1 || (allowInterval && interval > 1 && pages[index + 2] - pages[index + 1] === step)) {
            while (end + 1 < pages.length && pages[end + 1] - pages[end] === step) end++;
        }
        parts.push(formatPdfPageSegment(first, pages[end], interval));
        index = end + 1;
    }
    return parts.join(',');
}

/** 按物理起始页确定归属，分组仍遵守待输出页的顺序，而非目录顺序。@author WangYunL */
export function splitPdfPagesByChapters(chapters, pages, depth) {
    const starts = new Map();
    for (const chapter of chapters) {
        if (chapter.depth > depth) continue;
        const existing = starts.get(chapter.first);
        if (!existing || chapter.depth < existing.depth) starts.set(chapter.first, chapter);
    }
    if (!starts.has(1)) starts.set(1, { first: 1, title: '封面及前置页' });
    const boundaries = [...starts.values()].sort((left, right) => left.first - right.first);
    const groups = [];
    for (const page of pages) {
        const chapter = boundaries.findLast(boundary => boundary.first <= page);
        const previous = groups.at(-1);
        if (previous?.chapter === chapter) {
            previous.pages.push(page);
        } else {
            groups.push({ chapter, pages: [page] });
        }
    }
    return groups.map(group => ({
        title: group.chapter.title,
        range: compactPdfPageRange(group.pages, true),
        count: group.pages.length
    }));
}
