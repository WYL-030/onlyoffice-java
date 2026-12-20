/** 用两侧匹配的真实页坐标构建分段映射，保留最多的双向同序锚点。@author WangYunL */
export function buildContentScrollMap(anchors, original, revised) {
    if (!original.length || !revised.length) return null;
    const left = new Map(original.map(item => [item.name, item.progress]));
    const right = new Map(revised.map(item => [item.name, item.progress]));
    const matched = anchors.filter(pair => pair.matched === 'true')
        .map(pair => [left.get(pair.originalBookmark), right.get(pair.revisedBookmark)])
        .filter(([a, b]) => a > 0 && a < 1 && b > 0 && b < 1)
        .sort(([a, b], [c, d]) => a - c || d - b);
    if (!matched.length) return null;

    // 同一原稿坐标按新版坐标倒序排列，严格递增的序列只能选其中一个。@author WangYunL
    const endIndices = [];
    const preceding = [];
    for (const [index, [, revisedProgress]] of matched.entries()) {
        let first = 0;
        let last = endIndices.length;
        while (first < last) {
            const middle = (first + last) >> 1;
            if (matched[endIndices[middle]][1] < revisedProgress) first = middle + 1;
            else last = middle;
        }
        if (first < endIndices.length && matched[endIndices[first]][1] === revisedProgress) continue;
        preceding[index] = endIndices[first - 1];
        endIndices[first] = index;
    }
    const stable = [];
    for (let index = endIndices.at(-1); index !== undefined; index = preceding[index]) stable.push(matched[index]);
    return [[0, 0], ...stable.reverse(), [1, 1]];
}

/** 从两侧任一画布发起滚动时，在相邻内容锚点之间连续换算。@author WangYunL */
export function contentScrollProgress(points, progress, sourceSide) {
    const axis = sourceSide === 'original' ? 0 : 1;
    let left = 0;
    let right = points.length - 1;
    while (right - left > 1) {
        const middle = (left + right) >> 1;
        if (points[middle][axis] <= progress) left = middle;
        else right = middle;
    }
    const previous = points[left];
    const following = points[right];
    const local = (progress - previous[axis]) / (following[axis] - previous[axis]);
    const target = previous[1 - axis] + local * (following[1 - axis] - previous[1 - axis]);
    return Math.max(0, Math.min(1, target));
}
