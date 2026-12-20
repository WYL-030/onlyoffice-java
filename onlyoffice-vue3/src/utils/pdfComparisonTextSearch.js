/** 用已有文本层查找，不重复读取页面。统一全半角及 PDF 分段造成的汉字间空格。@author WangYunL */
export function normalizeComparisonText(text) {
    return text.normalize('NFKC').toLowerCase().replace(/[\s\p{Z}]+/gu, ' ').trim()
        .replace(/(\p{Script=Han})\s+(?=\p{Script=Han})/gu, '$1');
}

/** 返回命中组与发生命中的侧，保留原页对编号。@author WangYunL */
export function findComparisonPages(pairs, pages, { keyword, side }, reviewNotes) {
    const hits = new Map();
    for (const pair of pairs) {
        if (side === 'review-notes') {
            if (reviewNotes?.get(pair.id)?.includes(keyword)) hits.set(pair.id, '备注命中');
            continue;
        }
        const left = side !== 'right' && Boolean(pair.left && pages.left[pair.left - 1]?.includes(keyword));
        const right = side !== 'left' && Boolean(pair.right && pages.right[pair.right - 1]?.includes(keyword));
        if (left || right) hits.set(pair.id, left && right ? '两侧命中' : (left ? '原稿命中' : '新版命中'));
    }
    return hits;
}
