/** 各类比较清单共用 CSV 编码及表格软件公式保护。@author WangYunL */
export function encodeComparisonCsv(rows) {
    return '\uFEFF' + rows.map(row => row.map(csvCell).join(',')).join('\r\n') + '\r\n';
}

function csvCell(value) {
    return '"' + spreadsheetText(value).replaceAll('"', '""') + '"';
}

/** 剪贴板用制表符分列，单元格里的制表符和换行保留为可读转义。@author WangYunL */
export function encodeComparisonTsv(rows) {
    return rows.map(row => row.map(tsvCell).join('\t')).join('\r\n');
}

function tsvCell(value) {
    const text = spreadsheetText(value);
    // 避免表格把开头的双引号解释为字段边界。@author WangYunL
    const literal = /^[\s\uFEFF]*"/u.test(text) ? "'" + text : text;
    return literal.replace(/[\\\t\r\n]/g, character => ({
        '\\': '\\\\', '\t': '\\t', '\r': '\\r', '\n': '\\n'
    })[character]);
}

function spreadsheetText(value) {
    const text = String(value ?? '');
    return /^[\s\uFEFF]*[=+\-@]/u.test(text) ? "'" + text : text;
}

/** 原文件名只用于本机输出命名，清理平台路径字符。@author WangYunL */
export function comparisonExportName(name, suffix) {
    return (name || '文档比较').replace(/\.(?:docx|xlsx|pptx|pdf)$/i, '')
        .replace(/[\p{Cc}<>:"/\\|?*]/gu, '_').slice(0, 120) + suffix;
}

export function downloadComparisonBlob(blob, name) {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = name;
    try {
        document.body.appendChild(link);
        link.click();
    } finally {
        link.remove();
        window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    }
}
