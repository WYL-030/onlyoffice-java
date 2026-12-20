import { comparisonExportName, downloadComparisonBlob, encodeComparisonCsv } from './comparisonExportFiles.js';

const mmPerPoint = 25.4 / 72;
const paperTolerance = 1;
const paperFormats = [
    ['A0', 841, 1189], ['A1', 594, 841], ['A2', 420, 594], ['A3', 297, 420],
    ['A4', 210, 297], ['A5', 148, 210], ['A6', 105, 148],
    ['ISO B5', 176, 250], ['JIS B5', 182, 257],
    ['Letter', 215.9, 279.4], ['Legal', 215.9, 355.6], ['Tabloid', 279.4, 431.8]
];

export const pageOrientations = { portrait: '纵向', landscape: '横向', square: '正方形' };

/** 使用阅读器的可视框和页单位，纸型匹配不受页面旋转方向影响。@author WangYunL */
function readLayout(page, number) {
    const viewport = page.getViewport({ scale: 1 });
    const width = viewport.width * mmPerPoint;
    const height = viewport.height * mmPerPoint;
    if (![width, height].every(value => Number.isFinite(value) && value > 0)) return null;
    const short = Math.min(width, height);
    const long = Math.max(width, height);
    const paper = paperFormats.find(([, w, h]) => Math.abs(short - w) <= paperTolerance && Math.abs(long - h) <= paperTolerance);
    const format = paper?.[0] || '自定义 ' + short.toFixed(1) + ' × ' + long.toFixed(1) + ' mm';
    const orientation = Math.abs(width - height) < 0.1 ? 'square' : width > height ? 'landscape' : 'portrait';
    // 对照另外保留未旋转尺寸和实际可视框原点，单文件清单继续使用显示尺寸。@author WangYunL
    const quarterTurn = viewport.rotation % 180 !== 0;
    const userUnit = page.userUnit;
    const origin = page.view?.slice(0, 2).map(value => value * userUnit * mmPerPoint);
    return {
        number, width, height, format, orientation, rotation: viewport.rotation, userUnit,
        origin: origin?.length === 2 && origin.every(Number.isFinite) ? origin : undefined,
        unrotatedWidth: quarterTurn ? height : width,
        unrotatedHeight: quarterTurn ? width : height
    };
}

/** 逐页读取几何信息，无需渲染画布。@author WangYunL */
export async function scanPdfPageLayout(pdf, signal, progress) {
    const pages = [];
    const unreadable = [];
    for (let number = 1; number <= pdf.numPages; number++) {
        signal.throwIfAborted();
        let layout;
        try {
            const page = await pdf.getPage(number);
            signal.throwIfAborted();
            layout = readLayout(page, number);
        } catch {
            signal.throwIfAborted();
        }
        if (layout) pages.push(layout);
        else unreadable.push(number);
        progress(number);
    }
    return { pages, unreadable };
}

/** 导出筛选结果，标签和物理页号分别保存。@author WangYunL */
export function downloadPdfPageLayout(pages, labels, fileName) {
    const rows = [['物理页', '页码标签', '纸型', '可视宽度（mm）', '可视高度（mm）', '方向', '旋转（°）']];
    for (const page of pages) {
        rows.push([page.number, labels[page.number - 1] ?? '', page.format, page.width.toFixed(1),
            page.height.toFixed(1), pageOrientations[page.orientation], page.rotation]);
    }
    const blob = new Blob([encodeComparisonCsv(rows)], { type: 'text/csv;charset=utf-8' });
    downloadComparisonBlob(blob, comparisonExportName(fileName, '-页面版式.csv'));
}
