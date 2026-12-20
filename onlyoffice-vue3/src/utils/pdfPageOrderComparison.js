/** 按尺寸、渲染指纹和文字匹配，只保留有内容且能唯一定位的页面。@author WangYunL */
function uniquePages(pages) {
    const byContent = new Map();
    for (const page of pages) {
        if (!page.visual || (!page.text && !page.profile?.some((value, index) => index % 4 !== 3 && value < 245))) continue;
        const key = JSON.stringify([page.size, page.visual, page.text]);
        byContent.set(key, byContent.has(key) ? null : page.number);
    }
    return byContent;
}

/** 两侧同内容页的相对先后发生反转时才列为顺序变化。@author WangYunL */
export function comparePdfPageOrder({ left, right }) {
    const original = uniquePages(left);
    const revised = uniquePages(right);
    const matches = [];
    for (const [content, before] of original) {
        const after = revised.get(content);
        if (before && after) matches.push({ left: before, right: after, crossings: 0 });
    }
    matches.sort((a, b) => a.left - b.left);
    for (let earlier = 0; earlier < matches.length; earlier++) {
        for (let later = earlier + 1; later < matches.length; later++) {
            if (matches[earlier].right <= matches[later].right) continue;
            matches[earlier].crossings++;
            matches[later].crossings++;
        }
    }
    return { matched: matches.length, rows: matches.filter(row => row.crossings > 0) };
}
