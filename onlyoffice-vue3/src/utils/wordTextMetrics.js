/** 正文检查与文档对照共用统计指标及列顺序。@author WangYunL */
export const wordTextMetrics = [
    ['textParagraphs', '有内容的段落'],
    ['characters', '字符数（含空白）'],
    ['nonWhitespace', '字符数（除空白）'],
    ['hanCharacters', '汉字'],
    ['otherWords', '其他字母数字词组']
];

export function hasWordTextCounts(counts) {
    return wordTextMetrics.every(([key]) => Number.isSafeInteger(counts?.[key]) && counts[key] >= 0);
}
