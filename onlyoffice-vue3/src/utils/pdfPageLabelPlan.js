/** 样式与 PDF 原生编号一致，字母超过 Z 后重复同一个字母。@author WangYunL */
export const pdfPageLabelStyles = {
    DECIMAL: { label: '数字（1, 2…）', limit: 999999 },
    ROMAN_UPPER: { label: '大写罗马数字（I, II…）', limit: 3999 },
    ROMAN_LOWER: { label: '小写罗马数字（i, ii…）', limit: 3999 },
    LETTER_UPPER: { label: '大写字母（A, B…）', limit: 2600 },
    LETTER_LOWER: { label: '小写字母（a, b…）', limit: 2600 },
    FIXED: { label: '固定文字或空标签', limit: 0 }
};
export const pdfPageLabelMaxSections = 24;
const romanDigits = [[1000, 'M'], [900, 'CM'], [500, 'D'], [400, 'CD'], [100, 'C'], [90, 'XC'],
    [50, 'L'], [40, 'XL'], [10, 'X'], [9, 'IX'], [5, 'V'], [4, 'IV'], [1, 'I']];

/** 按区段首末页给出预览，校验整段编号范围。@author WangYunL */
export function previewPdfPageLabelSections(sections, pages) {
    return sections.map((section, index) => {
        const last = index + 1 < sections.length ? sections[index + 1].page - 1 : pages;
        const limit = pdfPageLabelStyles[section.style].limit;
        if (!Number.isInteger(section.page) || section.page < 1 || section.page > pages || last < section.page) {
            return { error: '区段起始页须按物理页码递增，并在 PDF 范围内。' };
        }
        if (limit && (!Number.isInteger(section.start) || section.start < 1 || section.start + last - section.page > limit)) {
            return { error: '本段的编号须在 1 至 ' + limit + ' 之间。' };
        }
        if ([...section.prefix].length > 40 || /[\p{Cc}\p{Cs}]/u.test(section.prefix)) {
            return { error: '标签前缀最多 40 个字符，请移除不可用字符。' };
        }
        return { firstLabel: label(section, section.start), lastLabel: label(section, section.start + last - section.page), last };
    });
}

function label(section, number) {
    let value = '';
    if (section.style === 'DECIMAL') value = String(number);
    if (section.style.startsWith('ROMAN_')) {
        for (const [size, digit] of romanDigits) {
            value += digit.repeat(Math.floor(number / size));
            number %= size;
        }
    }
    if (section.style.startsWith('LETTER_')) {
        value = String.fromCharCode(65 + (number - 1) % 26).repeat(Math.ceil(number / 26));
    }
    return section.prefix + (section.style.endsWith('_LOWER') ? value.toLowerCase() : value);
}
