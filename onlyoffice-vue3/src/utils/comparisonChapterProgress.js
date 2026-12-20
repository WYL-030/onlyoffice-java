import { isLocatableChange } from './comparisonChanges.js';

/** 无正文标题归属的差异仍可在核对概览中直接访问。@author WangYunL */
export const unassignedComparisonChapter = { key: '__unassigned__', title: '未归属章节' };

export function comparisonChapterKey(heading) {
    return heading.key || heading.originalBookmark || heading.revisedBookmark;
}

/** 按某侧的大纲顺序记录每个标题所在的父章节，不按标题文字聚合。@author WangYunL */
function ancestors(headings, bookmarkField) {
    const result = new Map();
    const stack = [];
    for (const heading of headings) {
        while (stack.length && stack.at(-1).level >= heading.level) stack.pop();
        stack.push(heading);
        const bookmark = heading[bookmarkField];
        if (bookmark) result.set(bookmark, stack.map(comparisonChapterKey));
    }
    return result;
}

/** 将原稿和新版章节归属取并集；同一处差异在同一章只计一次。@author WangYunL */
export function indexComparisonChapters(outline, changes) {
    const left = ancestors(outline.original || [], 'originalBookmark');
    const right = ancestors(outline.revised || [], 'revisedBookmark');
    const index = new Map();
    for (const change of changes) {
        const keys = new Set([...(left.get(change.originalChapter) || []), ...(right.get(change.revisedChapter) || [])]);
        if (!keys.size) keys.add(unassignedComparisonChapter.key);
        for (const key of keys) {
            if (!index.has(key)) index.set(key, []);
            index.get(key).push(change);
        }
    }
    return index;
}

/** 从现有个人核对状态统计，首次可定位的未核对项按清单原序号选取。@author WangYunL */
export function comparisonChapterProgress(changes, reviewed) {
    let checked = 0;
    let firstPending;
    for (const change of changes) {
        if (reviewed.has(change.id)) checked++;
        else if (!firstPending && isLocatableChange(change)) firstPending = change;
    }
    return { total: changes.length, checked, remaining: changes.length - checked, firstPending };
}
