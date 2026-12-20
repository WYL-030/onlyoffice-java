import { wordTextMetrics } from './wordTextMetrics.js';

/** 读取双栏大纲的双向书签，供选章与全章清单使用同一配对规则。@author WangYunL */
export function indexWordChapterPairs(outline) {
    const revisedBookmarks = new Map();
    outline.revised.forEach((heading, index) => {
        if (heading.revisedBookmark) revisedBookmarks.set(heading.revisedBookmark, index + 1);
    });
    const original = new Map();
    const revised = new Map();
    outline.original.forEach((heading, index) => {
        const peer = revisedBookmarks.get(heading.revisedBookmark);
        if (!heading.originalBookmark || !peer || revised.has(peer) ||
            outline.revised[peer - 1].originalBookmark !== heading.originalBookmark) return;
        original.set(index + 1, peer);
        revised.set(peer, index + 1);
    });
    return { original, revised };
}

export const wordChapterPairLabels = { paired: '已配对', original: '仅原稿', revised: '仅新版' };

/** 原稿按标题顺序列出；新版独有章节按新版顺序补在末尾。@author WangYunL */
export function wordChapterStatisticsEntries(data, pairs) {
    const entries = data.originalChapters.map(original => {
        const peer = pairs.original.get(original.number);
        const revised = peer ? data.revisedChapters[peer - 1] : undefined;
        return { original, revised, status: revised ? 'paired' : 'original' };
    });
    for (const revised of data.revisedChapters) {
        if (!pairs.revised.has(revised.number)) entries.push({ revised, status: 'revised' });
    }
    return entries;
}

/** 概览和 CSV 共用同一份有序章节配对。@author WangYunL */
export function allWordChapterStatisticsRows(entries, includeSubsections, comparison) {
    const metricColumns = wordTextMetrics.flatMap(([, name]) => [
        `原稿${name}`, `新版${name}`, `${name}变化方向`, `${name}变化量`
    ]);
    const header = ['配对状态', '统计口径', '原稿文件名', '新版文件名', '原稿序号', '原稿层级', '原稿标题',
        '新版序号', '新版层级', '新版标题', ...metricColumns];
    const rows = [header];
    const mode = includeSubsections ? 'withSubsections' : 'direct';
    const { originalName, revisedName } = comparison;
    for (const { status, original: left, revised: right } of entries) {
        const numbers = wordTextMetrics.flatMap(([key]) => {
            const before = left?.[mode]?.[key];
            const after = right?.[mode]?.[key];
            const delta = (after ?? 0) - (before ?? 0);
            return [before, after, delta === 0 ? '持平' : (delta > 0 ? '增加' : '减少'), Math.abs(delta)];
        });
        rows.push([wordChapterPairLabels[status], includeSubsections ? '含子章节' : '直属章节', originalName, revisedName,
            left?.number, left?.level, left?.title, right?.number, right?.level, right?.title, ...numbers]);
    }
    return rows;
}
