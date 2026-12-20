import { PSM } from 'tesseract.js';

const currencyField = /(?:金额|单价|总价|合计|小计|总计|应付|实付|应收|实收|人民币):?革([+\-−]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?)(?:元)?$/u;

/** 比较局部复识结果时忽略半全角和空白差异，输出仍保留原来的数字与标点。@author WangYunL */
const compact = text => text.normalize('NFKC').replace(/\s+/gu, '');

/** 只订正金额前的候选字符，保留同行的其他汉字和版面空白。@author WangYunL */
function replaceYuan(text) {
    const index = text.lastIndexOf('革');
    return text.slice(0, index) + '￥' + text.slice(index + 1);
}

/** 金额行按原图局部复识，数字一致且单字复识未确认「革」时才订正人民币符号。@author WangYunL */
export async function correctOcrYuan(text, lines, readRegion) {
    if (!text.includes('革')) return { text: text.trim(), lines };
    const rows = text.split('\n');
    const rowIndexes = rows.flatMap((row, index) => row.trim() ? [index] : []);
    if (rowIndexes.length !== lines.length) return { text: text.trim(), lines };

    const updated = lines.slice();
    for (const [index, line] of lines.entries()) {
        const rowIndex = rowIndexes[index];
        const amount = currencyField.exec(compact(line.text))?.[1];
        if (!amount || rows[rowIndex].trim() !== line.text.trim()) continue;

        const symbols = line.words.flatMap(word => word.symbols);
        const yuan = symbols.findLast(symbol => symbol.text === '革');
        const lastDigit = symbols.findLast(symbol => /^\d$/u.test(compact(symbol.text)));
        if (!yuan || !lastDigit || lastDigit.bbox.x1 <= yuan.bbox.x0) continue;

        const box = { x0: yuan.bbox.x0, y0: line.bbox.y0, x1: lastDigit.bbox.x1, y1: line.bbox.y1 };
        const reread = compact(await readRegion(box, PSM.SINGLE_LINE));
        if (reread !== `¥${amount}`) continue;
        const glyph = compact(await readRegion(yuan.bbox, PSM.SINGLE_CHAR));
        if (!glyph || glyph.includes('革')) continue;

        rows[rowIndex] = replaceYuan(rows[rowIndex]);
        updated[index] = { ...line, text: replaceYuan(line.text) };
    }
    return { text: rows.join('\n').trim(), lines: updated };
}
