/** 保留可辨认的制表符表格行，按 TSV 引号规则传递原始单元格文字。@author WangYunL */
export function ocrTableText(text) {
    const rows = text.split(/\r\n?|\n/u).filter(line => line.includes('\t') && line.trim())
        .map(line => line.split('\t').map(cell => '"' + cell.replaceAll('"', '""') + '"').join('\t'));
    return { text: rows.join('\r\n'), rowCount: rows.length };
}
