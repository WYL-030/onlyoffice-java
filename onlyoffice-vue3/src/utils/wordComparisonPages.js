/** 页码从一开始，校验当前视口报告的真实总页数。@author WangYunL */
export function parseWordComparisonPage(value, limit) {
    return /^\d+$/.test(value) && Number(value) >= 1 && Number(value) <= limit ? Number(value) : 0;
}

/** 显示真实可见范围，与光标页独立。@author WangYunL */
export function wordComparisonPageLabel({ first, last, count }) {
    return '可见第 ' + (first === last ? first : first + '–' + last) + ' / ' + count + ' 页';
}

/** 与批量导出接口的单次页对上限一致。@author WangYunL */
export const wordPdfPagePairLimit = 50;

/** 展开页码列表及顺序区间，允许同一源页参与不同页对。@author WangYunL */
export function parseWordPdfPageList(value) {
    const pages = [];
    for (const token of value.trim().split(/[,，、]/)) {
        if (token.trim() === '-') {
            if (pages.length === wordPdfPagePairLimit) return null;
            pages.push(null);
            continue;
        }
        const parts = /^(\d{1,8})(?:\s*[-–—]\s*(\d{1,8}))?$/.exec(token.trim());
        if (!parts) return null;
        const first = Number(parts[1]);
        const last = Number(parts[2] ?? parts[1]);
        const count = Math.abs(last - first) + 1;
        if (!first || !last || pages.length + count > wordPdfPagePairLimit) return null;
        const step = first <= last ? 1 : -1;
        for (let index = 0; index < count; index++) pages.push(first + index * step);
    }
    return pages;
}
