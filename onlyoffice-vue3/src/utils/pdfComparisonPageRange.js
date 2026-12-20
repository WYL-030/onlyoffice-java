/** 单个页码或连续页段；留空、单页和各种短横写法使用同一编号范围。@author WangYunL */
export function parseComparisonPageRange(value, count) {
    if (!value.trim()) return { first: 1, last: count };
    const match = /^([1-9]\d{0,7})(?:\s*[-–—]\s*([1-9]\d{0,7}))?$/.exec(value.trim());
    if (!match) return null;
    const first = Number(match[1]);
    const last = Number(match[2] || match[1]);
    return first <= last && last <= count ? { first, last } : null;
}

export function pageWithinRange(number, range) {
    return number >= range.first && number <= range.last;
}
