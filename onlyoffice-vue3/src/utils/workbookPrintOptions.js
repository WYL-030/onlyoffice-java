/** 单表与多表打印共用临时矩形范围的输入格式提示。@author WangYunL */
export function workbookPrintAreaError(value) {
    const range = String(value ?? '').trim();
    if (!range) return '';
    const addresses = range.split(':');
    const valid = addresses.length <= 2 && addresses.every(address => {
        const cell = /^\$?([A-Z]{1,3})\$?([1-9][0-9]{0,6})$/.exec(address.toUpperCase());
        if (!cell) return false;
        const column = [...cell[1]].reduce((index, letter) => index * 26 + letter.charCodeAt(0) - 64, 0);
        return column <= 16384 && Number(cell[2]) <= 1048576;
    });
    return valid ? '' : '请输入当前工作表的单个矩形范围，例如 B2:F20。';
}

// 打印预设及对照链接沿用双方可校验的打印标题选项。@author WangYunL
const titleOptions = ['none', 'first', 'frozen'];
const layoutOptions = new Map([
    ['paper', ['A3', 'A4', 'A5', 'Letter']],
    ['orientation', ['portrait', 'landscape']],
    ['scaling', ['onePageWide', 'actualSize']],
    ['repeatRows', titleOptions],
    ['repeatColumns', titleOptions]
]);

/** 页对链接仅能恢复受支持的临时打印参数。@author WangYunL */
export function validWorkbookPrintLayout(value) {
    if (value === null) return true;
    if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
    return Object.entries(value).every(([key, option]) => layoutOptions.get(key)?.includes(option));
}
